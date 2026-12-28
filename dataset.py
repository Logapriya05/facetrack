"""Collect up to 100 face crops for one student into dataset/<id>_<name>/.

    python dataset.py                                   # webcam, asks for ID and name
    python dataset.py --images photos --id 1001 --name Asha   # no camera: read photos from a folder
"""
import argparse
import os
import sys

import cv2


def frames_from_folder(folder):
    for name in sorted(os.listdir(folder)):
        if name.lower().endswith((".jpg", ".jpeg", ".png")):
            frame = cv2.imread(os.path.join(folder, name))
            if frame is None:
                print(f"[WARN] Could not read {name}; skipped")
                continue
            yield frame


def frames_from_camera(cap):
    while True:
        ret, frame = cap.read()
        if not ret:
            print("[ERROR] The camera stopped sending frames.")
            return
        yield frame


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--dataset", default="dataset", help="folder that holds one sub-folder per student")
    p.add_argument("--camera", type=int, default=0)
    p.add_argument("--images", help="read photos from this folder instead of the camera")
    p.add_argument("--id", help="student ID (asked if missing)")
    p.add_argument("--name", help="student name (asked if missing)")
    a = p.parse_args()

    # Load Haar cascade for face detection
    face_cascade = cv2.CascadeClassifier(cv2.data.haarcascades + "haarcascade_frontalface_default.xml")

    # Open the source before asking for details, so a camera problem shows up first.
    cap = None
    if a.images:
        if not os.path.isdir(a.images):
            sys.exit(f"[ERROR] Image folder not found: {a.images}")
        frames = frames_from_folder(a.images)
    else:
        cap = cv2.VideoCapture(a.camera)
        if not cap.isOpened():
            sys.exit(f"[ERROR] Camera {a.camera} could not be opened. Close other apps that use it, check the camera "
                     "permission, try --camera 1, or use --images <folder>.")
        frames = frames_from_camera(cap)

    user_id = a.id or input("Enter Student ID: ")
    user_name = a.name or input("Enter Student Name: ")

    folder_name = f"{a.dataset}/{user_id}_{user_name}"
    try:
        os.makedirs(folder_name, exist_ok=True)
    except OSError as e:
        sys.exit(f"[ERROR] Cannot create {folder_name}: {e.strerror}")

    print("\n[INFO] Starting face collection...")
    if cap:
        print("[INFO] Look at the camera and press 'q' to quit.\n")

    count = 0
    for frame in frames:
        gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
        faces = face_cascade.detectMultiScale(gray, 1.3, 5)

        for (x, y, w, h) in faces:
            count += 1
            face = cv2.resize(gray[y:y+h, x:x+w], (200, 200))
            if not cv2.imwrite(f"{folder_name}/{user_id}_{user_name}_{count}.jpg", face):
                sys.exit(f"[ERROR] Cannot write to {folder_name}. Check the folder permission and free disk space.")

            cv2.rectangle(frame, (x, y), (x+w, y+h), (0, 255, 0), 2)

        if cap:
            cv2.imshow("Dataset Collector", frame)
            if cv2.waitKey(1) & 0xFF == ord("q"):
                break
        if count >= 100:
            break

    if cap:
        cap.release()
        cv2.destroyAllWindows()
    print(f"\n[INFO] Saved {count} images in {folder_name}")


if __name__ == "__main__":
    main()
