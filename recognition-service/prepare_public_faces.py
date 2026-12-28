"""Turn a public face dataset (one folder per person, e.g. LFW) into train/test folders for evaluate.py.

    python prepare_public_faces.py --source ../eval/lfw_funneled --out ../eval/public --known 20 --unknown 300

Faces are found and quality-checked like the live service, then saved as 200x200 grey crops.
Score them with `evaluate.py --no-quality-gate`.
  * KNOWN people (the first --known people with at least --min-images faces): half of their crops go to train, half to test.
  * UNKNOWN people (the next --unknown people): one crop each, test only. They must never be accepted.
People are taken in sorted-name order, so the same arguments always give the same split.
Folders are named PUB<number>_x: names from the source dataset are not copied.
Also prints how many of the photos it read would be refused before matching, and why.
"""
import argparse
import os
import sys
from collections import Counter

import cv2

from app.config import Settings
from app.engine import RecognitionEngine

CASCADE = cv2.CascadeClassifier(cv2.data.haarcascades + "haarcascade_frontalface_default.xml")
# Same quality gate as the live service, applied to the face at its original size (before the 200x200 resize).
ENGINE = RecognitionEngine(Settings.from_env(), lambda g: [], None, {})


def crops(folder, outcomes):
    """Usable face crops of one person. Counts what happened to each photo in outcomes."""
    out = []
    for f in sorted(os.listdir(folder)):
        gray = cv2.imread(os.path.join(folder, f), cv2.IMREAD_GRAYSCALE)
        if gray is None:
            continue
        boxes = CASCADE.detectMultiScale(gray, 1.3, 5)  # same as the service and dataset.py
        if len(boxes) != 1:
            outcomes["MULTIPLE_FACES" if len(boxes) else "NO_FACE"] += 1
            continue
        poor = ENGINE.check_quality(gray, tuple(int(v) for v in boxes[0]))
        outcomes[poor.value if poor else "USABLE"] += 1
        if poor is None:
            x, y, w, h = boxes[0]
            out.append(cv2.resize(gray[y:y + h, x:x + w], (200, 200)))
    return out


def save(images, folder):
    os.makedirs(folder, exist_ok=True)
    for i, img in enumerate(images):
        cv2.imwrite(os.path.join(folder, f"{i:03d}.jpg"), img)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--source", required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--known", type=int, default=20)
    p.add_argument("--min-images", type=int, default=20)
    p.add_argument("--unknown", type=int, default=300)
    a = p.parse_args()
    if os.path.exists(a.out) and os.listdir(a.out):
        sys.exit(f"error: {a.out} is not empty")

    people = sorted(d for d in os.listdir(a.source) if os.path.isdir(os.path.join(a.source, d)))
    sizes = {d: len(os.listdir(os.path.join(a.source, d))) for d in people}
    known_pool = [d for d in people if sizes[d] >= a.min_images]
    known, n = 0, 0
    outcomes = Counter()
    for d in known_pool:
        if known == a.known:
            break
        faces = crops(os.path.join(a.source, d), outcomes)
        if len(faces) < a.min_images // 2:
            continue
        n += 1
        save(faces[0::2], os.path.join(a.out, "train", f"PUB{n:04d}_x"))
        save(faces[1::2], os.path.join(a.out, "test", f"PUB{n:04d}_x"))
        known += 1
    unknown = 0
    for d in people:
        if unknown == a.unknown:
            break
        if d in known_pool:
            continue
        faces = crops(os.path.join(a.source, d), outcomes)
        if faces:
            n += 1
            save(faces[:1], os.path.join(a.out, "test", f"PUB{n:04d}_x"))
            unknown += 1
    print(f"known people: {known}, unknown people: {unknown}, written to {a.out}")
    total = sum(outcomes.values())
    print(f"photos read: {total}")
    for reason, count in outcomes.most_common():
        print(f"  {reason}: {count} ({count / total:.1%})")


if __name__ == "__main__":
    main()
