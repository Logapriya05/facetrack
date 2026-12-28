# End-to-end demo script (about 10 minutes)

Use only people who have agreed to be enrolled, or the computer-generated faces described below.

## Separate demo copy (recommended)
The demo copy has its own database, face samples, model and ports, so real records and faces are never touched.
It holds 4 courses, 3 faculty, 24 fictional students (codes `DEMO1001`-`DEMO1024`) and about ten weeks of lectures. One
"Live demo session" in CS301 is always open, so *Check in* is never empty. The history is generated for display; it is
not the output of face recognition.

Once, after `pip install -r recognition-service/requirements.txt` and `npm ci` in `frontend/`:
```bash
docker compose exec db createdb -U <DB_USER> facetrack_demo     # or createdb with a local PostgreSQL
# optional, in .env: enroll yourself in the demo classes (password demo-password-123)
#   DEMO_PRESENTER_CODE=<student id>  DEMO_PRESENTER_NAME=<name>  DEMO_PRESENTER_EMAIL=<email>
```
Each time: `python scripts/run_demo.py`, then open http://localhost:5174. Ctrl+C stops it.

Once, while it runs, give the demo students faces (a few minutes):
```bash
cd recognition-service      # set MODEL_DIR=../demo/trainer first (PowerShell: $env:MODEL_DIR="../demo/trainer")
python load_demo_faces.py --admin-email <ADMIN_EMAIL> --admin-password <ADMIN_PASSWORD>
```
- **Faces:** [DigiFace-1M](https://github.com/microsoft/DigiFace1M) (Bae et al., WACV 2023), computer-generated, no real
  people, non-commercial research licence. Images stay in `demo/`, which git ignores. For another dataset, such as one from
  Kaggle, use `--source <folder>` (one sub-folder per person) and check its licence first.
- **Consent:** the script sets the consent flag because these faces belong to nobody. Never use it for real people.
- **Check-in photos:** use *Upload image (test mode)* with `demo/check-in/marked/` (accepted) or `demo/check-in/review/` (sent
  to manual review), signed in as the student in the file name (`DEMO1020` is `student1020@facetrack.local`).
- **Expect mostly manual review.** At the safe limit of 45, 2 of 355 photos kept out of training were accepted as the right
  student, 353 went to review and none matched someone else. These photos vary far more in light, pose and look than a webcam.
  For a live "marked", enroll the presenter with the camera just before the demo.
- **Start over:** stop the demo, drop and recreate `facetrack_demo`, and delete the `demo/` folder.

## Walk-through

1. **Admin — setup** (`ADMIN_EMAIL`): *Courses & classes* shows four classes with their faculty. If the presenter is not
   set in `.env`: *Students*, register them (student code = their ID) and enroll them in CS301 A via *Manage*.
2. **Admin — face enrollment:** *Students → Face enrollment*, tick consent, *Start camera*, *Capture 10 samples*
   two or three times while turning the head slightly. Show a rejected sample (two people in frame →
   `MULTIPLE_FACES`; covering the camera → `NO_FACE`).
3. **Admin — retrain:** *Recognition models → Retrain model*. A new `lbph-<timestamp>` version becomes active with
   the interim limit 45. Mention docs/evaluation.md: why 60 was unsafe.
4. **Faculty** (`faculty@facetrack.local` / `demo-password-123`): *My classes → New session* (now to +1 h), or use the open
   "Live demo session". Closing that one keeps it closed until its planned end or a restart.
5. **Student** (the presenter): *Check in → Camera → Capture* → `MARKED` (or `MANUAL_REVIEW_REQUIRED / LOW_CONFIDENCE`
   if lighting differs a lot from enrollment, which is the safe outcome). Check in again → `ALREADY_RECORDED`.
6. **Student** `student1001@facetrack.local`: check in with the presenter's face → `IDENTITY_MISMATCH`, never marked,
   and the other identity is not revealed.
7. **Faculty — session page:** the review queue shows the uncertain attempt; mark a student manually with a
   reason; correct it to ABSENT (audited). *Class check-in (kiosk)* shows the faculty-run mode.
8. **Failure path:** `docker compose stop recognition`, check in → `MANUAL_REVIEW_REQUIRED / RECOGNITION_UNAVAILABLE`,
   nothing marked. `docker compose start recognition`.
9. **Close session** → further check-ins get `409 SESSION_NOT_ACCEPTING`.
10. **Reports:** faculty *Report* with a date range and *Export CSV*; student *My attendance*; admin *Audit log*
    showing consent, retrain, manual marks and corrections.
11. **Privacy:** deactivate the presenter → the student list flags their face data → *Delete face data*; the model is rebuilt without them.
