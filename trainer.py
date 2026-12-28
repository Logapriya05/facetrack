"""Train the LBPH model from dataset/<id>_<name>/ and write it to trainer/.

    python trainer.py [--dataset dataset] [--trainer trainer] [--model-version lbph-2027-01]
"""
import argparse
import hashlib
import json
import os
import sys
from datetime import datetime, timezone

import cv2
import numpy as np


def sha256(path):
    with open(path, "rb") as f:
        return hashlib.sha256(f.read()).hexdigest()


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--dataset", default="dataset")
    p.add_argument("--trainer", default="trainer")
    p.add_argument("--model-version", help="recorded with the model; without it the recognition service "
                                           "uses its MODEL_VERSION setting")
    a = p.parse_args()
    dataset_path, trainer_path = a.dataset, a.trainer
    if not os.path.isdir(dataset_path):
        sys.exit(f"[ERROR] Dataset folder not found: {dataset_path}. Run dataset.py first.")

    recognizer = cv2.face.LBPHFaceRecognizer_create()
    detector = cv2.CascadeClassifier(cv2.data.haarcascades + "haarcascade_frontalface_default.xml")

    face_samples = []
    ids = []
    label_map = {}  # For saving IDs → Names
    label_codes = {}  # For saving IDs → Student IDs (used by recognition-service)
    file_hashes = []

    current_id = 0

    # Loop through each student folder
    for folder in os.listdir(dataset_path):
        folder_path = os.path.join(dataset_path, folder)
        if not os.path.isdir(folder_path):
            continue
        if "_" not in folder:
            print(f"[WARN] {folder} is not named <id>_<name>; skipped")
            continue

        user_id, user_name = folder.split("_", 1)
        label_map[current_id] = user_name
        label_codes[current_id] = user_id

        for file in os.listdir(folder_path):
            image_path = os.path.join(folder_path, file)
            img_numpy = cv2.imread(image_path, cv2.IMREAD_GRAYSCALE)
            if img_numpy is None:
                print(f"[WARN] Could not read {image_path}; skipped")
                continue
            file_hashes.append(sha256(image_path))

            faces = detector.detectMultiScale(img_numpy)
            for (x, y, w, h) in faces:
                face_samples.append(img_numpy[y:y+h, x:x+w])
                ids.append(current_id)

        current_id += 1

    if not face_samples:
        sys.exit(f"[ERROR] No faces found in {dataset_path}. The existing model was not changed.")

    # Train and save model
    recognizer.train(face_samples, np.array(ids))
    model_file = os.path.join(trainer_path, "trainer.yml")
    codes_file = os.path.join(trainer_path, "label_codes.json")
    try:
        os.makedirs(trainer_path, exist_ok=True)
        recognizer.write(model_file)

        # Save labels.json
        with open(os.path.join(trainer_path, "labels.json"), "w") as f:
            json.dump(label_map, f)

        # Save label_codes.json (label -> student ID) so the recognition service can
        # return a student ID instead of a display name. labels.json is unchanged.
        with open(codes_file, "w") as f:
            json.dump(label_codes, f)

        # The checksums tie the model and its label mapping together: the recognition service refuses a
        # mixed pair. This also replaces the version left by an earlier dashboard retrain.
        meta = {
            "trainedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
            "identities": len(set(ids)), "samples": len(face_samples),
            "datasetFingerprint": hashlib.sha256("".join(sorted(file_hashes)).encode()).hexdigest(),
            "opencvVersion": cv2.__version__,
            "artifacts": {"trainer.yml": sha256(model_file), "label_codes.json": sha256(codes_file)},
        }
        if a.model_version:
            meta["modelVersion"] = a.model_version
        with open(os.path.join(trainer_path, "model_meta.json"), "w") as f:
            json.dump(meta, f, indent=2)
    except (OSError, cv2.error) as e:
        sys.exit(f"[ERROR] Cannot write the model to {trainer_path}: {e}")

    print(f"[INFO] {len(np.unique(ids))} faces trained. Model and labels saved in '{trainer_path}' folder.")


if __name__ == "__main__":
    main()
