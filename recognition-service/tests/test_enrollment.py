"""Enrollment + retraining with synthetic textures and a stub detector (no real faces)."""
import dataclasses
import json
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from unittest import mock

import numpy as np
import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.engine import ModelUnavailable, RecognitionEngine, load_lbph
from app.face_crypto import FaceCrypto
from app.main import create_app
from tests.test_recognitions import TOKEN, png

H = {"X-Internal-Token": TOKEN}


def textured(seed):
    return np.random.default_rng(seed).normal(128, 40, (300, 300)).clip(0, 255).astype(np.uint8)


def setup(tmp_path, boxes=((20, 20, 200, 200),)):
    s = Settings(TOKEN, str(tmp_path / "trainer"), "lbph-env", 2_000_000, 80, 30.0, 40.0, 220.0,
                 dataset_dir=str(tmp_path / "dataset"), min_samples_per_student=3)
    engine = RecognitionEngine(s, lambda g: list(boxes), None, {})
    return TestClient(create_app(s, engine)), s


def add(c, code, img, name="Asha Demo"):
    return c.post(f"/internal/v1/enrollments/{code}/samples", headers=H,
                  files={"image": ("x.png", png(img), "image/png")}, data={"display_name": name}).json()


def train(c, *codes, unload_if_empty=False):
    return c.post("/internal/v1/model/training", headers=H, json={"studentCodes": list(codes), "unloadIfEmpty": unload_if_empty})


def test_enroll_train_and_recognise(tmp_path):
    c, s = setup(tmp_path)
    for i in range(3):
        assert add(c, "STU-1001", textured(1))["status"] == "ACCEPTED"
    for i in range(3):
        add(c, "1002", textured(50), "Ravi")
    assert c.get("/internal/v1/enrollments/STU-1001", headers=H).json()["sampleCount"] == 3
    # stored like dataset.py: dataset/<code>_<name>/ with 200x200 crops
    folder = tmp_path / "dataset" / "STU-1001_Asha-Demo"
    assert folder.is_dir() and len(list(folder.iterdir())) == 3

    # before training there is no model
    assert c.post("/internal/v1/recognitions", headers=H, files={"image": ("x", png(textured(1)), "image/png")}).status_code == 503

    r = train(c, "STU-1001", "1002").json()
    assert r["identities"] == 2 and r["samples"] == 6 and r["modelVersion"].startswith("lbph-")
    codes = json.loads((tmp_path / "trainer" / "label_codes.json").read_text())
    assert sorted(codes.values()) == ["1002", "STU-1001"]
    assert json.loads((tmp_path / "trainer" / "model_meta.json").read_text())["modelVersion"] == r["modelVersion"]

    # the new model is live without a restart
    body = c.post("/internal/v1/recognitions", headers=H, files={"image": ("x", png(textured(1)), "image/png")}).json()
    assert body["status"] == "MATCH_CANDIDATE" and body["candidateStudentId"] == "STU-1001"
    assert body["modelVersion"] == r["modelVersion"]
    assert c.get("/internal/v1/health", headers=H).json()["modelVersion"] == r["modelVersion"]


def test_training_skips_students_with_too_few_samples(tmp_path):
    c, _ = setup(tmp_path)
    add(c, "1001", textured(1))
    r = train(c, "1001")
    assert r.status_code == 409 and r.json()["error"] == "NOT_ENOUGH_DATA"
    for _ in range(3):
        add(c, "1002", textured(2))
    assert train(c, "1001", "1002").json()["skippedStudentCodes"] == ["1001"]


def test_rejects_bad_samples_and_codes(tmp_path):
    c, _ = setup(tmp_path, boxes=())
    assert add(c, "1001", textured(1))["status"] == "NO_FACE"
    c2, _ = setup(tmp_path, boxes=((0, 0, 100, 100), (150, 150, 100, 100)))
    assert add(c2, "1001", textured(1))["status"] == "MULTIPLE_FACES"
    c3, _ = setup(tmp_path, boxes=((0, 0, 40, 40),))
    r = add(c3, "1001", textured(1))
    assert r["status"] == "POOR_QUALITY" and r["reasonCode"] == "FACE_TOO_SMALL" and r["sampleCount"] == 0
    assert c.post("/internal/v1/enrollments/1001/samples", headers=H,
                  files={"image": ("x.gif", b"GIF89a", "image/gif")}).json()["status"] == "INVALID_IMAGE"
    assert c.get("/internal/v1/enrollments/..%2Fetc", headers=H).status_code in (400, 404)
    assert c.get("/internal/v1/enrollments/bad_code", headers=H).status_code == 400
    assert c.get("/internal/v1/enrollments/1001", headers={}).status_code == 401


