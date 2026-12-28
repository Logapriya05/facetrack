# Deployment

FaceTrack is built and tested for a single machine (a laptop or one small server) with Docker Compose. It has not
been deployed to a cloud environment. For a demo without real data on a free host, see [public-demo.md](public-demo.md).

## Requirements
- Docker Engine / Docker Desktop with Compose v2, about 2 GB free RAM for the four containers.
- A trained model in `./trainer` (from the dashboard *Retrain model* or `trainer.py`). Without it the stack starts,
  recognitions fall back to manual review, and the admin can enroll faces and train from the dashboard.

## Steps
```bash
cp .env.example .env        # set every value: DB_PASSWORD, JWT_SECRET (32+), RECOGNITION_SERVICE_TOKEN, ADMIN_*
mkdir -p trainer dataset    # Linux hosts: make them writable by the container user (e.g. chmod 777 or chown)
docker compose up -d --build
docker compose ps           # db, recognition, backend, frontend should be running
```
- UI: `http://<host>:${FRONTEND_PORT:-3000}`, API and database: on this computer only
  (`localhost:${BACKEND_PORT:-8080}`, `localhost:${DB_PORT:-5432}`); other computers use the UI address. The recognition service has no host port.
- Stop: `docker compose down`. Delete all data: `docker compose down -v` (database) plus `trainer/` and `dataset/`.

## Production checklist (not done by this project)
- Serve the frontend over **HTTPS** (browsers only allow camera access on HTTPS or localhost). Put a TLS reverse
  proxy in front of the `frontend` container. The backend and database ports are open to this computer only.
- Long random secrets in `.env`; rotate `RECOGNITION_SERVICE_TOKEN` and `JWT_SECRET` if leaked (rotating the JWT
  secret signs everyone out).
- Back up the PostgreSQL volume. Treat `dataset/` and `trainer/` as biometric data: encrypted disk, restricted
  access, and follow [privacy.md](privacy.md).
- Set `CORS_ALLOWED_ORIGINS` to the real UI origin.

## CI
`.github/workflows/ci.yml` runs on every pull request: recognition-service tests (Python 3.10), backend tests
against PostgreSQL 16, frontend type check and build, then a clean online `docker compose build`, starts the stack
with demo data and a synthetic (no-face) model, runs `scripts/smoke_test.py`, and checks the nginx proxy, SPA deep
links and that the recognition service is not reachable from the host.
