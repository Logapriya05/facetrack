"""Standalone recognition demo: marks attendance.csv from the webcam or from a folder of photos.

    python recognizer.py                      # webcam, press q to quit
    python recognizer.py --images photos      # no camera: prints one line per detected face

The distance limit defaults to 60, the value of the original project. A held-out test showed that 60 accepts
most unknown people (docs/evaluation.md); the FaceTrack app uses 45. Try it here with --threshold 45.
"""
import argparse
import cv2
import json
import csv
import os
import sys
from datetime import datetime

parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
parser.add_argument("--trainer", default="trainer", help="folder with trainer.yml and labels.json")
parser.add_argument("--csv", default="attendance.csv")
parser.add_argument("--camera", type=int, default=0)
parser.add_argument("--images", help="read photos from this folder instead of the camera")
parser.add_argument("--threshold", type=float, default=60)
args = parser.parse_args()

# Load recognizer and label map
recognizer = cv2.face.LBPHFaceRecognizer_create()
try:
    recognizer.read(os.path.join(args.trainer, "trainer.yml"))
    with open(os.path.join(args.trainer, "labels.json"), "r") as f:
        label_map = json.load(f)
except (OSError, cv2.error):
    sys.exit(f"[ERROR] No readable model in '{args.trainer}'. Run trainer.py first.")

# Haar cascade
face_cascade = cv2.CascadeClassifier(cv2.data.haarcascades + "haarcascade_frontalface_default.xml")

# Ensure attendance.csv exists
if not os.path.exists(args.csv):
    with open(args.csv, "w", newline="") as f:
        writer = csv.writer(f)
        writer.writerow(["ID", "Name", "Date", "Time", "Status"])

# Track already marked attendance for today
already_marked = set()
today_date = datetime.now().strftime("%Y-%m-%d")

def mark_attendance(user_id, name):
    now = datetime.now()
    date = now.strftime("%Y-%m-%d")
    time = now.strftime("%H:%M:%S")

    # ✅ Only mark once per person per day
    if (user_id, date) in already_marked:
        return

    with open(args.csv, "a", newline="") as f:
        writer = csv.writer(f)
        writer.writerow([user_id, name, date, time, "Present"])

    already_marked.add((user_id, date))
    print(f"[INFO] Attendance marked for {name} at {time}")

if args.images:
    if not os.path.isdir(args.images):
        sys.exit(f"[ERROR] Image folder not found: {args.images}")
    for file in sorted(os.listdir(args.images)):
        image = cv2.imread(os.path.join(args.images, file), cv2.IMREAD_GRAYSCALE)
        if image is None:
            print(f"[WARN] Could not read {file}; skipped")
            continue
        for (x, y, w, h) in face_cascade.detectMultiScale(image, 1.3, 5):
            id_, conf = recognizer.predict(cv2.resize(image[y:y+h, x:x+w], (200, 200)))  # the size dataset.py stores
            name = label_map.get(str(id_), "Unknown") if conf < args.threshold else "Unknown"
            print(f"[INFO] {file}: {name} (distance {conf:.1f})")
            if conf < args.threshold:
                mark_attendance(id_, name)
    sys.exit()

cap = cv2.VideoCapture(args.camera)
if not cap.isOpened():
    sys.exit(f"[ERROR] Camera {args.camera} could not be opened. Close other apps that use it, check the camera "
             "permission, try --camera 1, or use --images <folder>.")
print("[INFO] Starting recognition. Press 'q' to quit.")

while True:
    ret, frame = cap.read()
    if not ret:
        break

    gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
    faces = face_cascade.detectMultiScale(gray, 1.3, 5)

    for (x, y, w, h) in faces:
        roi_gray = gray[y:y+h, x:x+w]
        id_, conf = recognizer.predict(cv2.resize(roi_gray, (200, 200)))  # the size dataset.py stores

        if conf < args.threshold:  # lower conf = better match
            name = label_map.get(str(id_), "Unknown")
            cv2.putText(frame, f"{name}", (x, y-10),
                        cv2.FONT_HERSHEY_SIMPLEX, 0.8, (0,255,0), 2)
            mark_attendance(id_, name)
        else:
            cv2.putText(frame, "Unknown", (x, y-10),
                        cv2.FONT_HERSHEY_SIMPLEX, 0.8, (0,0,255), 2)

        cv2.rectangle(frame, (x, y), (x+w, y+h), (255, 0, 0), 2)

    cv2.imshow("FaceTrack - Attendance", frame)

    if cv2.waitKey(1) & 0xFF == ord("q"):
        break

cap.release()
cv2.destroyAllWindows()
