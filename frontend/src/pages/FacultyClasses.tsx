import { useState, type FormEvent } from "react";
import { Link, useNavigate } from "react-router-dom";
import { api, type ClassSummary, type Session } from "../api";
import { Async, Card, Empty } from "../components/Ui";
import { errorText, useLoad } from "../hooks";

function localInput(d: Date) {
  const off = d.getTimezoneOffset() * 60000;
  return new Date(d.getTime() - off).toISOString().slice(0, 16);
}

function CreateSession({ classId }: { classId: number }) {
  const navigate = useNavigate();
  const now = new Date();
  const [title, setTitle] = useState("");
  const [startsAt, setStartsAt] = useState(localInput(now));
  const [endsAt, setEndsAt] = useState(localInput(new Date(now.getTime() + 60 * 60000)));
  const [error, setError] = useState<string | null>(null);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setError(null);
    try {
      const s = await api.post<Session>("/api/v1/attendance-sessions", {
        classSectionId: classId, title: title || null,
        startsAt: new Date(startsAt).toISOString(), endsAt: new Date(endsAt).toISOString(),
      });
      navigate(`/sessions/${s.id}`);
    } catch (err) {
      setError(errorText(err));
    }
  }

  return (
    <form className="inline-form" onSubmit={submit}>
      <input aria-label="Session title (optional)" placeholder="Title (optional)" value={title} maxLength={150} onChange={(e) => setTitle(e.target.value)} />
      <label className="inline">Starts <input type="datetime-local" required value={startsAt} onChange={(e) => setStartsAt(e.target.value)} /></label>
      <label className="inline">Ends <input type="datetime-local" required value={endsAt} onChange={(e) => setEndsAt(e.target.value)} /></label>
      <button className="primary">Create session</button>
      {error && <div className="alert error" role="alert">{error}</div>}
    </form>
  );
}

export function FacultyClasses() {
  const state = useLoad(() => api.get<ClassSummary[]>("/api/v1/faculty/me/classes"));
  const [open, setOpen] = useState<number | null>(null);
  return (
    <Card title="My classes">
      <Async state={state}>
        {(list) => list.length === 0 ? <Empty>You are not assigned to any class yet. Ask an administrator.</Empty> : (
          <ul className="list">
            {list.map((c) => (
              <li key={c.classSectionId}>
                <div className="row spread">
                  <div><strong>{c.courseCode} {c.sectionName}</strong> — {c.courseTitle}<br />
                    <span className="muted small">{c.academicTerm} · {c.activeEnrollments} enrolled</span></div>
                  <div className="row">
                    <Link to={`/classes/${c.classSectionId}/report`}>Report</Link>
                    <button onClick={() => setOpen(open === c.classSectionId ? null : c.classSectionId)}>New session</button>
                  </div>
                </div>
                {open === c.classSectionId && <CreateSession classId={c.classSectionId} />}
              </li>
            ))}
          </ul>
        )}
      </Async>
    </Card>
  );
}
