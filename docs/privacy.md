# Biometric privacy, retention and deletion policy

FaceTrack processes face images, which are biometric data. This policy describes what the software does today.
An institution that deploys it must still adopt its own formal policy and legal basis.

## Consent and the non-biometric alternative
- Face samples can only be captured after an admin records the student's informed consent
  (`POST /api/v1/admin/students/{id}/face-enrollment/consent`). The time and the admin are stored in
  `face_enrollments` and in the audit log (`FACE_CONSENT_RECORDED`).
- Face recognition is optional. A student without face data, or who withdraws consent, is marked by faculty with
  **manual attendance** (reason required, audited). The check-in screen says so.
- Never enroll, test with, or demo a person's face without their confirmed consent. CI and automated tests use
  synthetic noise images only. The demo copy uses computer-generated faces (docs/demo.md).

## What is stored, where
| Data | Where | Kept |
|---|---|---|
| Enrollment samples: 200x200 grey **face crops** (not the full camera frame) | recognition service `dataset/<code>_<name>/` volume | while the student is active and consent stands |
| LBPH model (`trainer.yml`, label files) | recognition service `trainer/` volume | until replaced by retraining, or removed with the last person in it |
| Check-in frames | memory only, for the duration of one request | **never stored** |
| Recognition results (status, distance, model version, decision) | PostgreSQL `recognition_results` | with attendance records (no image data) |
| Consent and sample count | PostgreSQL `face_enrollments` | with the student record |

- No API returns images, crops, file paths or model internals. Neither service logs image bytes, and request logs use route patterns so they hold no student code.
- The recognition service is reachable only from the backend (shared token, not published by Docker Compose).
- `dataset/`, `trainer/` and `eval/` are ignored by git.

## Retention and deletion
1. **On request or consent withdrawal:** an admin opens *Students → Face enrollment → Delete face data*. The
   samples are deleted from disk immediately, consent is marked withdrawn (`DELETED`) and the action is audited
   (`FACE_SAMPLES_DELETED`). Further capture is refused until consent is recorded again.
   From that moment check-ins refuse the face (`NO_CONSENT`), even if the model still knows it.
2. **When a student leaves (deactivated):** face data is no longer needed. The admin student list flags every
   inactive student who still has samples ("delete face data") and asks for confirmation on deactivation. Deletion
   stays a deliberate admin action; nothing is deleted automatically.
3. **The model is rebuilt right after a deletion**, without that student. If nobody else has enough samples, the model files are
   removed. If the rebuild fails, the page says so and asks for a retrain; the face is refused in the meantime. Only active
   students with consent are ever trained on.
4. Evaluation photos (`eval/`) are kept only for the duration of an evaluation and deleted afterwards.

5. **Model files** hold face patterns of everyone in the training set. Retraining overwrites them; no old copies are kept.
6. **Attendance records, recognition results, corrections and their audit entries** (no images) are kept for **one year after
   the term ends** (decided by the owner on 2026-12-22), which leaves time for disputes. After that they should be deleted.
   FaceTrack does not do this by itself: terms have no stored end date, and there is no delete button yet.

FaceTrack data is for class attendance only. Do not use it to monitor people or for any other purpose.

## Encryption at rest (optional, off by default)
Set `FACE_DATA_KEY` and the recognition service encrypts new face samples and the model files (AES, `cryptography`'s Fernet).
```bash
cd recognition-service
python -m app.face_crypto new-key              # put the result in .env as FACE_DATA_KEY, and keep a second copy safe
python -m app.face_crypto encrypt ../dataset   # existing samples (FACE_DATA_KEY must be set); each is verified before the original goes
```
Restart the service, then retrain once so the model is stored encrypted too.
- **It protects** copies of the folders: backups, synced or lost disks. **It does not protect** against someone who can also read
  `.env`, so turn on disk encryption (BitLocker on Windows) as well.
- **If the key is lost**, the samples cannot be recovered and everyone must be enrolled again.
- `trainer.py` and `recognizer.py` cannot read encrypted files. Run `python -m app.face_crypto decrypt ../dataset` first.
- Not encrypted: folder names (student code and name) and `model_meta.json` (no student data). OpenCV only reads models from a
  file, so a decrypted copy exists in a private temporary folder for a moment while the model loads or trains.
- In transit: use HTTPS in front of a real deployment ([deployment.md](deployment.md)).

## Not yet implemented
- An admin action that deletes attendance records past the one-year limit, automatic purging of face data, and a student-facing "delete my face data" request button.
