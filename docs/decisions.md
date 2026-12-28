# Architecture decisions

## D1 — Python proposes, Java decides (2026-12-21)
**Context:** Spec requires recognition to be evidence, not identity proof. **Decision:** The Python service returns
only status, candidate student code, LBPH distance, model version, quality and reason. It applies no threshold.
Spring Boot applies the threshold, session window, enrollment, identity and duplicate rules
(`AttendancePolicyService`, pure and unit tested). **Alternatives:** threshold in Python (rejected: business rule
outside the system of record). **Consequences:** threshold changes are data (a `recognition_models` row), audited.

## D2 — Threshold stored per model version (2026-12-21)
Each `recognition_models` row has `distance_threshold` and `threshold_version`; exactly one is active (partial unique
index). If Python reports a different `modelVersion`, the result goes to manual review (`MODEL_VERSION_MISMATCH`).
The seeded value 60 is the cut-off already in `recognizer.py`, marked as uncalibrated.

## D3 — Duplicate prevention by constraint + `ON CONFLICT DO NOTHING` (2026-12-21)
`UNIQUE(session_id, student_id)` is the guard. Inserts use `INSERT … ON CONFLICT DO NOTHING RETURNING id`: zero rows
returned means "already recorded". **Alternative:** catch `DataIntegrityViolationException` (rejected: it marks the
JPA transaction rollback-only and loses the recognition-result row). Verified by an 8-thread concurrency test.

## D4 — No DB transaction around the Python call (2026-12-21)
`AttendanceService` calls Python first, then `AttendanceRecorder` (separate bean, `@Transactional`) persists.
Holding a pooled connection during a 5 s network call would exhaust the pool under load; a separate bean avoids
Spring's self-invocation proxy pitfall.

## D5 — Outcomes are 200 + decision; failures fall back safely (2026-12-21)
Recognition outcomes (`MARKED`, `ALREADY_RECORDED`, `RETRY_CAPTURE`, `MANUAL_REVIEW_REQUIRED`) return HTTP 200 so
the UI can always show next steps. Python down/timeout/invalid → `MANUAL_REVIEW_REQUIRED` with
`RECOGNITION_<KIND>`, logged as a recognition result. Request errors (closed session 409, bad image 400, 403) use
Problem Details with a `code`.

## D6 — Two capture modes (2026-12-21)
Enrolled **student self check-in** (candidate must equal the logged-in student, else `IDENTITY_MISMATCH`) and
**faculty kiosk** (candidate must be enrolled). A student is never told which other student the model saw.

## D7 — Stateless JWT (HS256) via Spring OAuth2 resource server (2026-12-21)
No extra JWT library. 1 h tokens; inactive users cannot log in. Since D22 a deactivated account loses access at once. Token stored in `sessionStorage` (cleared when the tab closes).

## D8 — FastAPI for the recognition wrapper (2026-12-21)
Pydantic models make the versioned contract explicit and testable; the CV code reuses the same cascade and
parameters as `recognizer.py`. Service-to-service auth: shared `X-Internal-Token` compared in constant time; the
container is not published to the host in Compose.

## D9 — Manual fallback allowed after close (2026-12-21)
Recognition is rejected for closed sessions; assigned faculty can still mark/correct with a mandatory reason
(audited, `attendance_corrections`). Needed to resolve the review queue after class.

## D11 — Face enrollment through the dashboard (2026-12-21)
**Context:** the owner wants face data captured and stored in the app, not only by `dataset.py`.
**Decision:** admin-only flow. Consent is recorded first (`face_enrollments`, audited); frames go browser → backend →
recognition service, which checks for exactly one good-quality face and stores only a 200x200 grey crop in the
dataset folder (same layout as `dataset.py`). "Retrain" trains LBPH from all students with ≥ 5 samples, writes files
atomically, hot-swaps the model and returns a new `lbph-<timestamp>` version; Java registers and activates it,
copying the previous threshold. **Alternatives:** images in PostgreSQL (rejected: biometric data would sit next to
ordinary records and in backups); student self-enrollment (rejected for now: registration is admin-controlled).
**Consequences:** deleting samples needed a retrain to take effect (changed by D29); the threshold still needs calibration.

## D12 — Interim limit 45 shipped as a migration (2026-12-22)
The owner's held-out test (docs/evaluation.md) showed 60 accepted 63% of unknown people. `V3__interim_threshold_45.sql`
changes only the untouched seed row, so new installs start at 45 and any limit an admin set by hand is kept. Retraining
copies the active limit; the fallback when no model is active is also 45.

## D13 — Face-data retention: flag, don't auto-delete (2026-12-22)
Samples are kept only while a student is active and consent stands. Deactivation does **not** delete samples
automatically (an accidental deactivation would destroy enrollment work, and auto-deletion is a retention-behaviour
change the owner has not approved). Instead the student list flags inactive students who still have samples and the
deactivate dialog reminds the admin. Policy in docs/privacy.md.

## D14 — CI with a PostgreSQL service container (2026-12-22)
GitHub Actions runs the same commands as local development; the backend tests get PostgreSQL from a service
container rather than Testcontainers, which keeps the test code unchanged. The Compose job builds all images online
and runs the smoke test with a model trained on random noise, so no real face ever enters CI.

