# Internal recognition contract, version 1

Between the backend and `recognition-service`. Browsers never call it, and Docker Compose does not publish its port.
Source of truth: `recognition-service/app/contract.py`; the Java mirror is `RecognitionResponse.java`.

**Headers:** `X-Internal-Token` (required, compared in constant time; `401 UNAUTHORIZED` otherwise) and `X-Request-Id`
(optional, `[A-Za-z0-9._-]{1,64}`, logged and returned as `requestId`).

## POST /internal/v1/recognitions
Multipart part `image`: JPEG or PNG, at most 2 MB (`MAX_IMAGE_BYTES`) and 20 megapixels (`MAX_IMAGE_PIXELS`, read from the
file header before decoding). The session is deliberately not sent: Python does not need it, and Java applies every session rule.

| Field | Type | Meaning |
|---|---|---|
| `contractVersion` | string | always `"1"`; Java rejects anything else |
| `requestId` | string or null | copy of `X-Request-Id` |
| `status` | enum | see below |
| `candidateStudentId` | string or null | student code, only with `MATCH_CANDIDATE` |
| `distance` | number or null | LBPH distance, lower is closer; no limit is applied here |
| `modelVersion` | string | the model that answered |
| `quality` | `ACCEPTABLE`, `POOR`, `UNKNOWN` | |
| `reasonCode` | enum or null | see below |
| `faceCount`, `processingMs` | integer | |

| `status` | `reasonCode` | Java does |
|---|---|---|
| `MATCH_CANDIDATE` | – | applies the limit, session, enrollment, identity and duplicate rules |
| `NO_CANDIDATE` | `LABEL_NOT_MAPPED` | manual review |
| `NO_FACE`, `MULTIPLE_FACES` | – | asks for another photo |
| `POOR_QUALITY` | `FACE_TOO_SMALL`, `TOO_BLURRY`, `TOO_DARK`, `TOO_BRIGHT` | asks for another photo |
| `INVALID_IMAGE` | `UNSUPPORTED_TYPE`, `TOO_LARGE`, `EMPTY_FILE`, `UNDECODABLE`, `BAD_DIMENSIONS` | asks for another photo |

Errors: `{"contractVersion":"1","error":"…","detail":"…"}` with `401 UNAUTHORIZED` `503 MODEL_UNAVAILABLE` or `504 OVERLOADED` (the photo waited
more than 4 seconds, so it was not checked).

**Timeouts:** 2 s to connect, 5 s for the answer, no retry. Every failure or malformed answer becomes manual review.

## Other endpoints
| Endpoint | Purpose |
|---|---|
| `GET /internal/v1/health` | `modelLoaded`, `modelVersion` |
| `POST /internal/v1/enrollments/{studentCode}/samples` | store one face crop (multipart `image`, `display_name`) |
| `GET`, `DELETE /internal/v1/enrollments/{studentCode}` | count or delete a student's samples; `DELETE` also returns `stillInModel` |
| `POST /internal/v1/model/training` | JSON `studentCodes` (required: active students with consent; other folders are ignored) and `unloadIfEmpty`; retrain and swap the model; `409 NOT_ENOUGH_DATA`; Java waits up to 2 minutes |

While a training run holds the face store, saving, deleting or training again answers `409 TRAINING_IN_PROGRESS`. Check-ins continue.

**Changing it:** adding an optional field keeps version 1. Removing or redefining one needs a new version on both sides.
