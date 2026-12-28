"""Draws the faces of the public demo and trains its model. No photo of any person is used.

    python build_public_demo.py --models <folder> --photos <folder>

Runs while the public demo image is built (deploy/public-demo/Dockerfile). Writes the model files the recognition service
loads, and the check-in photos a visitor can choose: one per student (DEMO1001.jpg ...) that was kept out of training, plus
stranger.jpg, two-faces.jpg and no-face.jpg. The build stops if any photo does not give the answer the demo promises.
"""
import argparse
import json
import os
import sys

import cv2
import numpy as np

from app.config import Settings
from app.engine import CROP_SIZE, RecognitionEngine, haar_detector, load_lbph, load_model_version

STUDENTS = [f"DEMO{1001 + i}" for i in range(24)]  # same codes as DemoDataSeeder
STRANGER = 99
MODEL_VERSION = "lbph-public-demo"
LIMIT = 45.0  # the live limit, see docs/evaluation.md
TRAINING_SHOTS = 6
SIZE = 480

# Blue, green, red
SKIN = [(160, 200, 240), (145, 186, 232), (132, 174, 224), (122, 162, 212), (152, 192, 236), (138, 180, 226)]
HAIR = [(28, 24, 30), (34, 40, 62), (30, 30, 44), (52, 58, 84)]
SHIRT = [(140, 90, 40), (90, 120, 50), (70, 70, 160), (130, 70, 110), (60, 130, 170), (100, 100, 100)]
WALL = [(116, 98, 74), (92, 104, 78), (84, 88, 104), (106, 88, 94)]


