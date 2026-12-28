"""Load test: many check-ins at the same moment, through the website's backend. Demo or throwaway stack only.

Sends N photos at once as the class kiosk and reports how long they took and how many ended without an answer from the
recognition service. Each round uses its own session, closed at the end; the attempts stay in the database.

    python scripts/load_test.py --image /tmp/faces/stranger.png --clients 10 25 50
"""
import argparse
import collections
import datetime as dt
import threading
import time

from smoke_test import DEMO_PASSWORD, Api


def one_round(api, token, section, image, clients):
    now = dt.datetime.now(dt.timezone.utc)
    _, session = api.call("POST", "/api/v1/attendance-sessions", token, {
        "classSectionId": section, "title": "Load test",
        "startsAt": (now - dt.timedelta(minutes=1)).isoformat(), "endsAt": (now + dt.timedelta(minutes=30)).isoformat()})
    base = f"/api/v1/attendance-sessions/{session['id']}"
    outcomes, times = collections.Counter(), []
    start = threading.Barrier(clients)

    def check_in():
        start.wait()
        began = time.perf_counter()
        status, body = api.call("POST", base + "/recognition-check", token, files=image, timeout=60)
        times.append(time.perf_counter() - began)
        outcomes[body.get("reasonCode") or body["decision"] if status == 200 else f"HTTP {status}"] += 1

    threads = [threading.Thread(target=check_in) for _ in range(clients)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    api.call("POST", base + "/close", token, {})
    times.sort()
    unanswered = sum(n for reason, n in outcomes.items() if reason.startswith(("RECOGNITION_", "HTTP")))
    print(f"{clients:4d} at once: median {times[len(times) // 2]:.2f} s, slowest {times[-1]:.2f} s, "
          f"no answer {unanswered}, outcomes {dict(outcomes)}")


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--base", default="http://localhost:8080")
    p.add_argument("--email", default="faculty@facetrack.local", help="a faculty account of the demo stack")
    p.add_argument("--image", required=True, help="PNG with one face; use a drawn or generated face, not a real person")
    p.add_argument("--clients", type=int, nargs="+", default=[10, 25, 50, 100])
    a = p.parse_args()
    api = Api(a.base)
    token, _ = api.login(a.email, DEMO_PASSWORD)
    _, classes = api.call("GET", "/api/v1/faculty/me/classes", token)
    with open(a.image, "rb") as f:
        image = {"image": ("photo.png", f.read(), "image/png")}
    for clients in a.clients:
        one_round(api, token, classes[0]["classSectionId"], image, clients)


if __name__ == "__main__":
    main()
