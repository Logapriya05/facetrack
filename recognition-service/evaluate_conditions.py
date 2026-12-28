"""How do lighting, pose and camera quality change check-ins? Uses computer-generated faces, so nobody's photo is needed.

    python evaluate_conditions.py --json ../eval/conditions.json      # downloads about 250 MB of DigiFace-1M, stores no image

Held-out photos that the service accepts are checked again after one simulated change each, through the same detection, quality
check and LBPH as the live service. Training photos are never tested. Also reports how many unfiltered photos are refused before
matching, and how long one check takes.
Dataset and licence (non-commercial research): see load_demo_faces.py. Simulated changes are not real rooms and real cameras.
"""
import argparse
import json
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from itertools import islice

import cv2
import numpy as np

from app.config import Settings
from app.engine import RecognitionEngine, haar_detector
from load_demo_faces import digiface_people, frame, usable


def light(factor):
    return lambda g: (g.astype(np.float32) * factor).clip(0, 255).astype(np.uint8)


def side_light(g):
    return (g * np.linspace(1.0, 0.25, g.shape[1], dtype=np.float32)).astype(np.uint8)


def tilt(degrees):
    def apply(g):
        h, w = g.shape
        m = cv2.getRotationMatrix2D((w / 2, h / 2), degrees, 1)
        return cv2.warpAffine(g, m, (w, h), borderMode=cv2.BORDER_REPLICATE)
    return apply


def turn(share):
    """Perspective change that shrinks one side of the picture, a rough stand-in for a turned head."""
    def apply(g):
        h, w = g.shape
        d = h * share
        m = cv2.getPerspectiveTransform(np.float32([[0, 0], [w, 0], [w, h], [0, h]]),
                                        np.float32([[0, 0], [w * (1 - share), d], [w * (1 - share), h - d], [0, h]]))
        return cv2.warpPerspective(g, m, (w, h), borderMode=cv2.BORDER_REPLICATE)
    return apply


