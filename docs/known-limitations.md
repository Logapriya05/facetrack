# Known limitations (honest status, 2026-12-28)

## Recognition quality
- The inherited LBPH limit of 60 accepted 63% of unknown people in a held-out test with public faces. The live limit is now
  **45** (see [evaluation.md](evaluation.md)): about 1% of unknown people still got through, and an enrolled student's photos
  from another day are usually sent to manual review. Only one real enrolled person has been tested so far.
- Haar + LBPH is sensitive to lighting, pose, camera and dataset size. No liveness/anti-spoofing: a printed photo
  may be accepted. Students must use the camera (no saved photos outside the demo), but the website reports that itself, so a
  forged request can still send any image. This is why the student self check-in also requires the logged-in account to match.
- Quality gates (face ≥ 80 px, brightness 40–220, Laplacian variance ≥ 30) are reasonable defaults, not calibrated.
  The blur measure also falls with brightness, so a sharp but dim photo is often refused as "too blurry".
- CI runs known-face, unknown-face and wrong-person check-ins through the real model with **drawn** faces. That proves the
  path works, not that it is accurate on people.

## Face enrollment
- The whole flow was tested with stub face detection, and with drawn faces in CI. With a real person it was tried
  only on the owner's laptop.
- Retraining copies the previous distance threshold; a new model may need a different one.
- A model trained by hand with `trainer.py` reports `MODEL_VERSION` (or its `--model-version`). Until that version is the
  active one in the admin screen, check-ins go to manual review.

## Not done
- Held-out evaluation report on enough people (the script exists: `recognition-service/evaluate.py`); reproducible training/model versioning beyond the manual registry.
- Encryption of `dataset/` and `trainer/` is available but off by default ([privacy.md](privacy.md)). Not done: automatic time-based purge of face data (consent capture, deletion and the retention flag exist: see [privacy.md](privacy.md)).
- Lighting, pose and camera effects were measured only with computer-generated faces and simulated changes
  ([evaluation.md](evaluation.md), part C), not with real people in a classroom.
- Attendance records are to be kept for one year after the term ends, but deleting them after that is not built yet.
- Testcontainers-based tests (CI uses a PostgreSQL service container instead), production cloud deployment (only the [public demo](public-demo.md) is online), accessibility review.
- Docker Compose was run on a Windows laptop (Docker Desktop): all four services started, the smoke test passed 12/12 against it, login and deep links worked through nginx, and enrollment, retraining and check-in worked inside the containers. The images were built offline from local pip, Maven and npm caches because downloads inside Docker stalled on that network; a clean online build and smoke test now run in CI (`.github/workflows/ci.yml`); see the PR checks for the latest result.
- Late-arrival policy (only PRESENT/ABSENT exist).

## Dependencies
- Scanned on 2026-12-22 against the OSV database: npm and Python packages have no known vulnerabilities. In Java, most findings
  were fixed by newer patch versions (pinned in `backend/pom.xml`). Four Spring Framework 6.2 advisories remain:
  CVE-2026-59281, CVE-2026-47892, CVE-2026-47890 and CVE-2026-47884. Their free fix exists only in Spring 7 (Spring Boot 4).
  They need HTML-escaped form errors, WebFlux functional endpoints, server-sent view fragments or XSLT views, none of which
  FaceTrack uses. Spring Boot 3.5 no longer gets free fixes, so moving to Boot 4 is the next maintenance step.

## Behavioural limits
- The limit on wrong passwords (10 per email in 15 minutes) is kept in memory: a restart clears it, and someone who knows an
  email can block that account for up to 15 minutes. An admin password reset lifts the block.
- A student who left and came back **before** 2026-12-23 has one continuous stay on record; the gap counts as absences.
- About 100 check-ins in the same second are answered within 5 seconds (4 cores, 900 stored samples, about 100 ms per photo). In a
  bigger rush the rest go to manual review. A computer with fewer cores handles proportionally fewer.
- Report date ranges use UTC days.
- No password reset by email: an admin sets a new password for students and faculty. The admin password can only be changed by
  someone who still knows it.
- Sessions of the same class may overlap, and then both count in reports.
- Docker Compose does not pass every optional setting on (for example `MAX_CHECK_IN_ATTEMPTS` and the image quality limits).
- The backend does not refuse the placeholder secrets from `.env.example`. Set your own before any real use.
- Consent is recorded by the admin; the student does not confirm it in their own account.
- nginx sends no security headers such as a content security policy.
