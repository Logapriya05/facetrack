#!/bin/bash
# Starts the public demo: database, face recognition, backend and website in one container.
# "prepare" runs once, while the image is built.
set -euo pipefail

export DB_URL=jdbc:postgresql://127.0.0.1:5432/facetrack DB_USER=demo DB_PASSWORD=
# New secrets at every start. Nothing outside this container needs them, and sign-ins end with the container.
random() { python -c 'import secrets; print(secrets.token_urlsafe(48))'; }
JWT_SECRET=$(random); RECOGNITION_SERVICE_TOKEN=$(random)
export JWT_SECRET RECOGNITION_SERVICE_TOKEN
export RECOGNITION_BASE_URL=http://127.0.0.1:8000 RECOGNITION_READ_TIMEOUT=PT15S API_DOCS_ENABLED=false
# Public on purpose: PublicDemo.java makes the admin view-only.
export ADMIN_EMAIL=admin@facetrack.local ADMIN_PASSWORD=demo-password-123
export SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=4 SERVER_TOMCAT_THREADS_MAX=16

DATA=/srv/data/postgres
postgres_up() {
    # Losing data in a crash is fine here: every start begins with the prepared, empty database.
    postgres -D "$DATA" -c listen_addresses=127.0.0.1 -c unix_socket_directories=/tmp -c shared_buffers=16MB \
        -c max_connections=12 -c fsync=off -c synchronous_commit=off -c full_page_writes=off -c jit=off \
        -c max_wal_size=64MB -c min_wal_size=32MB -c max_logical_replication_workers=0 &
    until pg_isready -q -h 127.0.0.1; do sleep 0.5; done
}

JAVA=(java -XX:SharedArchiveFile=/srv/data/app.jsa -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xss512k
      -Xmx128m -XX:MaxMetaspaceSize=144m -XX:ReservedCodeCacheSize=48m -XX:+ExitOnOutOfMemoryError)

if [ "${1:-}" = prepare ]; then
    initdb -D "$DATA" -U demo -A trust --no-sync -E UTF8 --locale=C >/dev/null
    postgres_up
    createdb -h 127.0.0.1 facetrack
    cd /srv/backend
    java -XX:ArchiveClassesAtExit=/srv/data/app.jsa -XX:+UseSerialGC -XX:TieredStopAtLevel=1 \
        -Dspring.context.exit=onRefresh -jar app.jar
    pg_ctl -D "$DATA" -m fast -w stop
    exit
fi

# The website first: it opens at once and shows that the rest is still starting.
sed "s/listen PORT;/listen $PORT;/" /srv/nginx.conf > /tmp/nginx.conf
nginx -e stderr -c /tmp/nginx.conf -g 'daemon off;' &
postgres_up
(cd /srv/backend && exec "${JAVA[@]}" -jar app.jar) &
(cd /srv/recognition && exec uvicorn app.main:app_factory --factory --host 127.0.0.1 --port 8000) &

trap 'kill $(jobs -p) 2>/dev/null; exit 0' TERM INT
wait -n || true
echo "A part of the demo stopped; stopping the container so that the host starts a new one" >&2
kill $(jobs -p) 2>/dev/null || true
exit 1
