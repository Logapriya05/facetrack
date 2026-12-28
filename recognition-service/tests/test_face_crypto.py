"""Encrypted samples and model files. Synthetic textures only."""
import dataclasses
import os

import pytest
from cryptography.fernet import Fernet
from fastapi.testclient import TestClient

from app.engine import ModelUnavailable, RecognitionEngine, load_lbph
from app.face_crypto import FaceCrypto, convert
from app.main import create_app
from tests.test_enrollment import H, add, setup, textured
from tests.test_recognitions import png

KEY = Fernet.generate_key().decode()


def app(settings, key):
    s = dataclasses.replace(settings, face_data_key=key)
    return TestClient(create_app(s, RecognitionEngine(s, lambda g: [(20, 20, 200, 200)], None, {})))


def files(folder):
    return sorted(f for _, _, names in os.walk(folder) for f in names)


def train(c):
    return c.post("/internal/v1/model/training", headers=H, json={"studentCodes": ["1001"]})


def test_plain_samples_stay_usable_after_turning_encryption_on(tmp_path):
    plain, s = setup(tmp_path)
    for _ in range(2):
        add(plain, "1001", textured(1))
    assert train(plain).status_code == 409  # needs 3
    add(plain, "1001", textured(1))
    assert train(plain).status_code == 200

    c = app(s, KEY)
    assert add(c, "1001", textured(1))["sampleCount"] == 4
    assert [f.endswith(".enc") for f in files(s.dataset_dir)].count(True) == 1
    assert train(c).json()["samples"] == 4
    # no readable model or student list is left behind
    assert files(s.model_dir) == ["label_codes.json.enc", "labels.json.enc", "model_meta.json", "trainer.yml.enc"]
    # Quotes and % never occur in encrypted (base64) text; a bare "1001" can, by chance.
    for name, readable in (("label_codes.json.enc", b'"1001"'), ("trainer.yml.enc", b"%YAML")):
        path = os.path.join(s.model_dir, name)
        assert readable in FaceCrypto(KEY).read(path) and readable not in open(path, "rb").read()

    _, codes = load_lbph(s.model_dir, FaceCrypto(KEY))
    assert codes == {"0": "1001"}
    r = c.post("/internal/v1/recognitions", headers=H, files={"image": ("x", png(textured(1)), "image/png")}).json()
    assert r["candidateStudentId"] == "1001"

    # and off again: samples written with the key need it, so decrypt them first
    assert train(app(s, "")).json()["error"] == "FACE_DATA_LOCKED"
    assert convert(s.dataset_dir, FaceCrypto(KEY), FaceCrypto()) == 1
    assert train(app(s, "")).json()["samples"] == 4
    assert "trainer.yml.enc" not in files(s.model_dir)


def test_missing_or_wrong_key_makes_the_model_unavailable(tmp_path):
    _, s = setup(tmp_path)
    c = app(s, KEY)
    for _ in range(3):
        add(c, "1001", textured(1))
    train(c)
    for key in ("", Fernet.generate_key().decode()):
        with pytest.raises(ModelUnavailable):
            load_lbph(s.model_dir, FaceCrypto(key))
    assert c.delete("/internal/v1/enrollments/1001", headers=H).json()["deletedSamples"] == 3


def test_convert_round_trip_keeps_every_byte(tmp_path):
    c, s = setup(tmp_path)
    add(c, "1001", textured(1))
    path = os.path.join(s.dataset_dir, "1001_Asha-Demo")
    before = {f: open(os.path.join(path, f), "rb").read() for f in os.listdir(path)}
    k = FaceCrypto(KEY)
    assert convert(s.dataset_dir, k, k) == 1 and convert(s.dataset_dir, k, k) == 0
    assert convert(s.dataset_dir, k, FaceCrypto()) == 1
    assert {f: open(os.path.join(path, f), "rb").read() for f in os.listdir(path)} == before


def test_malformed_key_fails_at_start():
    with pytest.raises(RuntimeError):
        FaceCrypto("not-a-key")