def test_delete_removes_samples(tmp_path):
    c, _ = setup(tmp_path)
    for _ in range(2):
        add(c, "1001", textured(1))
    assert c.delete("/internal/v1/enrollments/1001", headers=H).json()["deletedSamples"] == 2
    assert c.get("/internal/v1/enrollments/1001", headers=H).json()["sampleCount"] == 0
    assert not any((tmp_path / "dataset").iterdir())


def recognise(c, seed):
    return c.post("/internal/v1/recognitions", headers=H, files={"image": ("x", png(textured(seed)), "image/png")})


def test_only_the_given_students_are_trained(tmp_path):
    c, s = setup(tmp_path)
    for code in ("1001", "1002"):
        for _ in range(3):
            add(c, code, textured(int(code)))
    r = train(c, "1001").json()
    assert r["identities"] == 1 and r["skippedStudentCodes"] == []
    _, codes = load_lbph(s.model_dir)
    assert list(codes.values()) == ["1001"]
    assert c.post("/internal/v1/model/training", headers=H).status_code == 422  # never "everyone" by accident


def test_delete_removes_every_folder_of_a_student(tmp_path):
    c, _ = setup(tmp_path)
    add(c, "1001", textured(1))
    second = tmp_path / "dataset" / "1001_other-name"
    second.mkdir()
    (second / "1001_a.jpg").write_bytes(next((tmp_path / "dataset" / "1001_Asha-Demo").iterdir()).read_bytes())
    assert c.get("/internal/v1/enrollments/1001", headers=H).json()["sampleCount"] == 2
    assert c.delete("/internal/v1/enrollments/1001", headers=H).json()["deletedSamples"] == 2
    assert not any((tmp_path / "dataset").iterdir())


def test_deleting_the_last_student_can_remove_the_model(tmp_path):
    c, s = setup(tmp_path)
    for _ in range(3):
        add(c, "1001", textured(1))
    train(c, "1001")
    assert c.delete("/internal/v1/enrollments/1001", headers=H).json()["stillInModel"] is True
    assert train(c).status_code == 409 and recognise(c, 1).status_code == 200  # a normal retrain keeps the old model
    assert train(c, unload_if_empty=True).status_code == 409
    assert recognise(c, 1).status_code == 503
    assert c.get("/internal/v1/health", headers=H).json()["modelLoaded"] is False
    assert [f.name for f in (tmp_path / "trainer").iterdir()] == ["model_meta.json"]
    with pytest.raises(ModelUnavailable):  # nor after a restart
        load_lbph(s.model_dir)


def test_saving_during_training_is_refused_and_does_not_block_check_ins(tmp_path):
    c, s = setup(tmp_path)
    for _ in range(3):
        add(c, "1001", textured(1))
    train(c, "1001")
    engine = RecognitionEngine(dataclasses.replace(s, store_wait_seconds=1.0), lambda g: [(20, 20, 200, 200)], *load_lbph(s.model_dir))
    reading, finish = threading.Event(), threading.Event()

    class SlowCrypto(FaceCrypto):
        def read(self, path):  # training is stuck here, holding the store
            reading.set()
            finish.wait(10)
            return super().read(path)

    with mock.patch("app.enrollment.FaceCrypto", SlowCrypto), TestClient(create_app(engine.settings, engine)) as busy, \
            ThreadPoolExecutor() as pool:
        training = pool.submit(train, busy, "1001")
        assert reading.wait(5)
        sample = pool.submit(add, busy, "1001", textured(1))
        started = time.perf_counter()
        assert recognise(busy, 1).status_code == 200
        assert time.perf_counter() - started < 0.8 and not sample.done()  # answered while the sample was still waiting
        assert sample.result()["error"] == "TRAINING_IN_PROGRESS"
        assert busy.delete("/internal/v1/enrollments/1001", headers=H).status_code == 409
        finish.set()
        assert training.result().status_code == 200
        assert busy.get("/internal/v1/enrollments/1001", headers=H).json()["sampleCount"] == 3
