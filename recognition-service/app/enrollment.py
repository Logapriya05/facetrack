"""Face enrollment: store face samples and retrain the LBPH model.

Samples are stored exactly like the original dataset.py does: one folder per student,
dataset/<studentCode>_<name>/, holding 200x200 grayscale face crops (never the full frame).
Training follows trainer.py and also writes label_codes.json and model_meta.json.
Files are only ever reachable by this service; no API returns an image or a path.
"""
import hashlib
import json
import os
import re
import shutil
import tempfile
import threading
import uuid
from contextlib import contextmanager
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Collection, List, Optional, Tuple

import cv2
import numpy as np

from .contract import ReasonCode
from .engine import CROP_SIZE, RecognitionEngine, sha256
from .face_crypto import SUFFIX, FaceCrypto, is_sample

CODE_PATTERN = re.compile(r"^[A-Za-z0-9-]{1,50}$")


class NotEnoughData(Exception):
    pass


class StoreBusy(Exception):
    """A training run holds the face store. Callers get an answer now instead of waiting for minutes."""


@dataclass
class SampleResult:
    status: str  # ACCEPTED | NO_FACE | MULTIPLE_FACES | POOR_QUALITY
    reason: Optional[ReasonCode]
    sample_count: int


@dataclass
class TrainingResult:
    model_version: str
    identities: int
    samples: int
    skipped_student_codes: List[str] = field(default_factory=list)


def valid_code(code: str) -> bool:
    return bool(CODE_PATTERN.match(code))


