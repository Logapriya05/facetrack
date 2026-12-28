import { useState } from "react";
import { api, fmt, type EligibleSession } from "../api";
import { CaptureForm } from "../components/CaptureForm";
import { Async, Badge, Card, Empty } from "../components/Ui";
import { useLoad } from "../hooks";

export function StudentHome() {
  const state = useLoad(() => api.get<EligibleSession[]>("/api/v1/students/me/sessions"));
  const [active, setActive] = useState<number | null>(null);
  const [marked, setMarked] = useState<{ sessionId: number; message: string } | null>(null);

  return (
    <Card title="Open sessions" actions={<button onClick={state.reload}>Refresh</button>}>
      <Async state={state}>
        {(list) => list.length === 0 ? <Empty>No session is accepting attendance for your classes right now.</Empty> : (
          <ul className="list">
            {list.map((s) => (
              <li key={s.sessionId}>
                <div className="row spread">
                  <div><strong>{s.classLabel}</strong> {s.title && <>— {s.title}</>}<br />
                    <span className="muted small">{fmt(s.startsAt)} to {fmt(s.endsAt)}</span></div>
                  {s.alreadyRecorded ? <Badge value="ALREADY_RECORDED" /> :
                    <button className="primary" onClick={() => setActive(active === s.sessionId ? null : s.sessionId)}>
                      {active === s.sessionId ? "Cancel" : "Check in"}</button>}
                </div>
                {active === s.sessionId && !s.alreadyRecorded &&
                  <CaptureForm sessionId={s.sessionId} onDone={(r) => {
                    if (r.decision === "MARKED") setMarked({ sessionId: s.sessionId, message: r.message });
                    if (r.decision === "MARKED" || r.decision === "ALREADY_RECORDED") state.reload();
                  }} />}
                {marked?.sessionId === s.sessionId && s.alreadyRecorded && <div className="alert ok" role="status">{marked.message}</div>}
              </li>
            ))}
          </ul>
        )}
      </Async>
    </Card>
  );
}
