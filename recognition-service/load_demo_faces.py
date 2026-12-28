"""Enroll demo students (codes DEMO1001...) with faces from a public dataset. For the demo database only.

    python load_demo_faces.py --base http://localhost:8090 --admin-email ... --admin-password ...

Default source: DigiFace-1M (Microsoft), computer-generated faces that belong to no real person. Licence: non-commercial
research use, https://github.com/microsoft/DigiFace1M/blob/main/LICENSE. Only the first part of the
multi-gigabyte zip is read. To use another dataset (for example one downloaded from Kaggle), pass --source <folder> with one
sub-folder per person, and check that its licence allows this use.

Samples go through the normal admin API (consent flag, face detection, quality checks), then the model is retrained.
Photos kept out of training are saved in <out>/check-in/, sorted by what a check-in with them gives at the current limit:
  marked/   accepted as the right student        review/   not confident enough, goes to manual review
They are picked for demonstration. They say nothing about accuracy; see docs/evaluation.md for that.
"""
import argparse
import os
import re
import struct
import sys
import urllib.request
from collections import defaultdict

import cv2
import numpy as np

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "scripts"))
from smoke_test import Api  # noqa: E402

DIGIFACE = "https://facesyntheticspubwedata.z6.web.core.windows.net/wacv-2023/subjects_0-1999_72_imgs.zip"
IMAGE = (".png", ".jpg", ".jpeg", ".pgm")
CANVAS = 480
MAX_ENLARGE = 1.5  # small dataset crops must reach the 80 px face minimum, but enlarging more fails the blur check


def digiface_people():
    """Yields each person's photos while reading the zip from its start, so only the first few
    megabytes are downloaded. The archive stores people one after another, uncompressed."""
    with urllib.request.urlopen(DIGIFACE, timeout=60) as r:
        person, photos = None, {}
        while True:
            header = r.read(30)
            if header[:4] != b"PK\x03\x04":
                break
            flags, method = struct.unpack("<HH", header[6:10])
            size, _, name_length, extra_length = struct.unpack("<IIHH", header[18:30])
            if flags & 8 or method != 0:
                sys.exit("error: the DigiFace-1M archive has changed; download it yourself and use --source")
            name = r.read(name_length).decode()
            r.read(extra_length)
            data = r.read(size)
            m = re.search(r"(\d+)/(\d+)\.png$", name)
            if not m:
                continue
            if m[1] != person and photos:
                yield [photos[n] for n in sorted(photos)]
                photos = {}
            person = m[1]
            photos[int(m[2])] = data
        if photos:
            yield [photos[n] for n in sorted(photos)]


def folder_people(root):
    for name in sorted(os.listdir(root)):
        folder = os.path.join(root, name)
        if os.path.isdir(folder):
            files = [os.path.join(folder, f) for f in sorted(os.listdir(folder)) if f.lower().endswith(IMAGE)]
            yield [open(f, "rb").read() for f in files]


def frame(data):
    """Dataset images are tight crops; place them on a larger canvas like a webcam frame. Returns JPEG bytes or None."""
    img = cv2.imdecode(np.frombuffer(data, np.uint8), cv2.IMREAD_COLOR)
    if img is None:
        return None
    scale = min(MAX_ENLARGE, CANVAS * 0.8 / max(img.shape[:2]))
    img = cv2.resize(img, None, fx=scale, fy=scale, interpolation=cv2.INTER_CUBIC)
    h, w = img.shape[:2]
    top, left = (CANVAS - h) // 2, (CANVAS - w) // 2
    img = cv2.copyMakeBorder(img, top, CANVAS - h - top, left, CANVAS - w - left, cv2.BORDER_REPLICATE)
    return cv2.imencode(".jpg", img, [cv2.IMWRITE_JPEG_QUALITY, 95])[1].tobytes()


