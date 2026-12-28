"""Wraps the existing Haar + LBPH pipeline (same cascade and parameters as recognizer.py)."""
import hashlib
import json
import logging
import os
import tempfile
import threading
from typing import Callable, Dict, List, Optional, Protocol, Tuple

import cv2
import numpy as np

from .config import Settings
from .contract import Quality, ReasonCode, RecognitionResponse, RecognitionStatus
from .face_crypto import SUFFIX, FaceCrypto, FaceDataLocked

Box = Tuple[int, int, int, int]
log = logging.getLogger("recognition")
CROP_SIZE = (200, 200)  # same as dataset.py


class Predictor(Protocol):
    def predict(self, face: np.ndarray) -> Tuple[int, float]: ...


class ModelUnavailable(Exception):
    pass


def haar_detector() -> Callable[[np.ndarray], List[Box]]:
    cascade = cv2.CascadeClassifier(cv2.data.haarcascades + "haarcascade_frontalface_default.xml")
    lock = threading.Lock()  # OpenCV's cascade is not thread-safe: parallel calls silently return wrong boxes

    def detect(gray: np.ndarray) -> List[Box]:
        # Same scaleFactor/minNeighbors as recognizer.py and dataset.py
        with lock:
            faces = cascade.detectMultiScale(gray, 1.3, 5)
        return [tuple(int(v) for v in f) for f in faces]

    return detect


def load_model_version(model_dir: str, default: str) -> str:
    """Retrained models carry their own version in model_meta.json; otherwise use MODEL_VERSION."""
    meta = os.path.join(model_dir, "model_meta.json")
    if os.path.isfile(meta):
        with open(meta, "r") as f:
            return str(json.load(f).get("modelVersion", default))
    return default


def sha256(path: str) -> str:
    with open(path, "rb") as f:
        return hashlib.sha256(f.read()).hexdigest()


def check_artifacts(model_dir: str) -> str:
    """The model and its label mapping must come from the same training run, or a face could get another student's code.

    Returns the suffix of the files that belong to this version: "" or ".enc"."""
    meta = os.path.join(model_dir, "model_meta.json")
    if not os.path.isfile(meta):
        return ""  # model from before checksums existed
    with open(meta, "r") as f:
        expected = json.load(f).get("artifacts", {})
    for name, digest in expected.items():
        if sha256(os.path.join(model_dir, os.path.basename(name))) != digest:
            raise ModelUnavailable(f"{name} does not belong to the version in model_meta.json")
    return SUFFIX if any(name.endswith(SUFFIX) for name in expected) else ""


def load_lbph(model_dir: str, crypto: Optional[FaceCrypto] = None) -> Tuple[Predictor, Dict[str, str]]:
    crypto = crypto or FaceCrypto()
    try:
        suffix = check_artifacts(model_dir)
        model = crypto.read(os.path.join(model_dir, "trainer.yml" + suffix))
        codes = {str(k): str(v) for k, v in
                 json.loads(crypto.read(os.path.join(model_dir, "label_codes.json" + suffix))).items()}
        recognizer = cv2.face.LBPHFaceRecognizer_create()
        # OpenCV reads models only from a file: use a private one that exists just for this call.
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "model.yml")
            with open(path, "wb") as f:
                f.write(model)
            recognizer.read(path)
    except FileNotFoundError as e:
        raise ModelUnavailable("model artifacts not found") from e
    except FaceDataLocked as e:
        raise ModelUnavailable(str(e)) from e
    except (OSError, ValueError, cv2.error) as e:
        raise ModelUnavailable("model artifacts are unreadable") from e
    unmapped = {str(int(v)) for v in recognizer.getLabels().ravel()} - codes.keys()
    if unmapped:
        # Still safe: these labels answer NO_CANDIDATE, which goes to manual review.
        log.warning("%d model label(s) have no student code", len(unmapped))
    return recognizer, codes


class RecognitionEngine:
    def __init__(
        self,
        settings: Settings,
        detector: Callable[[np.ndarray], List[Box]],
        predictor: Optional[Predictor],
        label_codes: Dict[str, str],
    ):
        self.settings = settings
        self.detector = detector
        self.predictor = predictor
        self.label_codes = label_codes
        self.model_version = settings.model_version
        self._lock = threading.Lock()

    def swap_model(self, predictor: Optional[Predictor], label_codes: Dict[str, str], model_version: str) -> None:
        """Atomically replace the model after retraining (no restart needed). None means no model: check-ins get 503."""
        with self._lock:
            self.predictor, self.label_codes, self.model_version = predictor, label_codes, model_version

    def check_quality(self, gray: np.ndarray, box: Box) -> Optional[ReasonCode]:
        x, y, w, h = box
        return self._quality(gray[y : y + h, x : x + w], box)

    @property
    def ready(self) -> bool:
        return self.predictor is not None

    def _quality(self, face: np.ndarray, box: Box) -> Optional[ReasonCode]:
        s = self.settings
        _, _, w, h = box
        if min(w, h) < s.min_face_px:
            return ReasonCode.FACE_TOO_SMALL
        brightness = float(face.mean())
        if brightness < s.min_brightness:
            return ReasonCode.TOO_DARK
        if brightness > s.max_brightness:
            return ReasonCode.TOO_BRIGHT
        # Variance of the Laplacian is a standard, cheap blur measure.
        if float(cv2.Laplacian(face, cv2.CV_64F).var()) < s.min_sharpness:
            return ReasonCode.TOO_BLURRY
        return None

    def recognize(self, gray: np.ndarray) -> RecognitionResponse:
        with self._lock:
            predictor, codes, version = self.predictor, self.label_codes, self.model_version
        if predictor is None:
            raise ModelUnavailable("model not loaded")
        boxes = self.detector(gray)
        if not boxes:
            return RecognitionResponse(status=RecognitionStatus.NO_FACE, modelVersion=version, faceCount=0)
        if len(boxes) > 1:
            return RecognitionResponse(
                status=RecognitionStatus.MULTIPLE_FACES, modelVersion=version, faceCount=len(boxes)
            )

        x, y, w, h = boxes[0]
        face = gray[y : y + h, x : x + w]
        poor = self._quality(face, boxes[0])
        if poor is not None:
            return RecognitionResponse(
                status=RecognitionStatus.POOR_QUALITY,
                modelVersion=version,
                quality=Quality.POOR,
                reasonCode=poor,
                faceCount=1,
            )

        # LBPH distances depend on the face's size, so compare at the size the samples were stored in
        label, distance = predictor.predict(cv2.resize(face, CROP_SIZE))
        code = codes.get(str(label))
        if code is None:
            return RecognitionResponse(
                status=RecognitionStatus.NO_CANDIDATE,
                modelVersion=version,
                quality=Quality.ACCEPTABLE,
                reasonCode=ReasonCode.LABEL_NOT_MAPPED,
                distance=round(float(distance), 3),
                faceCount=1,
            )
        # LBPH "confidence" is a distance: lower is closer. No threshold is applied here.
        return RecognitionResponse(
            status=RecognitionStatus.MATCH_CANDIDATE,
            candidateStudentId=code,
            distance=round(float(distance), 3),
            modelVersion=version,
            quality=Quality.ACCEPTABLE,
            faceCount=1,
        )
