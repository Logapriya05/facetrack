"""Evaluation arithmetic with synthetic textures (no real faces)."""
from collections import Counter

import cv2
import numpy as np
import pytest

from evaluate import evaluate
from prepare_public_faces import crops
from tests.synthetic_face import draw_face


def person(seed, start, n=4):
    base = np.random.default_rng(seed).normal(128, 40, (200, 200))
    return [(f"{seed}-{i}", (base + np.random.default_rng(1000 + i).normal(0, 6, base.shape)).clip(0, 255).astype(np.uint8))
            for i in range(start, start + n)]


def test_known_accepted_and_unknown_rejected():
    train = {"1001": person(1, 0), "1002": person(2, 0)}
    test = {"1001": person(1, 10), "1002": person(2, 10), "9999": person(3, 10)}
    r = evaluate(train, test, [0.0, 1e9])
    assert (r["knownTestPeople"], r["knownTestImages"], r["unknownTestPeople"], r["unknownTestImages"]) == (2, 8, 1, 4)
    none, everyone = r["thresholds"]
    assert none["knownRejected"] == 1 and none["unknownAccepted"] == 0
    assert everyone["knownAcceptedCorrectly"] == 1 and everyone["unknownAccepted"] == 1
    assert r["highestSafeThresholdTested"] == 0.0


def test_no_unknown_people_means_no_safe_threshold_claim():
    r = evaluate({"1001": person(1, 0)}, {"1001": person(1, 10)}, [60.0])
    assert r["thresholds"][0]["unknownAccepted"] is None and r["highestSafeThresholdTested"] is None


def test_same_file_in_train_and_test_is_rejected():
    with pytest.raises(ValueError):
        evaluate({"1001": person(1, 0)}, {"1001": person(1, 3)}, [60.0])


def test_poor_quality_images_are_counted_not_scored():
    flat = [("flat", np.full((200, 200), 128, np.uint8))]
    r = evaluate({"1001": person(1, 0)}, {"1001": person(1, 10) + flat}, [60.0])
    assert r["rejectedForQuality"] == 1 and r["knownTestImages"] == 4


def test_prepare_counts_why_photos_are_refused(tmp_path):
    face = draw_face(1)
    photos = {"good": face, "empty": np.full_like(face, 90), "dark": (face * 0.22).astype(np.uint8)}
    for name, img in photos.items():
        cv2.imwrite(str(tmp_path / f"{name}.png"), img)
    outcomes = Counter()
    assert len(crops(str(tmp_path), outcomes)) == 1
    assert outcomes == {"USABLE": 1, "NO_FACE": 1, "TOO_DARK": 1}