def usable(frames, engine):
    good = []
    for f in frames:
        gray = cv2.imdecode(np.frombuffer(f, np.uint8), cv2.IMREAD_GRAYSCALE)
        boxes = engine.detector(gray)
        if len(boxes) == 1 and engine.check_quality(gray, boxes[0]) is None:
            good.append(f)
    return good


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--base", default="http://localhost:8090")
    p.add_argument("--admin-email", required=True)
    p.add_argument("--admin-password", required=True)
    p.add_argument("--source", help="folder with one sub-folder per person (default: download DigiFace-1M samples)")
    p.add_argument("--out", default="../demo")
    p.add_argument("--samples", type=int, default=20, help="photos to enroll per student")
    p.add_argument("--held-out", type=int, default=4, help="least number of photos per student kept out of training")
    a = p.parse_args()

    from app.config import Settings
    from app.engine import RecognitionEngine, haar_detector
    engine = RecognitionEngine(Settings.from_env(), haar_detector(), None, {})

    api = Api(a.base)
    admin, _ = api.login(a.admin_email, a.admin_password)
    status, students = api.call("GET", "/api/v1/admin/students", admin)
    students = [s for s in students if s["studentCode"].startswith("DEMO")] if status == 200 else []
    if not students:
        sys.exit("error: no DEMO students here. Start the backend with SPRING_PROFILES_ACTIVE=demo on an empty database")
    todo = [s for s in sorted(students, key=lambda s: s["studentCode"]) if s["faceSamples"] == 0]

    people = folder_people(a.source) if a.source else digiface_people()
    held_out = {}
    for s in todo:
        good = []
        while len(good) < a.samples + a.held_out:
            photos = next(people, None)
            if photos is None:
                sys.exit(f"error: the dataset has too few people with {a.samples + a.held_out} usable photos")
            good = usable([f for f in map(frame, photos) if f], engine)
        status, body = api.call("POST", f"/api/v1/admin/students/{s['id']}/face-enrollment/consent", admin, {"consentConfirmed": True})
        if status != 200:
            sys.exit(f"error: consent for {s['studentCode']}: {status} {body}")
        # Enroll photos spread evenly over the set; every other usable photo is kept out of training
        enrolled = {i * len(good) // a.samples for i in range(a.samples)}
        train = [g for i, g in enumerate(good) if i in enrolled]
        test = [g for i, g in enumerate(good) if i not in enrolled]
        saved = 0
        for photo in train:
            status, body = api.call("POST", f"/api/v1/admin/students/{s['id']}/face-enrollment/samples", admin,
                                    files={"image": ("sample.jpg", photo, "image/jpeg")})
            saved += status == 200 and body["accepted"]
        held_out[s["studentCode"]] = (s["displayName"], test)
        print(f"{s['studentCode']} {s['displayName']}: {saved} samples")

    status, body = api.call("POST", "/api/v1/admin/recognition-models/train", admin, timeout=180)
    if status != 200:
        sys.exit(f"error: training failed: {status} {body}")
    print(f"model {body['modelVersion']}: {body['identities']} students, {body['samples']} samples")
    sort_check_in_photos(api, admin, held_out, os.path.join(a.out, "check-in"))


def sort_check_in_photos(api, admin, held_out, out):
    """Classifies the held-out photos with the model that is now live, at the active limit."""
    from app.config import Settings
    from app.engine import RecognitionEngine, haar_detector, load_lbph
    settings = Settings.from_env()
    predictor, codes = load_lbph(settings.model_dir)
    engine = RecognitionEngine(settings, haar_detector(), predictor, codes)
    _, models = api.call("GET", "/api/v1/admin/recognition-models", admin)
    limit = next(m["distanceThreshold"] for m in models if m["active"])
    counts = defaultdict(int)
    for code, (name, photos) in held_out.items():
        for i, photo in enumerate(photos, 1):
            r = engine.recognize(cv2.imdecode(np.frombuffer(photo, np.uint8), cv2.IMREAD_GRAYSCALE))
            if r.distance is None or r.distance > limit:
                kind = "review"
            elif r.candidateStudentId == code:
                kind = "marked"
            else:
                counts["matched someone else (not saved)"] += 1
                continue
            counts[kind] += 1
            if kind == "review" and i > 2:
                continue  # two per student are plenty for a demo
            os.makedirs(os.path.join(out, kind), exist_ok=True)
            with open(os.path.join(out, kind, f"{code}_{name.replace(' ', '-')}_{i}.jpg"), "wb") as f:
                f.write(photo)
    print(f"photos kept out of training, checked at limit {limit} (saved in {out}): " + ", ".join(f"{k} {v}" for k, v in sorted(counts.items())))


if __name__ == "__main__":
    main()