class FaceStore:
    def __init__(self, engine: RecognitionEngine):
        self.engine = engine
        self.settings = engine.settings
        self.root = self.settings.dataset_dir
        self.crypto = FaceCrypto(self.settings.face_data_key)
        # One lock for writes and training, so a model never trains on a half-written folder.
        self._lock = threading.Lock()

    @contextmanager
    def _exclusive(self):
        # Saving or deleting a sample takes milliseconds, so waiting longer than this means a training run is going on.
        if not self._lock.acquire(timeout=self.settings.store_wait_seconds):
            raise StoreBusy()
        try:
            yield
        finally:
            self._lock.release()

    # ---- folders ----

    def _folders(self) -> List[Tuple[str, str]]:
        """(student_code, folder_path) for every dataset/<code>_<name> folder, like trainer.py."""
        if not os.path.isdir(self.root):
            return []
        out = []
        for name in sorted(os.listdir(self.root)):
            path = os.path.join(self.root, name)
            if os.path.isdir(path) and "_" in name:
                out.append((name.split("_", 1)[0], path))
        return out

    def _folders_for(self, code: str) -> List[str]:
        """Usually one. dataset.py can create a second one when the same code is typed with another name."""
        return [p for c, p in self._folders() if c == code]

    @staticmethod
    def _count(folder: str) -> int:
        return sum(1 for f in os.listdir(folder) if is_sample(f))

    def sample_count(self, code: str) -> int:
        return sum(self._count(p) for p in self._folders_for(code))

    # ---- samples ----

    def add_sample(self, code: str, display_name: str, gray: np.ndarray) -> SampleResult:
        boxes = self.engine.detector(gray)
        current = self.sample_count(code)
        if not boxes:
            return SampleResult("NO_FACE", None, current)
        if len(boxes) > 1:
            return SampleResult("MULTIPLE_FACES", None, current)
        poor = self.engine.check_quality(gray, boxes[0])
        if poor is not None:
            return SampleResult("POOR_QUALITY", poor, current)
        x, y, w, h = boxes[0]
        crop = cv2.resize(gray[y : y + h, x : x + w], CROP_SIZE)
        with self._exclusive():
            existing = self._folders_for(code)
            if existing:
                folder = existing[0]
            else:
                safe = re.sub(r"[^A-Za-z0-9]+", "-", display_name).strip("-")[:40] or "student"
                folder = os.path.join(self.root, f"{code}_{safe}")
                os.makedirs(folder, exist_ok=True)
            self.crypto.write(os.path.join(folder, f"{code}_{uuid.uuid4().hex[:12]}.jpg"),
                              cv2.imencode(".jpg", crop)[1].tobytes())
            return SampleResult("ACCEPTED", None, self.sample_count(code))

    def delete(self, code: str) -> Tuple[int, bool]:
        """Returns how many samples were deleted, and whether the model in use still knows this student."""
        with self._exclusive():
            n = self.sample_count(code)
            for folder in self._folders_for(code):
                shutil.rmtree(folder)
            return n, code in self.engine.label_codes.values()

    # ---- training ----

    def train(self, student_codes: Collection[str], unload_if_empty: bool = False) -> TrainingResult:
        """Trains on the given students only: the backend knows who has consented, this service does not.

        unload_if_empty: when nobody is left to train on, remove the current model instead of keeping it. Used after a
        deletion, because the old model still holds the deleted person's face patterns."""
        with self._exclusive():
            faces, labels, label_names, label_codes, skipped = [], [], {}, {}, []
            file_hashes = []
            label = 0
            folders = {}
            for code, folder in self._folders():
                if code in student_codes:
                    folders.setdefault(code, []).append(folder)
            for code, paths in folders.items():
                files = [self.crypto.read(os.path.join(p, f)) for p in paths for f in sorted(os.listdir(p)) if is_sample(f)]
                images = [cv2.imdecode(np.frombuffer(f, np.uint8), cv2.IMREAD_GRAYSCALE) if f else None for f in files]
                images = [i for i in images if i is not None]
                if len(images) < self.settings.min_samples_per_student:
                    skipped.append(code)
                    continue
                faces.extend(images)
                file_hashes.extend(hashlib.sha256(f).hexdigest() for f in files)
                labels.extend([label] * len(images))
                label_names[label] = os.path.basename(paths[0]).split("_", 1)[1]
                label_codes[label] = code
                label += 1
            if not faces:
                if unload_if_empty:
                    self._remove_model()
                raise NotEnoughData(
                    f"no student has at least {self.settings.min_samples_per_student} face samples")

            recognizer = cv2.face.LBPHFaceRecognizer_create()
            recognizer.train(faces, np.array(labels))
            trained_at = datetime.now(timezone.utc)
            version = "lbph-" + trained_at.strftime("%Y%m%d-%H%M%S")

            model_dir = self.settings.model_dir
            os.makedirs(model_dir, exist_ok=True)
            # Each file is replaced in one step: a crash never leaves a half-written model.
            with tempfile.TemporaryDirectory() as tmp:  # OpenCV can only write a model to a file
                path = os.path.join(tmp, "model.yml")
                recognizer.write(path)
                with open(path, "rb") as f:
                    model = f.read()
            outputs = {"trainer.yml": model, "labels.json": json.dumps(label_names).encode(),
                       "label_codes.json": json.dumps(label_codes).encode()}
            written = {name: self.crypto.write(os.path.join(model_dir, name), data) for name, data in outputs.items()}

            # Written last: until then the old checksums reject a half-replaced model + label mapping at start-up.
            meta = {
                "modelVersion": version,
                "trainedAt": trained_at.isoformat(timespec="seconds"),
                "identities": label,
                "samples": len(faces),
                # Identifies the exact set of samples without naming anyone.
                "datasetFingerprint": hashlib.sha256("".join(sorted(file_hashes)).encode()).hexdigest(),
                "opencvVersion": cv2.__version__,
                "artifacts": {os.path.basename(written[n]): sha256(written[n]) for n in ("trainer.yml", "label_codes.json")},
            }
            FaceCrypto().write(os.path.join(model_dir, "model_meta.json"), json.dumps(meta).encode())  # no student data
            # Remove the previous model if it was stored in the other form; it still holds face patterns.
            for name in outputs:
                stale = os.path.join(model_dir, name + ("" if self.crypto.suffix else SUFFIX))
                if os.path.exists(stale):
                    os.remove(stale)

            self.engine.swap_model(recognizer, {str(k): v for k, v in label_codes.items()}, version)
            return TrainingResult(version, label, len(faces), skipped)

    def _remove_model(self) -> None:
        # model_meta.json stays: its checksums no longer match anything, so a restart cannot load a leftover file.
        for name in ("trainer.yml", "labels.json", "label_codes.json"):
            for suffix in ("", SUFFIX):
                path = os.path.join(self.settings.model_dir, name + suffix)
                if os.path.exists(path):
                    os.remove(path)
        self.engine.swap_model(None, {}, self.engine.model_version)
