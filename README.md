<p align="center"><img src="frontend/src/assets/logo-full.webp" alt="FaceTrack logo" width="260"></p>

# FaceTrack: attendance with face recognition as evidence, not proof

A full-stack class attendance system. A student takes one camera photo, a small Python service suggests who it is, and a
**Java Spring Boot backend decides** whether that is enough to record attendance. Anything uncertain goes to the teacher.

**Java 21 · Spring Boot 3.5 · Spring Security (JWT) · PostgreSQL · Flyway · Python · FastAPI · OpenCV · React · TypeScript · Docker · GitHub Actions**

**Status: completed** (December 2026). The features below are finished, and the main flows are covered by automated tests.

[![CI](https://github.com/Logapriya05/facetrack/actions/workflows/ci.yml/badge.svg)](https://github.com/Logapriya05/facetrack/actions/workflows/ci.yml)

**[Try the live demo](https://facetrack-demo.onrender.com)**: choose Student, Teacher or Admin, no account needed. It runs on a free host that
sleeps when idle, so the first visit can take a few minutes. People and faces are made up. [How the demo is protected](docs/public-demo.md)

![Demo: a student checks in, an unknown face goes to review, the teacher marks it by hand](docs/screenshots/demo.gif)

*All people and records shown are fictional. The faces are drawn by a script.*

**Contents:** [Problem](#the-problem-it-solves) · [Features](#features) · [Screenshots](#screenshots) · [How it works](#how-it-works) ·
[Engineering decisions](#engineering-decisions-worth-a-look) · [Quick start](#quick-start) · [Tests](#tests) · [Limits](#honest-limits) · [Repository](#repository)

## The problem it solves

Face matching is a guess with a distance score, and a wrong guess marks the wrong person present. So the model never writes
attendance. The backend accepts a match only if **all** of these hold: the session is open, the answer came from the active model
version, the distance is within that version's limit, the student has given consent, is enrolled in the class, and is the person who
signed in. A failure or timeout of the recognition service also leads to manual review, never to a mark.

## Features

| Role | Can do |
|---|---|
| Student | check in with the camera, see their own attendance |
| Faculty | open and close sessions, run a class kiosk, settle the review queue, mark or correct by hand with a reason, export reports as CSV |
| Admin | manage people and classes, record consent, capture faces, retrain the model with one click, read the audit log |

- Photos without a face, with several faces, or too dark, blurry or small are refused with a reason.
- Check-in photos are never stored. Enrolled face samples can be encrypted.
- Sign-in with JWT, a limit on wrong passwords, and access that ends at once when an account is deactivated.

## Screenshots

| Sign-in | Student check-in |
|---|---|
| ![Sign-in page](docs/screenshots/login.png) | ![Student check-in with the camera](docs/screenshots/student-checkin.png) |
| **Student's own attendance** | **Teacher's session page** |
| ![Student attendance history](docs/screenshots/my-attendance.png) | ![Session page with review queue and roster](docs/screenshots/faculty-session.png) |
| **Class report** | **Face enrollment with consent** |
| ![Class attendance report](docs/screenshots/class-report.png) | ![Face enrollment page](docs/screenshots/face-enrollment.png) |
| **Courses and classes** | |
| ![Admin page for courses and classes](docs/screenshots/admin-classes.png) | |

## How it works

```mermaid
flowchart LR
    B["React UI"] -- "JSON + JWT" --> J["Spring Boot backend<br/>rules, records, audit"]
    J --> D[(PostgreSQL)]
    J -- "photo + service token" --> P["FastAPI recognition service<br/>face detection, quality checks, LBPH"]
    P --> M[("model and face crops")]
```

## Engineering decisions worth a look

- **No double marking under concurrency.** A unique constraint with `INSERT ... ON CONFLICT DO NOTHING`, tested with parallel
  check-ins against a real PostgreSQL.
- **No database transaction during the recognition call.** The call can take 5 seconds; holding a pooled connection that long would
  exhaust the pool.
- **Withdrawing consent works at once.** Deleting face data removes the samples, blocks further matches and rebuilds the model without
  that person.
- **The match limit was measured, not guessed.** The original limit of 60 accepted 63% of strangers in a held-out test. At 45 it is about
  1%, at the cost of more manual reviews.
- **Corrections leave a trail.** Every manual mark and change needs a reason and is audited in the same transaction.

All decisions with their alternatives: [docs/decisions.md](docs/decisions.md).

## Quick start

Needs Docker with Compose. This starts all four services with fictional demo data:

```bash
cp .env.example .env                 # then set SPRING_PROFILES_ACTIVE=demo in it
mkdir -p trainer dataset             # Linux: chmod 777 trainer dataset
docker compose up --build            # http://localhost:3000
```

Sign in as `faculty@facetrack.local` or `student1001@facetrack.local` with `demo-password-123`, or as the admin from your `.env`.
The values in `.env.example` are placeholders for a local try-out. Change every one of them for any other use.

Without Docker, face enrollment and all settings: [docs/setup.md](docs/setup.md).

## Tests

| What | How many |
|---|---|
| Backend: rules, security, concurrency, against PostgreSQL | 59 |
| Recognition service | 46 |
| Browser tests of the main flows and the public demo | 9 |
| End-to-end checks on the running stack | 18 |

GitHub Actions runs all of them on every pull request, on freshly built Docker images. Only drawn faces are used.

## Honest limits

- **Recognition accuracy is modest.** Haar and LBPH are classic, light methods that react strongly to light and pose. At the safe limit, a
  known person's photo from another day often goes to manual review: only 28% were accepted automatically in the public-face test. See
  [docs/evaluation.md](docs/evaluation.md).
- **No liveness check.** A printed photo held to the camera can pass, so use it with a teacher in the room.
- **Only a demo is online.** It holds made-up data and resets itself. The full app is built and tested for one machine; a production
  deployment is not included.

The full list is in [docs/known-limitations.md](docs/known-limitations.md).

## Repository

| Folder | Contents |
|---|---|
| `backend/` | Spring Boot application and database migrations |
| `recognition-service/` | FastAPI service, evaluation scripts |
| `frontend/` | React application, browser tests |
| `dataset.py`, `trainer.py`, `recognizer.py` | the original webcam scripts this project grew from ([docs](docs/python-pipeline.md)) |
| `docs/` | [architecture](docs/architecture.md), [API examples](docs/api-examples.md), [service contract](docs/internal-contract.md), [privacy](docs/privacy.md), [deployment](docs/deployment.md), [public demo](docs/public-demo.md), [demo script](docs/demo.md) |
