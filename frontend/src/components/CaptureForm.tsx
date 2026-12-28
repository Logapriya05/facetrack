import { useEffect, useRef, useState } from "react";
import { api, type DecisionResponse } from "../api";
import { useAuth } from "../auth";
import { errorText } from "../hooks";
import { PUBLIC_DEMO, SamplePhotos } from "./PublicDemo";
import { Badge } from "./Ui";

/**
 * Captures one frame from the camera (or, where the server allows it, takes a saved image) and posts it to
 * the recognition-check endpoint. The browser never decides the outcome: it only shows
 * the decision the backend returns. Nothing is kept after the request.
 */
export function CaptureForm({ sessionId, onDone }: { sessionId: number; onDone?: (r: DecisionResponse) => void }) {
  const uploadAllowed = useAuth().me?.photoUploadAllowed ?? false;
  const video = useRef<HTMLVideoElement>(null);
  const [stream, setStream] = useState<MediaStream | null>(null);
  const [mode, setMode] = useState<"camera" | "file">("camera");
  const [busy, setBusy] = useState(false);
  const [result, setResult] = useState<DecisionResponse | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => () => stream?.getTracks().forEach((t) => t.stop()), [stream]);

  async function startCamera() {
    setError(null);
    try {
      const s = await navigator.mediaDevices.getUserMedia({ video: { width: 640, height: 480 } });
      setStream(s);
      if (video.current) video.current.srcObject = s;
    } catch {
      setError(uploadAllowed ? "Camera not available. Use 'Upload image' instead, or ask faculty to mark you manually."
        : "Camera not available. Allow it in your browser and try again, or ask faculty to mark you manually.");
      if (uploadAllowed) setMode("file");
    }
  }

  function stopCamera() {
    stream?.getTracks().forEach((t) => t.stop());
    setStream(null);
  }

  async function submit(blob: Blob, source: "camera" | "upload") {
    setBusy(true);
    setError(null);
    setResult(null);
    const form = new FormData();
    form.append("image", blob, "capture");
    form.append("source", source);
    try {
      const r = await api.upload<DecisionResponse>(`/api/v1/attendance-sessions/${sessionId}/recognition-check`, form);
      setResult(r);
      onDone?.(r);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }

  function captureFrame() {
    const v = video.current;
    if (!v || !v.videoWidth) return;
    const canvas = document.createElement("canvas");
    canvas.width = v.videoWidth;
    canvas.height = v.videoHeight;
    canvas.getContext("2d")!.drawImage(v, 0, 0);
    canvas.toBlob((b) => b && submit(b, "camera"), "image/jpeg", 0.9);
  }

  return (
    <div className="capture">
      {PUBLIC_DEMO ? <SamplePhotos busy={busy} onPick={(photo) => submit(photo, "upload")} /> : <>
      <p className="muted small">Starting the camera asks your browser for permission. One photo is sent to suggest who is in it, and it is not stored. You do not have to use face recognition: faculty can always mark you manually.</p>
      {uploadAllowed && <div className="tabs">
        <button className={mode === "camera" ? "active" : ""} onClick={() => setMode("camera")}>Camera</button>
        <button className={mode === "file" ? "active" : ""} onClick={() => { stopCamera(); setMode("file"); }}>Upload image (test mode)</button>
      </div>}
      {mode === "camera" ? (
        <div>
          <div className={stream ? "preview" : "preview hidden"}><video ref={video} aria-label="Camera preview" autoPlay playsInline muted /></div>
          {!stream ? (
            <button onClick={startCamera}>Start camera</button>
          ) : (
            <div className="row">
              <button className="primary" disabled={busy} onClick={captureFrame}>{busy ? "Checking…" : "Capture and check in"}</button>
              <button onClick={stopCamera}>Stop camera</button>
            </div>
          )}
        </div>
      ) : (
        <label className="file">
          JPEG or PNG, up to 2 MB
          <input type="file" accept="image/jpeg,image/png" disabled={busy}
                 onChange={(e) => { const f = e.target.files?.[0]; if (f) submit(f, "upload"); e.target.value = ""; }} />
        </label>
      )}
      </>}
      {error && <div className="alert error" role="alert">{error}</div>}
      {result && (
        <div className={`alert ${result.decision === "MARKED" || result.decision === "ALREADY_RECORDED" ? "ok" : "warn"}`} role="status">
          <Badge value={result.decision} /> {result.message}
          {result.studentCode && <> — {result.studentName} ({result.studentCode})</>}
        </div>
      )}
      <p className="muted small">Face recognition only suggests an identity. Uncertain results are never recorded automatically; they go to faculty for review.</p>
    </div>
  );
}
