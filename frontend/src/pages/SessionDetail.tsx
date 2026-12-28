import { useState } from "react";
import { useParams } from "react-router-dom";
import { api, fmt, type DecisionResponse, type ReviewItem, type SessionRecords } from "../api";
import { useAuth } from "../auth";
import { CaptureForm } from "../components/CaptureForm";
import { Async, Badge, Card, Empty } from "../components/Ui";
import { errorText, useLoad } from "../hooks";

function ManualMark({ sessionId, studentId, recognitionResultId, current, onDone }:
  { sessionId: number; studentId: number; recognitionResultId?: number; current?: string; onDone: () => void }) {
  const [reason, setReason] = useState("");
  const [status, setStatus] = useState(current === "PRESENT" ? "ABSENT" : "PRESENT");
  const [msg, setMsg] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit() {
    if (!reason.trim()) { setMsg("A reason is required for the audit trail"); return; }
    setBusy(true);
    try {
      const r = await api.post<DecisionResponse>(`/api/v1/attendance-sessions/${sessionId}/manual-attendance`,
        { studentId, status, reason, recognitionResultId: recognitionResultId ?? null });
      setMsg(r.message);
      setReason("");
      onDone();
    } catch (e) {
      setMsg(errorText(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="manual">
      <select aria-label="Attendance status" value={status} onChange={(e) => setStatus(e.target.value)}>
        <option value="PRESENT">Present</option><option value="ABSENT">Absent</option>
      </select>
      <input aria-label="Reason (required)" placeholder="Reason (required)" maxLength={500} value={reason} onChange={(e) => setReason(e.target.value)} />
      <button disabled={busy} onClick={submit}>Save</button>
      {msg && <span className="muted small" role="status">{msg}</span>}
    </div>
  );
}

/** Marks the student the attempt was about: whoever was signed in, or at the class kiosk the suggested student. */
function ReviewActions({ sessionId, item, onDone, onDismiss }:
  { sessionId: number; item: ReviewItem; onDone: () => void; onDismiss: () => void }) {
  const studentId = item.signedInStudentId ?? item.candidateStudentId;
  const name = item.signedInStudentId ? item.signedInStudentName : item.candidateStudentName;
  return (
    <>
      {studentId && <><span className="small">Mark {name}:</span>
        <ManualMark sessionId={sessionId} studentId={studentId} recognitionResultId={item.recognitionResultId} onDone={onDone} /></>}
      <button className="link" onClick={onDismiss}>Dismiss without marking</button>
    </>
  );
}

export function SessionDetail() {
  const id = Number(useParams().id);
  const { me } = useAuth();
  const state = useLoad(() => api.get<SessionRecords>(`/api/v1/attendance-sessions/${id}/records`), [id]);
  const [editing, setEditing] = useState<number | null>(null);
  const [kiosk, setKiosk] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const isFaculty = me?.role === "FACULTY";

  async function close() {
    if (!window.confirm("Close this session? Recognition check-ins will stop.")) return;
    try {
      await api.post(`/api/v1/attendance-sessions/${id}/close`);
      state.reload();
    } catch (e) {
      setError(errorText(e));
    }
  }

  async function dismiss(resultId: number) {
    try {
      await api.post(`/api/v1/attendance-sessions/${id}/reviews/${resultId}/dismiss`);
      state.reload();
    } catch (e) {
      setError(errorText(e));
    }
  }

  return (
    <Async state={state}>
      {(d) => (
        <>
          <Card title={`${d.session.classLabel}${d.session.title ? " — " + d.session.title : ""}`}
                actions={isFaculty && d.session.status === "OPEN" ? <button className="danger" onClick={close}>Close session</button> : undefined}>
            <p>
              <Badge value={d.session.acceptingAttendance ? "ACCEPTING" : d.session.status} />{" "}
              <span className="muted">{fmt(d.session.startsAt)} to {fmt(d.session.endsAt)}</span>
            </p>
            {error && <div className="alert error" role="alert">{error}</div>}
            <div className="stats">
              <div><span>{d.presentCount}</span>Present</div>
              <div><span>{d.absentCount}</span>Absent</div>
              <div><span>{d.notMarkedCount}</span>Not marked</div>
            </div>
            {isFaculty && d.session.acceptingAttendance && (
              <>
                <button onClick={() => setKiosk(!kiosk)}>{kiosk ? "Hide class check-in" : "Class check-in (kiosk)"}</button>
                {kiosk && <CaptureForm sessionId={id} onDone={() => state.reload()} />}
              </>
            )}
          </Card>

          <Card title={`Needs review (${d.reviewQueue.length})`}>
            {d.reviewQueue.length === 0 ? <Empty>No uncertain recognitions waiting.</Empty> : (
              <table>
                <thead><tr><th>When</th><th>Reason</th><th>Signed in as</th><th>Face looks like</th><th aria-label="Actions" /></tr></thead>
                <tbody>{d.reviewQueue.map((r) => (
                  <tr key={r.recognitionResultId}>
                    <td>{fmt(r.createdAt)}</td><td><Badge value={r.reasonCode} /></td>
                    <td>{r.signedInStudentCode ? `${r.signedInStudentName} (${r.signedInStudentCode})` : "Class check-in"}</td>
                    <td>{r.candidateStudentCode ? `${r.candidateStudentName} (${r.candidateStudentCode})` : "Unknown"}</td>
                    <td>{isFaculty && <ReviewActions sessionId={id} item={r} onDone={state.reload} onDismiss={() => dismiss(r.recognitionResultId)} />}</td>
                  </tr>
                ))}</tbody>
              </table>
            )}
          </Card>

          <Card title="Roster">
            {d.roster.length === 0 ? <Empty>No students enrolled.</Empty> : (
              <table>
                <thead><tr><th>Code</th><th>Name</th><th>Status</th><th>Method</th><th>Marked</th><th aria-label="Actions" /></tr></thead>
                <tbody>{d.roster.map((r) => (
                  <tr key={r.studentId}>
                    <td>{r.studentCode}</td><td>{r.studentName}</td><td><Badge value={r.status} /></td>
                    <td>{r.method?.toLowerCase() ?? "—"}</td><td>{fmt(r.markedAt)}</td>
                    <td>{isFaculty && (editing === r.studentId
                      ? <ManualMark sessionId={id} studentId={r.studentId} current={r.status} onDone={() => { setEditing(null); state.reload(); }} />
                      : <button className="link" onClick={() => setEditing(r.studentId)}>Mark manually</button>)}</td>
                  </tr>
                ))}</tbody>
              </table>
            )}
          </Card>
        </>
      )}
    </Async>
  );
}
