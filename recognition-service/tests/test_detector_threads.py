import dataclasses
from concurrent.futures import ThreadPoolExecutor

import cv2
import numpy as np
from fastapi.testclient import TestClient

from app.engine import CROP_SIZE, RecognitionEngine, haar_detector
from app.main import create_app
from tests.synthetic_face import draw_face
from tests.test_recognitions import SETTINGS, png, post, textured


def test_parallel_detection_gives_the_same_boxes_as_one_at_a_time():
    detect = haar_detector()
    images = [draw_face(person, shot) for person in range(1, 7) for shot in range(5)]
    expected = [detect(image) for image in images]
    assert all(len(boxes) == 1 for boxes in expected)
    with ThreadPoolExecutor(8) as pool:
        assert list(pool.map(detect, images)) == expected


def test_parallel_recognition_gives_the_same_answers_as_one_at_a_time():
    detect = haar_detector()
    faces, labels = [], []
    for person in range(1, 5):
        for shot in range(4):
            image = draw_face(person, shot)
            x, y, w, h = detect(image)[0]
            faces.append(cv2.resize(image[y : y + h, x : x + w], CROP_SIZE))
            labels.append(person)
    model = cv2.face.LBPHFaceRecognizer_create()
    model.train(faces, np.array(labels))
    engine = RecognitionEngine(SETTINGS, detect, model, {str(p): f"S{p}" for p in range(1, 5)})
    images = [draw_face(person, shot) for person in range(1, 7) for shot in range(4, 8)]
    expected = [engine.recognize(image) for image in images]
    with ThreadPoolExecutor(8) as pool:
        assert list(pool.map(engine.recognize, images)) == expected


def test_a_photo_that_waited_too_long_is_not_checked():
    settings = dataclasses.replace(SETTINGS, max_wait_seconds=-1)
    engine = RecognitionEngine(settings, lambda g: 1 / 0, None, {})
    r = post(TestClient(create_app(settings, engine)), png(textured()))
    assert r.status_code == 504 and r.json()["error"] == "OVERLOADED"
