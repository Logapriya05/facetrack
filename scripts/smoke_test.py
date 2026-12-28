"""End-to-end smoke test against a running stack (backend + recognition service + Postgres).

Uses only the Python standard library. Expects the backend started with SPRING_PROFILES_ACTIVE=demo
(demo faculty/students) and ADMIN_EMAIL/ADMIN_PASSWORD set. It needs no real face: it checks the
no-face path with a blank image, plus every rule that does not depend on a face being recognised.

--face-images <folder> adds the known-face and unknown-face path with drawn faces (recognition-service/tests/synthetic_face.py).
It stores samples and RETRAINS THE ACTIVE MODEL, so use it only on a throwaway stack such as CI, never on real data.

    python scripts/smoke_test.py --base http://localhost:8080 --admin-email admin@facetrack.local --admin-password ...

Known/unknown-face outcomes need real enrolled faces: see docs/api-examples.md for the manual steps.
"""
import argparse
import datetime as dt
import json
import os
import sys
import urllib.error
import urllib.request
import uuid
import zlib
import struct

DEMO_PASSWORD = "demo-password-123"
results = []


def blank_png(w=300, h=300):
    raw = b"".join(b"\x00" + b"\x80" * w for _ in range(h))
    def chunk(t, d):
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xFFFFFFFF)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 0, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b"")


