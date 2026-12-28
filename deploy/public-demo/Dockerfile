# The whole app in one container, for a public demo on a free host (512 MB of memory, no disk that lasts).
# Not for real use: the database lives inside the container and starts empty of real data every time. See docs/public-demo.md.
# Build from the repository root:  docker build -f deploy/public-demo/Dockerfile -t facetrack-demo .

FROM node:22-alpine AS website
WORKDIR /src
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
ENV VITE_PUBLIC_DEMO=true
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS backend
WORKDIR /src
COPY backend/pom.xml .
RUN mvn -q dependency:go-offline
COPY backend/src ./src
RUN mvn -q -DskipTests package \
    && java -Djarmode=tools -jar target/facetrack-backend-*.jar extract --destination /out --application-filename app.jar

FROM eclipse-temurin:21-jre-noble
RUN apt-get update && apt-get install -y --no-install-recommends nginx-light postgresql-16 python3-venv \
    && rm -rf /var/lib/apt/lists/* /var/lib/postgresql/16
WORKDIR /srv/recognition
COPY recognition-service/requirements.txt .
RUN python3 -m venv /opt/python && /opt/python/bin/pip install --no-cache-dir -r requirements.txt
ENV PATH=/opt/python/bin:/usr/lib/postgresql/16/bin:$PATH
COPY recognition-service/app ./app
COPY recognition-service/build_public_demo.py .
RUN python build_public_demo.py --models /srv/models --photos /srv/website/sample-photos && rm build_public_demo.py
COPY --from=website /src/dist /srv/website
COPY --from=backend /out /srv/backend
COPY deploy/public-demo/nginx.conf deploy/public-demo/start.sh /srv/
RUN useradd --system --create-home --home-dir /home/demo demo && install -d -o demo /srv/data && chown demo /srv/backend

ENV PORT=10000 \
    PUBLIC_DEMO=true PUBLIC_DEMO_PHOTOS=/srv/website/sample-photos SPRING_PROFILES_ACTIVE=demo \
    MODEL_DIR=/srv/models DATASET_DIR=/tmp/no-samples RECOGNITION_WORKERS=1 \
    OMP_NUM_THREADS=1 MALLOC_ARENA_MAX=2
USER demo
# Creates the database, applies the migrations and records which classes Java loads (a CDS archive). All three would cost
# minutes on the free host's slow processor at every start.
RUN bash /srv/start.sh prepare
EXPOSE 10000
CMD ["bash", "/srv/start.sh"]
