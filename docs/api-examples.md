# API examples

Interactive description: `http://localhost:8080/swagger-ui.html`. Every response carries an `X-Request-Id`.

All errors are `application/problem+json` with a stable `code`. Base URL `http://localhost:8080`.

## Login
```bash
curl -s -X POST localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"faculty@facetrack.local","password":"demo-password-123"}'
# 200 {"accessToken":"eyJ…","tokenType":"Bearer","expiresAt":"…","user":{"role":"FACULTY","facultyId":1,…}}
# 401 {"code":"INVALID_CREDENTIALS","detail":"Invalid email or password",…}
# 429 {"code":"TOO_MANY_ATTEMPTS"} after 10 wrong passwords for one email within 15 minutes
POST /api/v1/auth/password   {"currentPassword":"…","newPassword":"…"}   # 200 new token; earlier tokens stop working. 400 WRONG_PASSWORD
TOKEN=…   # use as: -H "Authorization: Bearer $TOKEN"
```

## Admin
```bash
POST /api/v1/admin/students        {"studentCode":"1001","displayName":"Asha","email":"a@x.edu","initialPassword":"…"}
PATCH /api/v1/admin/students/{id}/status   {"status":"INACTIVE"}
POST /api/v1/admin/students/{id}/password  {"newPassword":"…"}   # 204; same for /faculty/{id}/password
POST /api/v1/admin/faculty         {"displayName":"Dr. K","email":"k@x.edu","initialPassword":"…"}
POST /api/v1/admin/courses         {"code":"CS301","title":"Database Systems"}
POST /api/v1/admin/class-sections  {"courseId":1,"sectionName":"A","academicTerm":"2026-EVEN"}
POST /api/v1/admin/enrollments     {"studentId":1,"classSectionId":1}
PATCH /api/v1/admin/enrollments/{id}/status {"status":"DROPPED"}
POST /api/v1/admin/faculty-assignments {"facultyId":1,"classSectionId":1}
GET  /api/v1/admin/recognition-models
POST /api/v1/admin/recognition-models {"modelVersion":"lbph-2027-01","artifactReference":"trainer.yml 2027-01","distanceThreshold":55.0,"thresholdVersion":"eval-2027-01"}
POST /api/v1/admin/recognition-models/{id}/activate
GET  /api/v1/admin/audit-events?page=0&size=100
GET  /api/v1/admin/students?search=asha&page=0&size=50   # also faculty and attendance-sessions (without search)
# lists return one page (at most 200 entries); the X-Total-Count header holds the total
```
Conflicts: `409 STUDENT_CODE_TAKEN`, `EMAIL_TAKEN`, `ALREADY_ENROLLED`, `ALREADY_ASSIGNED`. Non-admin: `403 FORBIDDEN`.

## Face enrollment (admin)
```bash
POST   /api/v1/admin/students/{id}/face-enrollment/consent   {"consentConfirmed":true}
POST   /api/v1/admin/students/{id}/face-enrollment/samples   multipart "image" (JPEG/PNG ≤ 2 MB)
# 200 {"accepted":true,"status":"ACCEPTED","sampleCount":6,"message":"Sample saved (6 stored)"}
# 200 {"accepted":false,"status":"NO_FACE" | "MULTIPLE_FACES" | "POOR_QUALITY","reasonCode":"TOO_BLURRY",…}
# 409 {"code":"CONSENT_REQUIRED"}
GET    /api/v1/admin/students/{id}/face-enrollment            # status, sampleCount, consent time
DELETE /api/v1/admin/students/{id}/face-enrollment            # deletes stored samples; retrain afterwards
POST   /api/v1/admin/recognition-models/train
# 200 {"modelVersion":"lbph-20261221-191500","identities":3,"samples":75,"skippedStudentCodes":[],"activated":true}
# 409 {"code":"NOT_ENOUGH_DATA"}   503 {"code":"RECOGNITION_UNAVAILABLE"} (may still finish: see below)
GET    /api/v1/admin/recognition-models/in-use          # {"expectedVersion":"…","runningVersion":"…","inSync":true}
POST   /api/v1/admin/recognition-models/in-use/accept   # makes the running model the active one
```
Internal equivalents: `POST/GET/DELETE /internal/v1/enrollments/{studentCode}[/samples]`, `POST /internal/v1/model/training`.

## Sessions (faculty)
```bash
curl -s -X POST localhost:8080/api/v1/attendance-sessions -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"classSectionId":1,"title":"Lecture 5","startsAt":"2026-12-22T09:00:00Z","endsAt":"2026-12-22T10:00:00Z"}'
# 201 {"id":3,"classLabel":"CS301 A (2026-EVEN)","status":"OPEN","acceptingAttendance":false,…}
# 400 {"code":"VALIDATION_FAILED","errors":{"windowValid":"endsAt must be after startsAt"}}
# 403 {"code":"FORBIDDEN","detail":"You are not assigned to this class"}
GET  /api/v1/attendance-sessions
GET  /api/v1/attendance-sessions/{id}
POST /api/v1/attendance-sessions/{id}/close        # 409 SESSION_ALREADY_CLOSED if repeated
GET  /api/v1/attendance-sessions/{id}/records      # roster + reviewQueue (signedInStudent*, candidateStudent*) + counts
POST /api/v1/attendance-sessions/{id}/reviews/{recognitionResultId}/dismiss   # 204, marks nobody
```

