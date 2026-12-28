# Public demo

A copy of FaceTrack that anyone can open without an account, made for a free host. It is separate from the normal setup in
[deployment.md](deployment.md) and is **not a production deployment**.

## What a visitor can do
| Role (one click) | Can | Cannot |
|---|---|---|
| Student (one of 24, at random) | check in with a drawn sample photo, see their attendance | use a camera or send any other image |
| Teacher | open and close sessions, settle reviews, mark by hand, export reports | write free text: titles and reasons are replaced |
| Admin | see every admin page | change anything: accounts, classes, faces, model |

The sign-ins are public, so the role checks are not enough. `PublicDemo.java` adds three rules on the server, on only when
`PUBLIC_DEMO=true`:
1. **Only listed requests may change data** (sign-in and the attendance workflow). A new endpoint is closed until it is listed.
2. **Only the demo's own photos are checked.** Any other image is refused by its SHA-256 before it reaches the recognition
   service, so nobody's real face is processed. The page also turns the camera off by header.
3. **Text from visitors is replaced**, because the next visitor would read it.

## Faces
`recognition-service/build_public_demo.py` draws them and trains the model while the image is built. The build fails if a photo
does not give the promised result. Each check-in photo is kept out of training, but these are drawings with a clear texture per
person: they show the workflow and say **nothing about accuracy on people** ([evaluation.md](evaluation.md) does). DigiFace-1M is
not used here, because its licence covers non-commercial research, not a public website.

## One container
```
nginx (website, /api proxy) -> Spring Boot -> PostgreSQL
                                         \-> FastAPI recognition service
```
- **Why:** a free Render service has 512 MB, 0.1 CPU and no lasting disk, and cannot receive private network traffic, so separate
  services would each need a public address and would wake up separately.
- **The data resets by itself.** The database is inside the container. Every start begins with fresh demo data, which also clears
  whatever visitors did. Real data must never go there.
- **No secrets to set.** The JWT secret and the service token are made up at every start.
- **Start time.** The migrated database and a Java class archive (CDS) are prepared while the image is built. nginx answers at once and
  the page shows that the backend is still starting.
- **Trade-offs:** no scaling, no separate restarts (if one part stops, the container stops), and all visitors share the data.

Measured on 2026-12-28 with Docker limited to 512 MB: ready after about 2 minutes with 0.1 CPU, 14 seconds with 1 CPU; 430 MB
used at most during 40 seconds of requests from 6 clients.

## Run it
```bash
docker build -f deploy/public-demo/Dockerfile -t facetrack-demo .
docker run --rm --memory 512m -p 9000:10000 facetrack-demo      # http://localhost:9000
cd frontend && PUBLIC_DEMO=true BASE_URL=http://localhost:9000 npm run e2e
```
On Render: *New > Blueprint*, choose this repository, *Apply*. It reads `render.yaml`. Updates are started by hand (*Manual Deploy*).

## Known limits
- The host stops the demo after 15 minutes without visitors; the next visitor waits a few minutes.
- The request limit is shared by all visitors, and 10 wrong passwords for a demo account block it for 15 minutes. Someone could use
  either to disturb the demo, but not to reach data that is not already public.