def draw(person: int, shot: int = 0) -> np.ndarray:
    """Colour picture of one drawn person. `person` sets the features, `shot` only the position and the camera noise."""
    look, noise = np.random.default_rng(person), np.random.default_rng(1000 * person + shot)
    skin, hair = SKIN[person % len(SKIN)], HAIR[person % len(HAIR)]
    shade = tuple(int(c * 0.72) for c in skin)
    light = tuple(min(255, int(c * 1.09)) for c in skin)
    cx, cy = SIZE // 2 + int(noise.integers(-6, 7)), SIZE // 2 + int(noise.integers(-6, 7)) - 10
    eye_dx, brow = int(look.integers(41, 48)), int(look.integers(6, 11))
    mouth_w, nose_w, jaw = int(look.integers(26, 42)), int(look.integers(8, 14)), int(look.integers(94, 108))
    long_hair = person % 2 == 1

    img = np.full((SIZE, SIZE, 3), WALL[person % len(WALL)], np.uint8)
    if long_hair:
        cv2.ellipse(img, (cx, cy + 20), (jaw + 32, 170), 0, 0, 360, hair, -1, cv2.LINE_AA)
    cv2.ellipse(img, (cx, SIZE + 40), (190, 130), 0, 180, 360, SHIRT[person % len(SHIRT)], -1, cv2.LINE_AA)
    cv2.rectangle(img, (cx - 38, cy + 100), (cx + 38, cy + 172), shade, -1)  # neck
    for side in (-1, 1):
        cv2.ellipse(img, (cx + side * jaw, cy), (16, 28), 0, 0, 360, shade, -1, cv2.LINE_AA)  # ear
    cv2.ellipse(img, (cx, cy), (jaw, 138), 0, 0, 360, skin, -1, cv2.LINE_AA)
    cv2.ellipse(img, (cx, cy - 78), (jaw + 6, 72), 0, 180, 360, hair, -1, cv2.LINE_AA)
    cv2.ellipse(img, (cx, cy - 78), (jaw - 2, int(look.integers(8, 26))), 0, 0, 180, hair, -1, cv2.LINE_AA)  # fringe
    for side in (-1, 1):
        ex = cx + side * eye_dx
        cv2.ellipse(img, (ex, cy - 28), (30, 19), 0, 0, 360, shade, -1, cv2.LINE_AA)
        cv2.ellipse(img, (ex, cy - 25), (20, 10), 0, 0, 360, (245, 245, 245), -1, cv2.LINE_AA)
        cv2.circle(img, (ex, cy - 25), 9, (30, 26, 30), -1, cv2.LINE_AA)
        cv2.circle(img, (ex - 3, cy - 28), 2, (255, 255, 255), -1, cv2.LINE_AA)
        cv2.line(img, (ex - 25, cy - 51), (ex + 25, cy - 52 - side), hair, brow, cv2.LINE_AA)
    cv2.line(img, (cx, cy - 20), (cx, cy + 25), light, nose_w, cv2.LINE_AA)  # the nose is brighter than the eyes
    cv2.ellipse(img, (cx, cy + 32), (nose_w + 8, 7), 0, 0, 360, shade, -1, cv2.LINE_AA)
    cv2.ellipse(img, (cx, cy + 72), (mouth_w, 11), 0, 0, 180, (80, 70, 170), -1, cv2.LINE_AA)
    img = cv2.GaussianBlur(img, (5, 5), 0)

    # LBPH compares fine texture, so every person gets a grain of their own (direction and width).
    y, x = np.mgrid[0:SIZE, 0:SIZE]
    angle, width = (person % 8) * np.pi / 8, (5, 8, 13)[person // 8 % 3]
    if person == STRANGER:
        angle, width = np.pi / 16, 20
    grain = 9 * np.sin((x * np.cos(angle) + y * np.sin(angle)) * 2 * np.pi / width) + noise.normal(0, 1, (SIZE, SIZE))
    return (img + grain[..., None]).clip(0, 255).astype(np.uint8)


def jpeg(img: np.ndarray) -> bytes:
    return cv2.imencode(".jpg", img, [cv2.IMWRITE_JPEG_QUALITY, 90])[1].tobytes()


def gray(data: bytes) -> np.ndarray:
    return cv2.imdecode(np.frombuffer(data, np.uint8), cv2.IMREAD_GRAYSCALE)


def pictures(person: int, detect, count: int) -> list:
    """The first `count` pictures of this person in which exactly one face is found, with its box. Haar misses some."""
    found = []
    for shot in range(1, 4 * count):
        data = jpeg(draw(person, shot))
        boxes = detect(gray(data))
        if len(boxes) == 1:
            found.append((data, boxes[0]))
            if len(found) == count:
                return found
    sys.exit(f"error: only {len(found)} usable pictures of drawn person {person}")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--models", required=True)
    p.add_argument("--photos", required=True)
    a = p.parse_args()
    os.makedirs(a.models, exist_ok=True)
    os.makedirs(a.photos, exist_ok=True)

    detect = haar_detector()
    faces, labels, photos = [], [], {}
    for i, code in enumerate(STUDENTS):
        *training, held_out = pictures(i, detect, TRAINING_SHOTS + 1)
        photos[code] = held_out[0]
        for data, (x, y, w, h) in training:
            faces.append(cv2.resize(gray(data)[y:y + h, x:x + w], CROP_SIZE))
            labels.append(i)
    model = cv2.face.LBPHFaceRecognizer_create()
    model.train(faces, np.array(labels))
    model.write(os.path.join(a.models, "trainer.yml"))
    with open(os.path.join(a.models, "label_codes.json"), "w") as f:
        json.dump({str(i): code for i, code in enumerate(STUDENTS)}, f)
    with open(os.path.join(a.models, "model_meta.json"), "w") as f:
        json.dump({"modelVersion": MODEL_VERSION}, f)

    photos["stranger"] = pictures(STRANGER, detect, 1)[0][0]
    photos["two-faces"] = jpeg(np.hstack([draw(0), draw(1)]))
    photos["no-face"] = jpeg(np.full((SIZE, SIZE, 3), WALL[0], np.uint8))
    predictor, codes = load_lbph(a.models)
    engine = RecognitionEngine(Settings.from_env(), detect, predictor, codes)
    farthest, stranger = 0.0, None
    for name, data in photos.items():
        r = engine.recognize(gray(data))
        accepted = r.distance is not None and r.distance <= LIMIT
        ok = {"stranger": r.status == "MATCH_CANDIDATE" and not accepted, "two-faces": r.status == "MULTIPLE_FACES",
              "no-face": r.status == "NO_FACE"}.get(name, accepted and r.candidateStudentId == name)
        if not ok:
            sys.exit(f"error: {name}.jpg gives {r.status} {r.candidateStudentId} {r.distance}")
        if name == "stranger":
            stranger = r.distance
        elif accepted:
            farthest = max(farthest, r.distance)
        with open(os.path.join(a.photos, name + ".jpg"), "wb") as f:
            f.write(data)
    print(f"{load_model_version(a.models, '')}: {len(STUDENTS)} students, largest distance {farthest}, stranger {stranger}, limit {LIMIT}")


if __name__ == "__main__":
    main()
