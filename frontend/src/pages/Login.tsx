import { useState, type FormEvent } from "react";
import logoFull from "../assets/logo-full.webp";
import { useAuth } from "../auth";
import { DemoSignIn, PUBLIC_DEMO } from "../components/PublicDemo";
import { errorText } from "../hooks";

export function Login() {
  const { login } = useAuth();
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await login(email.trim(), password);
    } catch (err) {
      setError(errorText(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="login">
      <div className="login-brand">
        <img src={logoFull} width="569" height="648" alt="FaceTrack: AI-powered facial recognition and management system" />
      </div>
      {PUBLIC_DEMO ? <DemoSignIn /> : <form className="card" onSubmit={submit}>
        <h1>Sign in</h1>
        <p className="muted">Use your FaceTrack account to manage or record attendance.</p>
        <label>Email<input type="email" required autoComplete="username" value={email} onChange={(e) => setEmail(e.target.value)} /></label>
        <label>Password<input type="password" required autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} /></label>
        {error && <div className="alert error" role="alert">{error}</div>}
        <button className="primary" disabled={busy}>{busy ? "Signing in…" : "Sign in"}</button>
      </form>}
    </div>
  );
}
