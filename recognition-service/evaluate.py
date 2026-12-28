"""Held-out evaluation of the LBPH model. Prints and optionally saves aggregate numbers only: no images, names or codes.

    python evaluate.py --train ../eval/train --test ../eval/test --json ../eval/report.json

Both folders use the dataset layout, <studentCode>_<name>/*.jpg, holding 200x200 face crops:
  * a test folder whose code is also in --train is a KNOWN person (use a different capture session than training);
  * a test folder whose code is not in --train is an UNKNOWN person (must never be accepted).
Use only photos of people who agreed to this. Files that appear in both folders are an error (data leakage).
"""
import argparse
import hashlib
import json
import os
import sys
import time

import cv2
import numpy as np

from app.config import Settings
from app.engine import RecognitionEngine


def load(root):
    """{student_code: [(sha256, gray_image)]}. Folders with the same code are merged."""
    people = {}
    for name in sorted(os.listdir(root)):
        folder = os.path.join(root, name)
        if not os.path.isdir(folder) or "_" not in name:
            continue
        for f in sorted(os.listdir(folder)):
            if not f.lower().endswith((".jpg", ".png")):
                continue
            path = os.path.join(folder, f)
            img = cv2.imread(path, cv2.IMREAD_GRAYSCALE)
            if img is not None:
                with open(path, "rb") as fh:
                    people.setdefault(name.split("_", 1)[0], []).append((hashlib.sha256(fh.read()).hexdigest(), img))
    return people


def evaluate(train, test, thresholds, settings=None, quality_gate=True):
    seen = {h for items in train.values() for h, _ in items}
    if any(h in seen for items in test.values() for h, _ in items):
        raise ValueError("the same file is in both train and test; results would be meaningless")
    if not train or not test:
        raise ValueError("train and test must both contain images")

    codes = sorted(train)
    faces = [img for c in codes for _, img in train[c]]
    labels = np.array([i for i, c in enumerate(codes) for _ in train[c]])
    model = cv2.face.LBPHFaceRecognizer_create()
    model.train(faces, labels)

    # Same quality gate as the live service, applied to the whole crop.
    engine = RecognitionEngine(settings or Settings.from_env(), lambda g: [], None, {})
    known, unknown, poor, ms = [], [], 0, []  # known: (correct_identity, distance); unknown: distance
    for code, items in test.items():
        for _, img in items:
            if quality_gate and engine.check_quality(img, (0, 0, img.shape[1], img.shape[0])) is not None:
                poor += 1
                continue
            started = time.perf_counter()
            label, distance = model.predict(img)
            ms.append((time.perf_counter() - started) * 1000)
            if code in train:
                known.append((codes[label] == code, distance))
            else:
                unknown.append(distance)

    def share(hits, total):
        return round(hits / total, 4) if total else None

    rows = []
    for t in thresholds:
        right = sum(ok and d <= t for ok, d in known)
        wrong = sum((not ok) and d <= t for ok, d in known)
        rows.append({
            "threshold": t,
            "knownAcceptedCorrectly": share(right, len(known)),
            "knownRejected": share(len(known) - right - wrong, len(known)),
            "knownAcceptedAsSomeoneElse": share(wrong, len(known)),
            "unknownAccepted": share(sum(d <= t for d in unknown), len(unknown)),
        })
    # Highest tested threshold that accepts nobody wrongly on this data; None if there is no unknown person to test.
    safe = [r["threshold"] for r in rows if r["unknownAccepted"] == 0 and not r["knownAcceptedAsSomeoneElse"]]
    return {
        "trainIdentities": len(train), "trainImages": len(faces),
        "knownTestPeople": sum(c in train for c in test), "knownTestImages": len(known),
        "unknownTestPeople": sum(c not in train for c in test), "unknownTestImages": len(unknown),
        "rejectedForQuality": poor,
        "predictMsMedian": round(float(np.median(ms)), 1) if ms else None,
        "highestSafeThresholdTested": max(safe) if safe else None,
        "thresholds": rows,
    }


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--train", required=True)
    p.add_argument("--test", required=True)
    p.add_argument("--thresholds", default="30,35,40,45,50,55,60,65,70")
    p.add_argument("--json", help="also write the report to this file")
    p.add_argument("--no-quality-gate", action="store_true",
                   help="score every test crop; use when the crops already passed the quality check before resizing "
                        "(prepare_public_faces.py does this, like the live service)")
    a = p.parse_args()
    try:
        report = evaluate(load(a.train), load(a.test), [float(t) for t in a.thresholds.split(",")],
                          quality_gate=not a.no_quality_gate)
    except ValueError as e:
        sys.exit(f"error: {e}")
    for k, v in report.items():
        if k != "thresholds":
            print(f"{k}: {v}")
    print(f"{'limit':>6} {'known ok':>9} {'known rejected':>15} {'wrong person':>13} {'unknown accepted':>17}")
    pct = lambda v: "n/a" if v is None else f"{v:.0%}"
    for r in report["thresholds"]:
        print(f"{r['threshold']:>6} {pct(r['knownAcceptedCorrectly']):>9} {pct(r['knownRejected']):>15} "
              f"{pct(r['knownAcceptedAsSomeoneElse']):>13} {pct(r['unknownAccepted']):>17}")
    if a.json:
        with open(a.json, "w") as f:
            json.dump(report, f, indent=2)


if __name__ == "__main__":
    main()
