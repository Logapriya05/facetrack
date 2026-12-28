# The original Python pipeline

FaceTrack grew from these three webcam scripts (August 2025). They still work on their own.

| File | What it does | Status |
|---|---|---|
| `dataset.py` | Webcam or image folder → 200x200 grey face crops in `dataset/<id>_<name>/` | in use |
| `trainer.py` | `dataset/` → `trainer/trainer.yml`, `labels.json` (label → name), `label_codes.json` (label → student ID), `model_meta.json` | in use |
| `recognizer.py` | Webcam or image folder → name on screen and a line in `attendance.csv` | standalone demo, not used by the app |

`dataset/`, `trainer/` and `attendance.csv` are in `.gitignore`: they hold biometric or personal data.

## Set-up (Python 3.10)
```bash
python -m venv .venv && .venv/Scripts/activate     # Linux/macOS: source .venv/bin/activate
pip install -r requirements-scripts.txt
```
LBPH lives in `cv2.face`, which only the **contrib** build of OpenCV has (`opencv-contrib-python`, 4.10.0.84). With plain
`opencv-python` installed instead, or as well, you get `module 'cv2' has no attribute 'face'`.

## Running
```bash
python dataset.py                                         # webcam
python dataset.py --images photos --id 1001 --name Asha   # no camera: photos from a folder
python trainer.py                                         # --dataset, --trainer, --model-version
python recognizer.py                                      # webcam; --threshold (default 60), --camera, --csv
python recognizer.py --images photos                      # no camera: one line per face
```
People enrolled with these scripts also need their consent recorded in the dashboard, or their check-ins go to manual review.

Without options the scripts use the same folders, camera and limit as before. A missing camera, folder or model now gives a
one-line explanation. The limit of 60 accepts most unknown people ([evaluation.md](evaluation.md)); the app uses 45.

With `FACE_DATA_KEY` set, the app stores encrypted files that these scripts cannot read: see [privacy.md](privacy.md).

## Model files belong together
`model_meta.json` records the version (if given), training time, OpenCV version, number of people and samples, a fingerprint
of the training images, and SHA-256 checksums of `trainer.yml` and `label_codes.json`. The recognition service refuses to load
a model whose files do not match the checksums, because a mixed pair could give a face another student's code. Recognition then
answers `503 MODEL_UNAVAILABLE` and check-ins go to manual review. Fix it by retraining. The distance limit and where it came
from (`threshold_version`) are stored with the model version in the `recognition_models` table.
