import { useState, type FormEvent } from "react";
import { errorText } from "../hooks";

export interface Field { name: string; label: string; type?: string; required?: boolean; options?: { value: string; label: string }[]; step?: string; autoComplete?: string }

/** Small generic create-form used by the admin screens. Server-side validation errors are shown inline. */
export function SimpleForm({ fields, submitLabel, onSubmit }: { fields: Field[]; submitLabel: string; onSubmit: (v: Record<string, string>) => Promise<unknown> }) {
  const empty = Object.fromEntries(fields.map((f) => [f.name, ""]));
  const [values, setValues] = useState<Record<string, string>>(empty);
  const [error, setError] = useState<string | null>(null);
  const [ok, setOk] = useState(false);
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    setOk(false);
    try {
      await onSubmit(values);
      setValues(empty);
      setOk(true);
    } catch (err) {
      setError(errorText(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="inline-form" onSubmit={submit}>
      {fields.map((f) => f.options ? (
        <select key={f.name} aria-label={f.label} required={f.required !== false} value={values[f.name]} onChange={(e) => setValues({ ...values, [f.name]: e.target.value })}>
          <option value="">{f.label}…</option>
          {f.options.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
        </select>
      ) : (
        <input key={f.name} aria-label={f.label} placeholder={f.label} type={f.type ?? "text"} step={f.step} autoComplete={f.autoComplete} required={f.required !== false}
               value={values[f.name]} onChange={(e) => setValues({ ...values, [f.name]: e.target.value })} />
      ))}
      <button className="primary" disabled={busy}>{submitLabel}</button>
      {error && <div className="alert error" role="alert">{error}</div>}
      {ok && <span className="muted small" role="status">Saved.</span>}
    </form>
  );
}