## D10 — Tests use a real local PostgreSQL, not H2 (2026-12-21)
`ON CONFLICT`, partial indexes and row locks are Postgres features. Testcontainers is deferred to Phase 2 (no
Docker daemon in the build environment).

## D15 — No retry and no circuit breaker on the recognition call (2026-12-22)
A retry repeats an expensive image upload while the student waits, and can double the load on a service that is already slow.
The 2 s / 5 s timeouts bound the wait, and the safe answer (manual review) is immediate, so the person can simply try again.
A circuit breaker protects a caller with many threads waiting on a dead service; one classroom does not reach that load.
Revisit if `facetrack.recognition.latency` shows frequent `TIMEOUT` outcomes.

## D16 — Request ids and metrics without identities (2026-12-22)
Each request gets an `X-Request-Id`, which is logged by both services and returned to the caller. Logs use route patterns, not
URLs, because URLs contain student codes. Metrics are totals tagged only by outcome, readable by admins at `/actuator/metrics`.

## D17 — Model files are checksummed together (2026-12-22)
A label mapping from another training run would silently mark the wrong student. `model_meta.json` therefore holds checksums of
the model and the mapping, and the service will not load a mismatched pair ([docs/python-pipeline.md](python-pipeline.md)).

## D18 — The session window is checked when the photo arrives (2026-12-22)
A check-in received before the session closes counts even if the session closes during the few seconds of recognition.
Manual marks and corrections by assigned faculty always decide the final status, whichever write lands first (tested).

## D19 — Face-data encryption is opt-in, with the key in the environment (2026-12-22)
`FACE_DATA_KEY` encrypts samples and model files. It is off by default because the original scripts cannot read encrypted files
and a lost key destroys the enrollment. Plain and encrypted samples can be mixed, so turning it on breaks nothing.

## D20 — Stay on Spring Boot 3.5 with patched libraries (2026-12-22)
Patch versions of Tomcat, Netty, Jackson, the PostgreSQL driver, Log4j and Commons Lang are
pinned above Boot 3.5.16. The Spring advisories that remain concern features FaceTrack does not use (docs/known-limitations.md).

## D21 — Attendance records are kept for one year after the term (2026-12-22)
Chosen by the owner. Nothing is purged automatically: the owner chose the period, not automatic deletion, and terms have no
stored end date. A purge, if built, should be started by an admin.

## D22 — Tokens are checked against the account on every request (2026-12-23)
One primary-key lookup per request refuses tokens of deactivated accounts and tokens issued before the last password change.
**Trade-off:** no longer purely stateless, but no refresh tokens or token list are needed.

## D23 — A review entry is about the signed-in student (2026-12-23)
For a self check-in, the student who was signed in is the one to mark; the model's suggestion is shown only as information. The
entry closes when that student is marked, or when faculty dismiss it. Dismissing keeps the attempt as evidence and is audited.

## D24 — Absences start when a student joins the class (2026-12-23)
A session that ended before the first enrollment does not count for that student, unless they have a record in it.
Extended by D26.

## D25 — Students use the camera; saved photos only in the demo profile (2026-12-23)
A saved photo of a friend is the easiest way to cheat. The website says whether the image came from the camera, and the server
refuses the rest. That raises the effort but proves nothing: a forged request can claim to be a camera. Faculty keep the upload
option, because they can mark anyone by hand anyway.

## D26 — Each stay in a class is stored (2026-12-23)
`enrollment_periods` holds a join and a leave date per stay. A session counts for a student if they were in the class when it ended, so
history survives leaving and time away is not absence. Someone who left stays in the class report, marked as dropped, while it covers
sessions they were there for. Migration V8 takes the last leaving date from the audit trail.

## D27 — Repair instead of a two-step retrain (2026-12-23)
Java may give up waiting while Python finishes training. The check-ins then go to review, which is safe, so the models page compares
both versions and offers one click to agree. A separate "activate" step in Python would add a second state that can also fail.

## D28 — Several photos at a time, no queue service (2026-12-23)
The load test showed check-ins failing from about 50 at once, because Python used one core. It now checks one photo per core (at most 4)
in threads that share one model, and drops photos nobody waits for any more. More processes would each need their own copy of the model
and would not all learn about a retrain. A message queue is not needed at classroom size.

## D29 — Consent is checked on every match, and by the side that knows it (2026-12-28)
Deleting face data used to leave the person in the model until the next retrain, and they could still be marked present. Now the policy
refuses a match without active consent, the backend sends the list of consented students with every training request, and a deletion
rebuilds the model or removes it. The check in Java is the guarantee; the rebuild removes the biometric data. **Alternative:** give
Python its own consent list (rejected: two copies of a legal fact can disagree).

## D30 — Refuse face-store changes during training instead of queueing them (2026-12-28)
Saving a sample waited for the training lock on the event loop, which froze every check-in. It now runs in a worker thread, waits at
most 2 seconds and then answers `TRAINING_IN_PROGRESS`, so the admin gets a clear message and check-ins continue.
