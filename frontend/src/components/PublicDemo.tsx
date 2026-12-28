import { useEffect, useState } from "react";
import { useAuth } from "../auth";
import { errorText } from "../hooks";

/** Set only when the public demo image is built (deploy/public-demo). The backend enforces its rules on its own. */
export const PUBLIC_DEMO = import.meta.env.VITE_PUBLIC_DEMO === "true";

const PASSWORD = "demo-password-123"; // public on purpose: DemoDataSeeder
const STUDENTS = Array.from({ length: 24 }, (_, i) => `DEMO${1001 + i}`);
const randomStudent = (except?: string | null) => {
  const others = STUDENTS.filter((s) => s !== except);
  return others[Math.floor(Math.random() * others.length)];
};

/** The free host stops the demo when nobody uses it. The website is back at once, the backend needs longer. */
function useBackendReady() {
  const [ready, setReady] = useState(false);
  const [seconds, setSeconds] = useState(0);
  useEffect(() => {
    if (ready) return;
    const started = Date.now();
    let stopped = false;
    const check = async () => {
      const ok = await fetch("/ready", { signal: AbortSignal.timeout(5000) }).then((r) => r.ok, () => false);
      if (stopped) return;
      setSeconds(Math.round((Date.now() - started) / 1000));
      if (ok) setReady(true);
      else timer = window.setTimeout(check, 2000);
    };
    let timer = window.setTimeout(check, 0);
    return () => { stopped = true; clearTimeout(timer); };
  }, [ready]);
  return { ready, seconds };
}

export function DemoSignIn() {
  const { login } = useAuth();
  const { ready, seconds } = useBackendReady();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function enter(user: string) {
    setBusy(true);
    setError(null);
    try {
      await login(`${user}@facetrack.local`, PASSWORD);
    } catch (e) {
      setError(errorText(e));
      setBusy(false);
    }
  }

  return (
    <div className="card demo-sign-in">
      <h1>Try the demo</h1>
      <p className="muted">Choose a role. No account needed. Every person, face and record here is made up.</p>
      <button className="primary" disabled={!ready || busy} onClick={() => enter(randomStudent().replace("DEMO", "student"))}>Student: check in with a face</button>
      <button className="primary" disabled={!ready || busy} onClick={() => enter("faculty")}>Teacher: review and correct attendance</button>
      <button className="primary" disabled={!ready || busy} onClick={() => enter("admin")}>Admin: look around (view only)</button>
      {!ready && <div className="alert warn" role="status">
        Waking up the demo server. It sleeps when nobody is using it, and starting can take a few minutes.{seconds >= 5 && ` ${seconds} s so far.`}
      </div>}
      {busy && <p className="muted small" role="status">Signing in…</p>}
      {error && <div className="alert error" role="alert">{error}</div>}
    </div>
  );
}

export function DemoBanner() {
  return <p className="demo-banner">Public demo with made-up people. Changes are temporary and other visitors can see them.</p>;
}

/** Replaces the camera and the file picker, so that no visitor's own face is ever sent. */
export function SamplePhotos({ busy, onPick }: { busy: boolean; onPick: (photo: Blob) => void }) {
  const { me } = useAuth();
  const [other] = useState(() => randomStudent(me?.studentCode));
  const [error, setError] = useState<string | null>(null);
  const photos = [
    me?.studentCode ? { file: me.studentCode, label: "Your own face" } : { file: other, label: "A student of this class" },
    ...(me?.studentCode ? [{ file: other, label: "Another student's face" }] : []),
    { file: "stranger", label: "Someone not enrolled" },
    { file: "two-faces", label: "Two people" },
    { file: "no-face", label: "Nobody in the picture" },
  ];

  async function pick(file: string) {
    setError(null);
    try {
      const res = await fetch(`/sample-photos/${file}.jpg`);
      if (!res.ok) throw new Error("The sample photo could not be loaded");
      onPick(await res.blob());
    } catch (e) {
      setError(errorText(e));
    }
  }

  return (
    <div>
      <p className="muted small">Pick a drawn photo to send, as if the camera had taken it. The public demo does not use your camera.</p>
      <div className="sample-photos">
        {photos.map((p) => (
          <button key={p.label} disabled={busy} onClick={() => pick(p.file)}>
            <img src={`/sample-photos/${p.file}.jpg`} alt="" height="120" />{p.label}
          </button>
        ))}
      </div>
      {error && <div className="alert error" role="alert">{error}</div>}
    </div>
  );
}