## Recognition check (student self check-in or faculty kiosk)
```bash
curl -s -X POST localhost:8080/api/v1/attendance-sessions/3/recognition-check \
  -H "Authorization: Bearer $TOKEN" -F "image=@photo.jpg;type=image/jpeg" -F source=camera
```
`source` is `camera` or `upload` (the default when missing).
| Situation | Response |
|---|---|
| Known, enrolled, distance ≤ threshold | `200 {"decision":"MARKED","studentCode":"1001",…}` |
| Repeat | `200 {"decision":"ALREADY_RECORDED"}` |
| Distance above threshold | `200 {"decision":"MANUAL_REVIEW_REQUIRED","reasonCode":"LOW_CONFIDENCE"}` |
| Label not a registered student | `… "reasonCode":"UNKNOWN_CANDIDATE"` (or `NO_CANDIDATE` if the label has no mapping) |
| Student's upload matched someone else | `… "reasonCode":"IDENTITY_MISMATCH"` (other identity not revealed) |
| No face / several faces / blurry | `200 {"decision":"RETRY_CAPTURE","reasonCode":"NO_FACE"}` / `MULTIPLE_FACES` / `POOR_QUALITY:TOO_BLURRY` |
| Python down / timeout / bad response | `200 {"decision":"MANUAL_REVIEW_REQUIRED","reasonCode":"RECOGNITION_TIMEOUT"}` |
| Student sent a saved photo outside the demo profile | `403 {"code":"PHOTO_UPLOAD_DISABLED"}` |
| More than 10 attempts by one student in this session | `429 {"code":"TOO_MANY_CHECK_INS"}`; faculty can still mark them |
| Session closed or outside window | `409 {"code":"SESSION_NOT_ACCEPTING"}` |
| GIF / >2 MB / empty | `400 {"code":"INVALID_IMAGE"}` |

## Manual fallback (faculty)
```bash
POST /api/v1/attendance-sessions/3/manual-attendance
{"studentId":2,"status":"PRESENT","reason":"Camera unavailable","recognitionResultId":null}
# 200 {"decision":"MARKED"} | {"decision":"ALREADY_RECORDED"} | {"decision":"CORRECTED"}
# 400 {"code":"VALIDATION_FAILED","errors":{"reason":"must not be blank"}}
# 409 {"code":"NOT_ENROLLED"}
```

## Reports
```bash
GET /api/v1/students/me/attendance?from=2026-12-01&to=2026-12-31   # student, own records only
GET /api/v1/students/me/sessions                                    # sessions accepting attendance now
GET /api/v1/faculty/me/classes
GET /api/v1/classes/1/attendance-report?from=2026-12-01&to=2026-12-31[&format=csv]   # assigned faculty or admin
```

## Internal recognition service (not public)
Full contract: [internal-contract.md](internal-contract.md).
```bash
curl -s -X POST localhost:8000/internal/v1/recognitions -H "X-Internal-Token: $RECOGNITION_SERVICE_TOKEN" \
  -F "image=@photo.png;type=image/png"
# 200 {"contractVersion":"1","requestId":null,"status":"MATCH_CANDIDATE","candidateStudentId":"1001",
#      "distance":42.7,"modelVersion":"lbph-baseline","quality":"ACCEPTABLE","reasonCode":null,"faceCount":1,"processingMs":18}
# 401 {"error":"UNAUTHORIZED"}   503 {"error":"MODEL_UNAVAILABLE"}
```

## Manual known/unknown-face smoke test (needs your trained model)
Model trained before `label_codes.json` existed? The service answers `503 MODEL_UNAVAILABLE` until that file is next to
`trainer.yml`. Rerun `trainer.py`, or write it by hand: same numbers as `labels.json`, with student codes as values, e.g.
`{"0": "1001", "1": "1002"}`. If one person has two dataset folders under different IDs, give both labels the same registered
code; otherwise their check-in fails with `UNKNOWN_CANDIDATE` or `IDENTITY_MISMATCH`.

1. Register a student whose code equals the dataset folder ID; enroll them; create a session.
2. Log in as that student, check in with the camera → expect `MARKED` (or `LOW_CONFIDENCE` if the threshold is too strict).
3. Have a person not in the dataset check in as a student → expect `MANUAL_REVIEW_REQUIRED` (never `MARKED`).
4. Record the distances you see in `recognition_results.distance_value`; they feed the threshold evaluation.
