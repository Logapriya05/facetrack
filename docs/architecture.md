# Architecture

## Diagram

```mermaid
flowchart LR
    B["Browser: React UI\n(camera capture)"] -- "HTTPS JSON + JWT\n/api/v1/**" --> S
    subgraph S["Spring Boot backend (modular monolith)"]
      direction TB
      A[auth / admin] --- SE[session] --- AT[attendance\npolicy + recorder] --- R[recognition client] --- E[enrollment] --- RP[report] --- AU[audit]
    end
    S -- "JDBC, Flyway" --> DB[(PostgreSQL)]
    S -- "X-Internal-Token\n/internal/v1/**" --> P["recognition-service (FastAPI)\nHaar detect, quality, LBPH"]
    P --- V1[("trainer/ model")]
    P --- V2[("dataset/ face crops")]
```

### One student check-in

```mermaid
sequenceDiagram
    actor S as Student (browser)
    participant J as Spring Boot
    participant P as recognition-service
    participant D as PostgreSQL
    S->>J: photo + JWT
    J->>D: enrolled? session open? already recorded?
    alt closed or outside the window
        J-->>S: 409 SESSION_NOT_ACCEPTING
    else accepting
        J->>P: photo + X-Internal-Token + X-Request-Id
        alt answer within 5 s
            P-->>J: status, candidate, distance, model version
            J->>J: limit, model version, enrollment, identity
        else timeout, error or bad answer
            J->>J: MANUAL_REVIEW_REQUIRED
        end
        J->>D: one transaction: result, INSERT ... ON CONFLICT DO NOTHING, audit
        J-->>S: MARKED, ALREADY_RECORDED, RETRY_CAPTURE or MANUAL_REVIEW_REQUIRED
    end
```

## Components

```
┌────────────┐  HTTPS/JSON + JWT   ┌──────────────────────── Spring Boot (modular monolith) ─────────────────────┐
│ React UI   │ ──────────────────> │ auth  admin  session  attendance  report  recognition  audit  people/academics│
│ (browser   │                     └───────┬───────────────────────────────┬──────────────────────────────────────┘
│  camera)   │                             │ JDBC (Flyway-managed)         │ WebClient, X-Internal-Token,
└────────────┘                             v                               v 2 s connect / 5 s read timeout
                                   ┌──────────────┐              ┌───────────────────────────────┐
                                   │ PostgreSQL   │              │ recognition-service (FastAPI) │
                                   └──────────────┘              │ Haar detect → quality → LBPH  │
                                                                 │ reads trainer/ (read-only)    │
                                                                 └───────────────────────────────┘
```

## Backend modules (`backend/src/main/java/com/facetrack`)

| Package | Responsibility |
|---|---|
| `auth` | Login, JWT issue/validate, role mapping, Problem Details for 401/403, first-admin bootstrap |
| `people`, `academics` | Students, faculty, courses, sections, enrollments, faculty assignments (entities + repositories) |
| `admin` | Admin registration/deactivation, catalogue, enrollment, assignment, model registry, audit listing, demo seeder |
| `session` | Attendance sessions (window, close), `AccessGuard` for object-level authorization |
| `recognition` | `RecognitionClient` (timeouts, schema validation), model versions + thresholds |
| `attendance` | `AttendancePolicyService` (pure rules), `AttendanceService` (orchestration), `AttendanceRecorder` (transactions) |
| `report` | Student own history, eligible sessions, faculty classes, class report + CSV |
| `audit` | Append-only audit events written in the same transaction as the change |

## Recognition-check flow (`POST /api/v1/attendance-sessions/{id}/recognition-check`)

1. JWT validated → `AuthUser` (id, role) from token claims, never from the request body.
2. Authorize: student must be active and actively enrolled; faculty must be assigned; admin is refused.
3. Session must be `OPEN` and `startsAt <= now < endsAt` → else **409 SESSION_NOT_ACCEPTING** (Python never called).
4. Student already recorded → `ALREADY_RECORDED` (no face processing).
5. Java checks type (JPEG/PNG) and size (≤ 2 MB); Python checks again, including magic bytes and decodability.
6. Python: Haar detect → 0 faces `NO_FACE`, >1 `MULTIPLE_FACES` → quality (face ≥ 80 px, brightness, Laplacian
   blur) → LBPH predict → label → student code via `label_codes.json`.
7. Java `RecognitionClient` validates contract version and required fields. Any failure → `RecognitionUnavailableException`.
8. `AttendancePolicyService`: capture problems → `RETRY_CAPTURE`; no active model, model version mismatch, distance
   above threshold, unknown/inactive/not-enrolled candidate, no consent, identity mismatch → `MANUAL_REVIEW_REQUIRED`; else `MARKED`.
9. `AttendanceRecorder` (one transaction): insert `recognition_results` row, then
   `INSERT … ON CONFLICT DO NOTHING RETURNING id` into `attendance_records`, plus an audit event.

The image is held in memory only for the request; it is never stored or logged by either service.

## Face enrollment and retraining

1. Admin records consent (`face_enrollments`, audit `FACE_CONSENT_RECORDED`).
2. Each captured frame: backend checks consent, type and size → `POST /internal/v1/enrollments/{code}/samples` →
   Python requires exactly one good-quality face and stores a 200x200 grey crop in `dataset/<code>_<name>/`.
3. *Retrain*: `POST /internal/v1/model/training` trains LBPH from every active student with consent and ≥ 5 samples, writes the model
   files atomically, hot-swaps the in-memory model and returns `lbph-<timestamp>`. The backend registers that
   version (threshold copied from the active model) and activates it, so recognitions from the new model pass the
   model-version check immediately. If the backend stopped waiting before Python finished, the versions differ and check-ins go
   to review; the models page shows that and one click makes the running model the active one.
4. *Delete face data* removes the samples, marks consent withdrawn and retrains without the student. If nobody is left to train on,
   the model is removed. Consent is also checked on every match, so a failed retrain cannot let the face through.

## Manual fallback

Assigned faculty `POST …/manual-attendance {studentId, status, reason, recognitionResultId?}`. New row → `MARKED`;
same status → `ALREADY_RECORDED`; different status → row locked (`SELECT … FOR UPDATE`), updated, a row in
`attendance_corrections` and an `ATTENDANCE_CORRECTED` audit event → `CORRECTED`.

## Data model (Flyway `V1__core_schema.sql`; `V2` adds `face_enrollments`, `V4` adds indexes)

`users`, `students`, `faculty`, `courses`, `class_sections`, `enrollments`, `faculty_assignments`,
`recognition_models`, `attendance_sessions`, `recognition_results`, `attendance_records`,
`attendance_corrections`, `audit_events`.

Key constraints: `attendance_records UNIQUE(session_id, student_id)`; one active model (partial unique index);
`attendance_sessions CHECK (ends_at > starts_at)`; enum-like CHECKs on status columns; unique student code and email.

## Reporting rules

A session counts toward totals once it is no longer accepting attendance (closed, or past `endsAt`). An enrolled
student without a record in a counted session is ABSENT. Date filters are whole UTC days, max 366 days.