class Api:
    def __init__(self, base):
        self.base = base.rstrip("/")

    def call(self, method, path, token=None, body=None, files=None, timeout=15):
        headers = {}
        data = None
        if token:
            headers["Authorization"] = "Bearer " + token
        if files:
            boundary = uuid.uuid4().hex
            name, (fname, content, ctype) = next(iter(files.items()))
            data = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"{name}\"; filename=\"{fname}\"\r\n"
                    f"Content-Type: {ctype}\r\n\r\n").encode() + content + f"\r\n--{boundary}--\r\n".encode()
            headers["Content-Type"] = "multipart/form-data; boundary=" + boundary
        elif body is not None:
            data = json.dumps(body).encode()
            headers["Content-Type"] = "application/json"
        req = urllib.request.Request(self.base + path, data=data, method=method, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                raw = r.read()
                return r.status, json.loads(raw) if raw and r.headers.get_content_type().endswith("json") else raw
        except urllib.error.HTTPError as e:
            raw = e.read()
            try:
                return e.code, json.loads(raw)
            except ValueError:
                return e.code, raw

    def login(self, email, password):
        status, body = self.call("POST", "/api/v1/auth/login", body={"email": email, "password": password})
        assert status == 200, f"login failed for {email}: {status} {body}"
        return body["accessToken"], body["user"]


def check(name, condition, detail=""):
    results.append((name, bool(condition)))
    print(("PASS " if condition else "FAIL ") + name + ("" if condition else f"  -> {detail}"))


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--base", default="http://localhost:8080")
    p.add_argument("--admin-email", required=True)
    p.add_argument("--admin-password", required=True)
    p.add_argument("--expect-recognition-down", action="store_true",
                   help="run only the 'Python unavailable' check (stop the recognition service first)")
    p.add_argument("--face-images", help="folder with known_1.png .. known_6.png and stranger.png; throwaway stacks only")
    a = p.parse_args()
    api = Api(a.base)

    admin, _ = api.login(a.admin_email, a.admin_password)
    faculty, _ = api.login("faculty@facetrack.local", DEMO_PASSWORD)
    student, me = api.login("student1001@facetrack.local", DEMO_PASSWORD)
    _, classes = api.call("GET", "/api/v1/faculty/me/classes", faculty)
    section = classes[0]["classSectionId"]
    now = dt.datetime.now(dt.timezone.utc)
    _, session = api.call("POST", "/api/v1/attendance-sessions", faculty, {
        "classSectionId": section, "title": "Smoke test",
        "startsAt": (now - dt.timedelta(minutes=1)).isoformat(), "endsAt": (now + dt.timedelta(minutes=30)).isoformat()})
    sid = session["id"]
    png = {"image": ("blank.png", blank_png(), "image/png")}

    if a.expect_recognition_down:
        s, b = api.call("POST", f"/api/v1/attendance-sessions/{sid}/recognition-check", student, files=png)
        check("Python unavailable -> safe manual fallback, nothing marked",
              s == 200 and b["decision"] == "MANUAL_REVIEW_REQUIRED" and b["reasonCode"].startswith("RECOGNITION_"), b)
        return finish()

    s, b = api.call("POST", f"/api/v1/attendance-sessions/{sid}/recognition-check", student, files=png)
    check("No-face image -> RETRY_CAPTURE / NO_FACE (real Python + Haar)", s == 200 and b.get("reasonCode") == "NO_FACE", b)

    s, b = api.call("POST", f"/api/v1/attendance-sessions/{sid}/recognition-check", student,
                    files={"image": ("x.gif", b"GIF89a....", "image/gif")})
    check("Unsupported file type rejected (400 INVALID_IMAGE)", s == 400 and b.get("code") == "INVALID_IMAGE", b)

    s, _ = api.call("GET", f"/api/v1/attendance-sessions/{sid}/records", student)
    check("Student cannot read session roster (403)", s == 403)
    s, _ = api.call("GET", "/api/v1/admin/students", faculty)
    check("Faculty cannot call admin API (403)", s == 403)
    s, _ = api.call("GET", "/api/v1/attendance-sessions")
    check("No token -> 401", s == 401)

    url = f"/api/v1/attendance-sessions/{sid}/manual-attendance"
    s, b = api.call("POST", url, faculty, {"studentId": me["studentId"], "status": "PRESENT", "reason": "Smoke test manual mark"})
    check("Manual fallback marks attendance", s == 200 and b["decision"] == "MARKED", b)
    s, b = api.call("POST", url, faculty, {"studentId": me["studentId"], "status": "PRESENT", "reason": "again"})
    check("Duplicate submission is idempotent (ALREADY_RECORDED)", s == 200 and b["decision"] == "ALREADY_RECORDED", b)
    s, b = api.call("POST", f"/api/v1/attendance-sessions/{sid}/recognition-check", student, files=png)
    check("Already-recorded student check-in -> ALREADY_RECORDED", s == 200 and b["decision"] == "ALREADY_RECORDED", b)

    s, _ = api.call("POST", f"/api/v1/attendance-sessions/{sid}/close", faculty, {})
    check("Faculty closes session", s == 200)
    s, b = api.call("POST", f"/api/v1/attendance-sessions/{sid}/recognition-check", student, files=png)
    check("Closed session rejects recognition (409)", s == 409 and b.get("code") == "SESSION_NOT_ACCEPTING", b)

    s, b = api.call("GET", "/api/v1/students/me/attendance", student)
    check("Student sees own attendance", s == 200 and any(r["sessionId"] == sid and r["status"] == "PRESENT" for r in b["sessions"]), b)
    s, b = api.call("GET", "/api/v1/admin/audit-events?size=50", admin)
    check("Manual mark is in the audit trail", s == 200 and any(e["action"] == "MANUAL_ATTENDANCE" for e in b), b)
    if a.face_images:
        face_checks(api, a.face_images, admin, faculty, section, now)
    return finish()


def face_checks(api, folder, admin, faculty, section, now):
    """Consent, capture, retrain, then check in with the enrolled face and with a stranger's face."""
    def image(name):
        with open(os.path.join(folder, name), "rb") as f:
            return {"image": (name, f.read(), "image/png")}

    student, me = api.login("student1002@facetrack.local", DEMO_PASSWORD)
    base = f"/api/v1/admin/students/{me['studentId']}/face-enrollment"
    s, b = api.call("POST", base + "/samples", admin, files=image("known_1.png"))
    check("Face capture without consent is refused (409)", s == 409 and b.get("code") == "CONSENT_REQUIRED", b)
    api.call("POST", base + "/consent", admin, {"consentConfirmed": True})
    saved = [api.call("POST", base + "/samples", admin, files=image(f"known_{i}.png"))[1] for i in range(1, 6)]
    check("5 drawn-face samples stored", all(r.get("accepted") for r in saved), saved)
    s, b = api.call("POST", "/api/v1/admin/recognition-models/train", admin, {}, timeout=130)
    check("Retrain registers and activates a new model", s == 200 and b.get("activated"), b)

    _, session = api.call("POST", "/api/v1/attendance-sessions", faculty, {
        "classSectionId": section, "title": "Face smoke test",
        "startsAt": (now - dt.timedelta(minutes=1)).isoformat(), "endsAt": (now + dt.timedelta(minutes=30)).isoformat()})
    url = f"/api/v1/attendance-sessions/{session['id']}/recognition-check"
    s, b = api.call("POST", url, student, files=image("stranger.png"))
    check("Unknown face -> manual review, not marked", s == 200 and b.get("reasonCode") == "LOW_CONFIDENCE", b)
    other, _ = api.login("student1003@facetrack.local", DEMO_PASSWORD)
    s, b = api.call("POST", url, other, files=image("known_6.png"))
    check("Another student using this face -> IDENTITY_MISMATCH", s == 200 and b.get("reasonCode") == "IDENTITY_MISMATCH", b)
    s, b = api.call("POST", url, student, files=image("known_6.png"))  # a shot that was not used for training
    check("Enrolled face -> MARKED (Java -> Python -> LBPH -> Java)", s == 200 and b.get("decision") == "MARKED", b)


def finish():
    failed = [n for n, ok in results if not ok]
    print(f"\n{len(results) - len(failed)}/{len(results)} checks passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
