# Setup and operation

For the two-minute version, see the quick start in the [README](../README.md).

## Run locally (without Docker)

```bash
cp .env.example .env     # edit values; never commit .env
# Postgres: create database "facetrack" owned by DB_USER

# recognition service (terminal 1)
cd recognition-service && python -m venv .venv && .venv/Scripts/activate   # Linux/macOS: source .venv/bin/activate
pip install -r requirements.txt
set RECOGNITION_SERVICE_TOKEN=... & set MODEL_DIR=../trainer & set MODEL_VERSION=lbph-baseline   # PowerShell: $env:NAME="..."
uvicorn app.main:app_factory --factory --port 8000

# backend (terminal 2) — env vars: DB_URL DB_USER DB_PASSWORD JWT_SECRET RECOGNITION_SERVICE_TOKEN ADMIN_EMAIL ADMIN_PASSWORD
cd backend && mvn spring-boot:run          # add SPRING_PROFILES_ACTIVE=demo for demo data

# frontend (terminal 3)
cd frontend && npm install && npm run dev  # http://localhost:5173 (proxies /api to :8080)
```

Stop each with Ctrl+C.

If port 8080 is already in use, start the backend with `SERVER_PORT=8082` and the frontend with
`VITE_BACKEND_URL=http://localhost:8082`. For Docker Compose, set `DB_PORT`, `BACKEND_PORT` or `FRONTEND_PORT` in `.env`.

## Run with Docker Compose

```bash
cp .env.example .env && docker compose up --build   # UI http://localhost:3000, API http://localhost:8080
docker compose down                                 # stop (add -v to delete the database volume)
```

The recognition container mounts `./trainer` and `./dataset` (both writable, for dashboard enrollment and retraining; on Linux hosts make them writable by the container user). Containers cannot open your webcam; the browser does the
capture and uploads one frame, so this works the same in Docker. Faculty at the class kiosk also have an
**Upload image (test mode)** option; students have it only in the demo profile. *Verified on a Windows laptop: all four services ran, smoke test 12/12, enrollment and check-in worked in the containers.* CI builds the images online and repeats the checks on every pull request.

## Enroll faces

**From the dashboard (recommended):** as admin, open **Students → Face enrollment** for a student, tick the
consent box, then **Start camera → Capture 10 samples** (repeat until 20–30 samples are stored; at least 5 are
required). Then open **Recognition models → Retrain model**. The new model is trained on active students with consent,
registered and activated immediately, without a restart. From then on, when that student checks in and the face
matches within the threshold, they are marked **present** automatically. **Delete face data** removes a student's
samples, withdraws consent and rebuilds the model without them (or removes the model when nobody else is left to train on).

Samples are stored only by the recognition service, as 200x200 grey face crops in `dataset/<studentCode>_<name>/`
(the same layout as `dataset.py`). They are never stored in PostgreSQL or returned by any API.

**With the original scripts (still supported):**

```bash
pip install -r requirements-scripts.txt
python dataset.py        # folder name dataset/<studentCode>_<name>; use only consenting people
python trainer.py        # writes trainer/trainer.yml, trainer/labels.json and trainer/label_codes.json
```

Both also read photos from a folder instead of the camera: see [docs/python-pipeline.md](python-pipeline.md). The student code you type in
`dataset.py` must equal the **student code** registered in FaceTrack's admin screen.

## Tests

```bash
cd recognition-service && pip install -r requirements-dev.txt && python -m pytest      # 46 tests
cd backend && mvn test        # 56 tests; needs Postgres DB "facetrack_test" (TEST_DB_URL/USER/PASSWORD)
cd frontend && npm run build  # type check + production build
python scripts/smoke_test.py --admin-email ... --admin-password ...   # against a running stack

# Website tests in a browser, on a throwaway demo stack (they need the drawn face that the smoke test enrolls)
python recognition-service/tests/synthetic_face.py --out faces
python scripts/smoke_test.py --admin-email ... --admin-password ... --face-images faces
cd frontend && npx playwright install chromium && FACE_IMAGES=../faces ADMIN_EMAIL=... ADMIN_PASSWORD=... npm run e2e
python scripts/load_test.py --image faces/stranger.png   # many check-ins at once
```
CI (`.github/workflows/ci.yml`) runs all of the above on every pull request, plus a clean `docker compose build` and the
smoke test against the running containers, including enrolling, retraining and checking in with a drawn face (no real person).

## Accuracy check
Use held-out photos of consenting people only: `cd recognition-service && python evaluate.py --train ../eval/train
--test ../eval/test`. Test photos must come from a different capture session than training. A test folder whose code is
not in training counts as an unknown person. The report has totals only. `eval/` is ignored by git.
Public faces: `prepare_public_faces.py`. Results so far: [docs/evaluation.md](evaluation.md).

## API description, logs and metrics
- OpenAPI: `http://localhost:8080/swagger-ui.html` (JSON at `/v3/api-docs`). Set `API_DOCS_ENABLED=false` to turn it off.
- Every response has an `X-Request-Id`; the same id is in the log lines of both services. Docker Compose logs JSON.
- Metrics, admin token required: `/actuator/metrics/facetrack.recognition.latency`, `facetrack.recognition.decisions`,
  `facetrack.attendance.duplicates`. They hold totals only and restart at zero with the backend.

## Environment variables

| Variable | Used by | Example |
|---|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | backend | `jdbc:postgresql://localhost:5432/facetrack` |
| `JWT_SECRET` (32+ chars), `JWT_TTL` | backend | `PT1H` |
| `ADMIN_EMAIL`, `ADMIN_PASSWORD` (12+) | backend | first admin only |
| `DEMO_PRESENTER_CODE`, `DEMO_PRESENTER_NAME`, `DEMO_PRESENTER_EMAIL` | backend, demo profile | optional extra student in the demo classes |
| `RECOGNITION_BASE_URL` | backend | `http://localhost:8000` |
| `RECOGNITION_SERVICE_TOKEN` | both | shared secret |
| `RECOGNITION_CONNECT_TIMEOUT`, `RECOGNITION_READ_TIMEOUT` | backend | `PT2S`, `PT5S` |
| `CORS_ALLOWED_ORIGINS` | backend | `http://localhost:5173` |
| `STUDENT_PHOTO_UPLOAD` | backend | `false`: students must use the camera. The demo profile always allows saved photos |
| `MAX_CHECK_IN_ATTEMPTS` | backend | `10` per student and session (demo profile: 100) |
| `MODEL_DIR`, `MODEL_VERSION` | recognition | `../trainer`, `lbph-baseline` (a retrained model's version comes from `model_meta.json`) |
| `DATASET_DIR`, `MIN_SAMPLES_PER_STUDENT` | recognition | `../dataset`, `5` |
| `FACE_DATA_KEY` | recognition | optional; encrypts stored face data, see [docs/privacy.md](privacy.md) |
| `API_DOCS_ENABLED` | backend | `true` |
| `LOGGING_STRUCTURED_FORMAT_CONSOLE` | backend | `logstash` for JSON log lines |
| `MAX_IMAGE_BYTES`, `MAX_IMAGE_PIXELS`, `MIN_FACE_PX`, `MIN_SHARPNESS`, `MIN_BRIGHTNESS`, `MAX_BRIGHTNESS` | recognition | quality gates |
