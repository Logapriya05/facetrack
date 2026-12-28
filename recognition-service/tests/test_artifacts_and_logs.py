"""Model/label consistency, image size limits, log content and the original scripts. Drawn faces only."""
import json
import logging
import os
import struct
import subprocess
import sys

import cv2
import pytest

from app.config import Settings
from app.engine import ModelUnavailable, load_lbph, load_model_version
from app.image_validation import image_size, validate_image
from app.main import JsonFormatter
from tests.synthetic_face import draw_face, main as write_faces
from tests.test_enrollment import H, add, setup, textured, train
from tests.test_recognitions import client, png, post

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


def trained(tmp_path):
    c, s = setup(tmp_path)
    for code in ("1001", "1002"):
        for _ in range(3):
            add(c, code, textured(int(code)))
    version = train(c, "1001", "1002").json()["modelVersion"]
    return s, version


def test_model_files_load_together_and_carry_metadata(tmp_path):
    s, version = trained(tmp_path)
    _, codes = load_lbph(s.model_dir)
    assert sorted(codes.values()) == ["1001", "1002"]
    meta = json.loads((tmp_path / "trainer" / "model_meta.json").read_text())
    assert load_model_version(s.model_dir, "x") == version == meta["modelVersion"]
    assert meta["trainedAt"] and meta["opencvVersion"] == cv2.__version__ and len(meta["datasetFingerprint"]) == 64


@pytest.mark.parametrize("name,content", [
    ("label_codes.json", '{"0": "1002", "1": "1001"}'),  # swapped mapping: would mark the wrong student
    ("trainer.yml", "%YAML:1.0\n---\n"),
])
def test_mixed_model_files_are_refused(tmp_path, name, content):
    s, _ = trained(tmp_path)
    (tmp_path / "trainer" / name).write_text(content)
    with pytest.raises(ModelUnavailable):
        load_lbph(s.model_dir)


def test_corrupt_model_without_metadata_is_unavailable(tmp_path):
    (tmp_path / "trainer.yml").write_text("not a model")
    (tmp_path / "label_codes.json").write_text("{}")
    with pytest.raises(ModelUnavailable):
        load_lbph(str(tmp_path))


def test_image_dimensions_are_limited_before_decoding():
    img = draw_face(1)[:300, :200]
    for ext in (".png", ".jpg"):
        assert image_size(cv2.imencode(ext, img)[1].tobytes()) == (200, 300)
    data = bytearray(png(img))
    data[16:24] = struct.pack(">II", 50_000, 50_000)  # small file that claims 2.5 gigapixels
    assert validate_image(bytes(data), "image/png", 2_000_000).reason == "BAD_DIMENSIONS"
    assert validate_image(b"\xff\xd8\xff", "image/jpeg", 2_000_000).reason == "UNDECODABLE"


def test_logs_are_json_and_hold_no_student_code(tmp_path, caplog):
    c, _ = setup(tmp_path)
    with caplog.at_level(logging.INFO, logger="recognition"):
        c.post("/internal/v1/enrollments/SECRET1/samples", headers={**H, "X-Request-Id": "abc-1"},
               files={"image": ("x.png", png(textured(1)), "image/png")})
        c.delete("/internal/v1/enrollments/SECRET1", headers=H)
    lines = [JsonFormatter().format(r) for r in caplog.records if r.name == "recognition"]
    assert any(json.loads(line).get("requestId") == "abc-1" for line in lines)
    assert "SECRET1" not in "".join(lines)


def test_unsafe_request_id_is_dropped():
    c = client([])
    r = c.post("/internal/v1/recognitions", headers={**H, "X-Request-Id": "a b\"}{"},
               files={"image": ("x", png(textured(1)), "image/png")})
    assert r.json()["requestId"] is None
    assert post(c, png(textured(1))).json()["requestId"] == "req-1"


# ---- original scripts, run without a camera ----

def script(name, *args, cwd):
    return subprocess.run([sys.executable, os.path.join(ROOT, name), *args], cwd=cwd, capture_output=True, text=True,
                          env={**os.environ, "PYTHONIOENCODING": "utf-8"})


def test_original_scripts_work_from_image_files(tmp_path, monkeypatch):
    monkeypatch.setattr(sys, "argv", ["x", "--out", str(tmp_path / "photos")])
    write_faces()
    stranger = tmp_path / "photos" / "stranger.png"
    stranger.rename(tmp_path / "stranger.png")

    r = script("dataset.py", "--images", "photos", "--id", "1001", "--name", "Drawn", cwd=tmp_path)
    assert r.returncode == 0 and "Saved 6 images" in r.stdout, r.stdout + r.stderr
    r = script("trainer.py", "--model-version", "lbph-test", cwd=tmp_path)
    assert r.returncode == 0, r.stdout + r.stderr
    _, codes = load_lbph(str(tmp_path / "trainer"))  # the service accepts what trainer.py writes
    assert codes == {"0": "1001"} and load_model_version(str(tmp_path / "trainer"), "x") == "lbph-test"

    (tmp_path / "photos" / "stranger.png").write_bytes((tmp_path / "stranger.png").read_bytes())
    r = script("recognizer.py", "--images", "photos", cwd=tmp_path)
    assert "known_1.png: Drawn" in r.stdout and "stranger.png: Unknown" in r.stdout, r.stdout + r.stderr
    assert (tmp_path / "attendance.csv").read_text().count("Present") == 1


def test_original_scripts_explain_what_is_missing(tmp_path):
    for name, args, text in [
        ("dataset.py", ("--camera", "99"), "Camera 99 could not be opened"),
        ("trainer.py", (), "Dataset folder not found"),
        ("recognizer.py", (), "Run trainer.py first"),
    ]:
        r = script(name, *args, cwd=tmp_path)
        assert r.returncode != 0 and text in r.stderr and "Traceback" not in r.stderr, r.stderr
