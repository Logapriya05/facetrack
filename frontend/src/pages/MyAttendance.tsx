import { useState } from "react";
import { api, fmt, type MyAttendance as Data } from "../api";
import { Async, Badge, Card, Empty } from "../components/Ui";
import { useLoad } from "../hooks";

export function DateRange({ from, to, onChange }: { from: string; to: string; onChange: (f: string, t: string) => void }) {
  return (
    <div className="row">
      <label className="inline">From <input type="date" value={from} onChange={(e) => onChange(e.target.value, to)} /></label>
      <label className="inline">To <input type="date" value={to} onChange={(e) => onChange(from, e.target.value)} /></label>
    </div>
  );
}

export function query(from: string, to: string) {
  const p = new URLSearchParams();
  if (from) p.set("from", from);
  if (to) p.set("to", to);
  return p.toString();
}

export function MyAttendance() {
  const [range, setRange] = useState({ from: "", to: "" });
  const state = useLoad(() => api.get<Data>(`/api/v1/students/me/attendance?${query(range.from, range.to)}`), [range.from, range.to]);
  return (
    <Card title="My attendance" actions={<DateRange from={range.from} to={range.to} onChange={(from, to) => setRange({ from, to })} />}>
      <Async state={state}>
        {(d) => (
          <>
            <div className="stats">
              <div><span>{d.present}</span>Present</div>
              <div><span>{d.absent}</span>Absent</div>
              <div><span>{d.pending}</span>Pending</div>
            </div>
            <p className="muted small">Showing {d.from} to {d.to}.</p>
            {d.sessions.length === 0 ? <Empty>No sessions in this period.</Empty> : (
              <table>
                <thead><tr><th>Class</th><th>Session</th><th>Started</th><th>Status</th><th>Method</th></tr></thead>
                <tbody>{d.sessions.map((s) => (
                  <tr key={s.sessionId}><td>{s.classLabel}</td><td>{s.title ?? "—"}</td><td>{fmt(s.startsAt)}</td>
                    <td><Badge value={s.status} /></td><td>{s.method?.toLowerCase() ?? "—"}</td></tr>
                ))}</tbody>
              </table>
            )}
          </>
        )}
      </Async>
    </Card>
  );
}
