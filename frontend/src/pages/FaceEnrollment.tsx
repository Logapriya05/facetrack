import { useEffect, useRef, useState } from "react";
import { Link, useParams } from "react-router-dom";
import { api, fmt } from "../api";
import { PUBLIC_DEMO } from "../components/PublicDemo";
import { Async, Badge, Card } from "../components/Ui";
import { errorText, useLoad } from "../hooks";

interface Status {
  studentId: number; studentCode: string; studentName: string; status: "NOT_STARTED" | "ACTIVE" | "DELETED";
  consentRecordedAt: string | null; sampleCount: number; minimumSamples: number; lastSampleAt: string | null;
}
interface SampleResult { accepted: boolean; status: string; reasonCode: string | null; sampleCount: number; message: string }

const DELETED = {
  NOT_IN_MODEL: "All face samples deleted.",
  RETRAINED: "All face samples deleted, and the model was retrained without this student.",
  MODEL_REMOVED: "All face samples deleted. Nobody else has enough samples, so the model was removed too. Faculty can mark attendance manually until students are enrolled again.",
  RETRAIN_NEEDED: "All face samples deleted, and check-ins refuse this face from now on. The model could not be updated: retrain it from the Recognition models page.",
};
const BURST = 10; // frames per "Capture" click, a short pause between each so the pose varies a little

/**
 * Admin captures face samples for one student. Each frame goes to the backend, which forwards it to the
 * recognition service; only a 200x200 grey face crop is stored there. The browser keeps nothing.
 */
export function FaceEnrollment() {
  const id = Number(useParams().id);
  const state = useLoad(() => api.get<Status>(`/api/v1/admin/students/${id}/face-enrollment`), [id]);
  const video = useRef<HTMLVideoElement>(null);
  const [stream, setStream] = useState<MediaStream | null>(null);
  const [consent, setConsent] = useState(false);
  const [busy, setBusy] = useState(false);
  const [log, setLog] = useState<string[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [deleted, setDeleted] = useState<string | null>(null);

  useEffect(() => () => stream?.getTracks().forEach((t) => t.stop()), [stream]);

  const note = (m: string) => setLog((l) => [m, ...l].slice(0, 8));

  async function recordConsent() {
    setError(null);
    try {
      await api.post(`/api/v1/admin/students/${id}/face-enrollment/consent`, { consentConfirmed: true });
      state.reload();
    } catch (e) { setError(errorText(e)); }
  }

  async function startCamera() {
    setError(null);
    try {
      const s = await navigator.mediaDevices.getUserMedia({ video: { width: 640, height: 480 } });
      setStream(s);
      if (video.current) video.current.srcObject = s;
    } catch {
      setError("Camera not available. You can upload photos instead.");
    }
  }

  async function send(blob: Blob) {
    const form = new FormData();
    form.append("image", blob, "sample");
    const r = await api.upload<SampleResult>(`/api/v1/admin/students/${id}/face-enrollment/samples`, form);
    note(r.message);
    return r;
  }

  function frame(): Promise<Blob | null> {
    const v = video.current!;
    const c = document.createElement("canvas");
    c.width = v.videoWidth;
    c.height = v.videoHeight;
    c.getContext("2d")!.drawImage(v, 0, 0);
    return new Promise((res) => c.toBlob(res, "image/jpeg", 0.92));
  }

  async function captureBurst() {
    setBusy(true);
    setError(null);
    try {
      for (let i = 0; i < BURST; i++) {
        const b = await frame();
        if (b) await send(b);
        await new Promise((r) => setTimeout(r, 400));
      }
    } catch (e) { setError(errorText(e)); }
    finally { setBusy(false); state.reload(); }
  }

  async function uploadFiles(files: FileList) {
    setBusy(true);
    setError(null);
    try { for (const f of Array.from(files)) await send(f); }
    catch (e) { setError(errorText(e)); }
    finally { setBusy(false); state.reload(); }
  }

  async function remove() {
    setError(null);
    if (!window.confirm("Delete all stored face samples for this student and withdraw their consent? They will no longer be recognised.")) return;
    try {
      const r = await api.del<{ modelUpdate: keyof typeof DELETED }>(`/api/v1/admin/students/${id}/face-enrollment`);
      setDeleted(DELETED[r.modelUpdate]);
      state.reload();
    } catch (e) { setError(errorText(e)); }
  }

  return (
    <Async state={state}>
      {(s) => (
        <Card title={`Face enrollment — ${s.studentName} (${s.studentCode})`} actions={<Link to="/">Back to students</Link>}>
          <p><Badge value={s.status} /> <strong>{s.sampleCount}</strong> sample(s) stored · at least {s.minimumSamples} needed
            {s.lastSampleAt && <span className="muted small"> · last {fmt(s.lastSampleAt)}</span>}</p>
          {error && <div className="alert error" role="alert">{error}</div>}
          {deleted && s.status === "DELETED" && <div className="alert ok" role="status">{deleted}</div>}

          {PUBLIC_DEMO ? (
            <p className="muted">Face registration is switched off in the public demo, so that nobody's real face is collected.
              In the full app, the admin records the student's consent here, takes the samples with the camera and can delete them again.</p>
          ) : s.status !== "ACTIVE" ? (
            <div className="capture">
              <label className="inline">
                <input type="checkbox" checked={consent} onChange={(e) => setConsent(e.target.checked)} />
                The student has given informed consent to face capture for attendance, and knows they can ask to be marked manually instead.
              </label>
              <button className="primary" disabled={!consent} onClick={recordConsent}>Record consent</button>
            </div>
          ) : (
            <div className="capture">
              <p className="muted small">Consent recorded {fmt(s.consentRecordedAt)}. Ask the student to face the camera alone, in good light,
                and turn their head slightly between captures. 20–30 samples work better than the minimum.</p>
              <div className={stream ? "preview" : "preview hidden"}><video ref={video} aria-label="Camera preview" autoPlay playsInline muted /></div>
              <div className="row">
                {!stream ? <button onClick={startCamera}>Start camera</button> :
                  <button className="primary" disabled={busy} onClick={captureBurst}>{busy ? "Capturing…" : `Capture ${BURST} samples`}</button>}
                <label className="file inline">or upload photos
                  <input type="file" multiple accept="image/jpeg,image/png" disabled={busy}
                         onChange={(e) => { if (e.target.files?.length) uploadFiles(e.target.files); e.target.value = ""; }} />
                </label>
              </div>
              {log.length > 0 && <ul className="small">{log.map((m, i) => <li key={i}>{m}</li>)}</ul>}
              {s.sampleCount >= s.minimumSamples &&
                <div className="alert ok" role="status">Enough samples. Go to <Link to="/admin/models">Recognition models</Link> and click <strong>Retrain model</strong> so this student can be recognised.</div>}
              <button className="danger" onClick={remove}>Delete face data</button>
            </div>
          )}
        </Card>
      )}
    </Async>
  );
}
