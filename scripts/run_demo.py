"""Run a separate demo copy of FaceTrack next to the real one. Ctrl+C stops it.

    python scripts/run_demo.py            # http://localhost:5174

It uses its own database (facetrack_demo), its own face samples and model (demo/dataset, demo/trainer) and its own ports, so
the real records, faces and model are never touched. Set-up, once: docs/demo.md. Settings and passwords come from .env.
"""
import os
import shutil
import subprocess
import sys
import time
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEMO = os.path.join(ROOT, "demo")
FRONTEND, BACKEND, RECOGNITION = 5174, 8090, 8010


def load_env():
    path = os.path.join(ROOT, ".env")
    if not os.path.isfile(path):
        sys.exit("error: .env is missing. Copy .env.example to .env and set the values")
    with open(path, encoding="utf-8-sig") as f:
        lines = [line.strip() for line in f]
    return dict(line.split("=", 1) for line in lines if "=" in line and not line.startswith("#"))


def wait_for(url, processes, seconds=180):
    deadline = time.time() + seconds
    while time.time() < deadline:
        if any(p.poll() is not None for p in processes):
            sys.exit("error: a demo process stopped; see the messages above")
        try:
            urllib.request.urlopen(url, timeout=2)
            return
        except OSError:
            time.sleep(1)
    sys.exit(f"error: {url} did not start in {seconds} s")


def stop(process):
    if process.poll() is not None:
        return
    if os.name == "nt":  # npm and mvn start child processes; end the whole tree
        subprocess.run(["taskkill", "/T", "/F", "/PID", str(process.pid)], capture_output=True)
    else:
        os.killpg(process.pid, 15)
    process.wait()


def main():
    values = load_env()
    env = {**os.environ, **values}
    env.update({
        "DB_URL": f"jdbc:postgresql://localhost:{values.get('DB_PORT', '5432')}/facetrack_demo",
        "SPRING_PROFILES_ACTIVE": "demo",
        "SERVER_PORT": str(BACKEND),
        "RECOGNITION_BASE_URL": f"http://localhost:{RECOGNITION}",
        "CORS_ALLOWED_ORIGINS": f"http://localhost:{FRONTEND}",
        "VITE_BACKEND_URL": f"http://localhost:{BACKEND}",
        "DATASET_DIR": os.path.join(DEMO, "dataset"),
        "MODEL_DIR": os.path.join(DEMO, "trainer"),
    })
    for folder in ("DATASET_DIR", "MODEL_DIR"):
        os.makedirs(env[folder], exist_ok=True)

    commands = [
        ("recognition-service", [sys.executable, "-m", "uvicorn", "app.main:app_factory", "--factory", "--host", "127.0.0.1", "--port", str(RECOGNITION)]),
        ("backend", [shutil.which("mvn") or "mvn", "-q", "spring-boot:run"]),
        ("frontend", [shutil.which("npm") or "npm", "run", "dev", "--", "--port", str(FRONTEND), "--strictPort"]),
    ]
    processes = []
    try:
        for folder, command in commands:
            processes.append(subprocess.Popen(command, cwd=os.path.join(ROOT, folder), env=env, start_new_session=os.name != "nt"))
        wait_for(f"http://localhost:{BACKEND}/actuator/health/readiness", processes)
        wait_for(f"http://localhost:{FRONTEND}/", processes)
        print(f"\nFaceTrack demo is ready: http://localhost:{FRONTEND}  (Ctrl+C stops it)\n", flush=True)
        while all(p.poll() is None for p in processes):
            time.sleep(1)
        sys.exit("error: a demo process stopped; see the messages above")
    except KeyboardInterrupt:
        pass
    finally:
        for p in processes:
            stop(p)


if __name__ == "__main__":
    main()