def low_resolution(g):
    h, w = g.shape
    return cv2.resize(cv2.resize(g, (w // 2, h // 2), interpolation=cv2.INTER_AREA), (w, h), interpolation=cv2.INTER_LINEAR)


def noise(g):
    # Seeded per call, so every run gives the same numbers
    return (g + np.random.default_rng(0).normal(0, 12, g.shape)).clip(0, 255).astype(np.uint8)


def compressed(g):
    return cv2.imdecode(cv2.imencode(".jpg", g, [cv2.IMWRITE_JPEG_QUALITY, 25])[1], cv2.IMREAD_GRAYSCALE)


CONDITIONS = [
    ("none", "unchanged", lambda g: g),
    ("lighting", "half as bright", light(0.5)),
    ("lighting", "quarter as bright", light(0.25)),
    ("lighting", "1.5x as bright", light(1.5)),
    ("lighting", "light from one side", side_light),
    ("pose", "head tilted 10 degrees", tilt(10)),
    ("pose", "head tilted 20 degrees", tilt(20)),
    ("pose", "turned away slightly (simulated)", turn(0.10)),
    ("pose", "turned away more (simulated)", turn(0.20)),
    ("camera", "half the resolution", low_resolution),
    ("camera", "sensor noise", noise),
    ("camera", "strong JPEG compression", compressed),
]


def gray(jpeg):
    return cv2.imdecode(np.frombuffer(jpeg, np.uint8), cv2.IMREAD_GRAYSCALE)


def spread(items, n):
    """n items spread evenly over the list."""
    return [items[i * len(items) // n] for i in range(n)] if len(items) > n else list(items)


def build(engine, known, train_per_person):
    """Trains on photos the service accepts, as enrollment does. The person's other accepted photos become the test set.
    Returns the test set, the number of training photos, and every photo unfiltered (for the refusal rate)."""
    faces, labels, codes, tests, everything = [], [], {}, [], []
    for label, photos in enumerate(known):
        frames = [f for f in map(frame, photos) if f]
        everything += [(f"P{label}", gray(f)) for f in frames]
        good = usable(frames, engine)
        train = spread(good, train_per_person)
        chosen = set(train)
        for f in train:
            g = gray(f)
            x, y, w, h = engine.detector(g)[0]
            faces.append(cv2.resize(g[y:y + h, x:x + w], (200, 200)))
            labels.append(label)
        codes[str(label)] = f"P{label}"
        tests += [(f"P{label}", gray(f)) for f in good if f not in chosen]
    model = cv2.face.LBPHFaceRecognizer_create()
    model.train(faces, np.array(labels))
    engine.swap_model(model, codes, "evaluation")
    return tests, len(faces), everything


def refusals(engine, tests):
    """Why photos are refused before matching. Needs no model."""
    reasons = Counter()
    for _, image in tests:
        boxes = engine.detector(image)
        if len(boxes) != 1:
            reasons["NO_FACE" if len(boxes) == 0 else "MULTIPLE_FACES"] += 1
        elif reason := engine.check_quality(image, boxes[0]):
            reasons[reason.value] += 1
    return {"photos": len(tests), "refused": round(sum(reasons.values()) / len(tests), 4), "reasons": dict(reasons)}


def measure(engine, tests, limit):
    """tests: (code, image); code None = a person who is not enrolled."""
    known, unknown, refused, distances = Counter(), Counter(), Counter(), []
    for code, image in tests:
        r = engine.recognize(image)
        side = unknown if code is None else known
        side["photos"] += 1
        if r.distance is None:
            refused[(r.reasonCode or r.status).value] += 1
            continue
        side["matched"] += 1
        right = code is not None and r.candidateStudentId == code
        if right:
            known["closest"] += 1
            distances.append(r.distance)
        if r.distance <= limit:
            side["accepted" if right else "wrong"] += 1
    share = lambda n, total: round(n / total, 4) if total else None
    return {
        "refusedBeforeMatching": share(sum(refused.values()), len(tests)), "refusedReasons": dict(refused),
        "closestMatchIsRightPerson": share(known["closest"], known["matched"]),
        "medianDistanceToRightPerson": round(float(np.median(distances)), 1) if distances else None,
        "knownAccepted": share(known["accepted"], known["photos"]),
        "knownAcceptedAsSomeoneElse": share(known["wrong"], known["photos"]),
        "unknownAccepted": share(unknown["wrong"], unknown["photos"]),
    }


def latency(engine, tests):
    """Milliseconds from decoded photo to answer, one photo at a time (no network, no upload)."""
    times = []
    for _, image in tests[:200]:
        start = time.perf_counter()
        engine.recognize(image)
        times.append((time.perf_counter() - start) * 1000)
    return {"photos": len(times), "medianMs": round(float(np.median(times)), 1), "p95Ms": round(float(np.percentile(times, 95)), 1)}


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--known", type=int, default=20)
    p.add_argument("--unknown", type=int, default=100)
    p.add_argument("--train-per-person", type=int, default=10)
    p.add_argument("--limit", type=float, default=45)
    p.add_argument("--json")
    a = p.parse_args()

    engine = RecognitionEngine(Settings.from_env(), haar_detector(), None, {})
    people = digiface_people()
    tests, trained, everything = build(engine, list(islice(people, a.known)), a.train_per_person)
    known_photos = len(tests)
    # One accepted photo of each person who is not enrolled
    strangers = (usable([f for f in map(frame, photos[:24]) if f], engine)[:1] for photos in people)
    tests += [(None, gray(good[0])) for good in islice(filter(None, strangers), a.unknown)]

    report = {"dataset": "DigiFace-1M (computer-generated)", "limit": a.limit, "knownPeople": a.known, "trainPhotos": trained,
              "knownTestPhotos": known_photos, "unknownPeople": len(tests) - known_photos,
              "unfiltered": refusals(engine, everything), "latency": latency(engine, tests)}
    print(json.dumps(report, indent=2))
    # The conditions are independent and OpenCV releases the GIL, so they run side by side
    with ThreadPoolExecutor() as pool:
        results = list(pool.map(lambda c: measure(engine, [(code, c[2](image)) for code, image in tests], a.limit), CONDITIONS))
    pct = lambda v: "n/a" if v is None else f"{v:.0%}"
    print("| Kind | Condition | Refused before matching | Closest match is the right person | Median distance | Accepted | Taken for someone else | Unknown accepted |")
    print("|---|---|---|---|---|---|---|---|")
    for (kind, name, _), r in zip(CONDITIONS, results):
        print(f"| {kind} | {name} | {pct(r['refusedBeforeMatching'])} | {pct(r['closestMatchIsRightPerson'])} | "
              f"{r['medianDistanceToRightPerson']} | {pct(r['knownAccepted'])} | {pct(r['knownAcceptedAsSomeoneElse'])} | {pct(r['unknownAccepted'])} |")
    report["conditions"] = [{"kind": kind, "condition": name, **r} for (kind, name, _), r in zip(CONDITIONS, results)]
    if a.json:
        with open(a.json, "w") as f:
            json.dump(report, f, indent=2)


if __name__ == "__main__":
    main()
