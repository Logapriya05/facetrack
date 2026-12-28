"""Contract tests with synthetic images and a stubbed detector/predictor (no real faces)."""
import cv2
import numpy as np
import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.engine import RecognitionEngine
from app.main import create_app

TOKEN = "test-token"
SETTINGS = Settings(TOKEN, "/nonexistent", "lbph-test", 200_000, 80, 30.0, 40.0, 220.0)


class StubPredictor:
    def __init__(self, label=0, distance=42.5):
        self.label, self.distance = label, distance

    def predict(self, face):
        return self.label, self.distance


def textured(size=300, mean=128):
    rng = np.random.default_rng(1)
    img = rng.normal(mean, 40, (size, size)).clip(0, 255).astype(np.uint8)
    return img


def png(img):
    return cv2.imencode(".png", img)[1].tobytes()


def client(boxes, predictor=StubPredictor(), codes=None):
    engine = RecognitionEngine(SETTINGS, lambda g: boxes, predictor, codes if codes is not None else {"0": "S1001"})
    return TestClient(create_app(SETTINGS, engine))


def post(c, data, ctype="image/png", token=TOKEN):
    headers = {"X-Request-Id": "req-1"}
    if token:
        headers["X-Internal-Token"] = token
    return c.post("/internal/v1/recognitions", files={"image": ("x", data, ctype)}, headers=headers)


def test_requires_token():
    c = client([(10, 10, 150, 150)])
    assert post(c, png(textured()), token=None).status_code == 401
    assert post(c, png(textured()), token="wrong").status_code == 401


def test_match_candidate_contract():
    r = post(client([(10, 10, 150, 150)]), png(textured()))
    body = r.json()
    assert r.status_code == 200
    assert body["status"] == "MATCH_CANDIDATE"
    assert body["candidateStudentId"] == "S1001"
    assert body["distance"] == 42.5
    assert body["modelVersion"] == "lbph-test"
    assert body["contractVersion"] == "1"
    assert body["requestId"] == "req-1"
    # never leak internals
    assert not any(k in body for k in ("path", "modelPath", "image", "histogram"))


def test_unmapped_label_is_no_candidate():
    body = post(client([(10, 10, 150, 150)], StubPredictor(label=7)), png(textured())).json()
    assert body["status"] == "NO_CANDIDATE" and body["candidateStudentId"] is None
    assert body["reasonCode"] == "LABEL_NOT_MAPPED"


def test_no_face():
    assert post(client([]), png(textured())).json()["status"] == "NO_FACE"


def test_multiple_faces():
    body = post(client([(0, 0, 100, 100), (150, 150, 100, 100)]), png(textured())).json()
    assert body["status"] == "MULTIPLE_FACES" and body["faceCount"] == 2


@pytest.mark.parametrize(
    "img,box,reason",
    [
        (textured(), (10, 10, 40, 40), "FACE_TOO_SMALL"),
        (textured(mean=10), (10, 10, 150, 150), "TOO_DARK"),
        (np.full((300, 300), 128, np.uint8), (10, 10, 150, 150), "TOO_BLURRY"),
    ],
)
def test_poor_quality(img, box, reason):
    body = post(client([box]), png(img)).json()
    assert body["status"] == "POOR_QUALITY" and body["reasonCode"] == reason and body["quality"] == "POOR"


@pytest.mark.parametrize(
    "data,ctype,reason",
    [
        (b"", "image/png", "EMPTY_FILE"),
        (b"GIF89a....", "image/gif", "UNSUPPORTED_TYPE"),
        (b"not really a png", "image/png", "UNSUPPORTED_TYPE"),
        (b"\x89PNG\r\n\x1a\n" + b"garbage" * 10, "image/png", "UNDECODABLE"),
        (b"\x89PNG\r\n\x1a\n" + b"0" * 300_000, "image/png", "TOO_LARGE"),
    ],
    # Short ids: the default id embeds the 300 KB payload, which breaks pytest on Windows
    # (PYTEST_CURRENT_TEST environment variable is limited to 32767 characters).
    ids=["empty", "gif", "not-an-image", "corrupt-png", "too-large"],
)
def test_invalid_images(data, ctype, reason):
    body = post(client([(10, 10, 150, 150)]), data, ctype).json()
    assert body["status"] == "INVALID_IMAGE" and body["reasonCode"] == reason


def test_model_unavailable_returns_503():
    engine = RecognitionEngine(SETTINGS, lambda g: [], None, {})
    r = post(TestClient(create_app(SETTINGS, engine)), png(textured()))
    assert r.status_code == 503 and r.json()["error"] == "MODEL_UNAVAILABLE"


def test_missing_token_config_fails_fast():
    with pytest.raises(RuntimeError):
        create_app(Settings("", "/x", "v", 1, 1, 1, 1, 1), RecognitionEngine(SETTINGS, lambda g: [], None, {}))


def test_real_lbph_roundtrip(tmp_path):
    """Train a tiny LBPH model on synthetic textures and load it the way the service does."""
    from app.engine import load_lbph
    import json

    a, b = textured(), np.random.default_rng(9).integers(0, 255, (300, 300), dtype=np.uint8)
    rec = cv2.face.LBPHFaceRecognizer_create()
    rec.train([a, b], np.array([0, 1]))
    rec.write(str(tmp_path / "trainer.yml"))
    (tmp_path / "label_codes.json").write_text(json.dumps({"0": "S1", "1": "S2"}))
    predictor, codes = load_lbph(str(tmp_path))
    label, dist = predictor.predict(b)
    assert codes[str(label)] == "S2" and dist < 1.0


def test_faces_are_matched_at_the_size_of_the_training_samples():
    seen = []

    class Recorder(StubPredictor):
        def predict(self, face):
            seen.append(face.shape)
            return super().predict(face)

    engine = RecognitionEngine(SETTINGS, lambda g: [(10, 20, 260, 260)], Recorder(), {"0": "1001"})
    assert engine.recognize(textured()).candidateStudentId == "1001"
    assert seen == [(200, 200)]
