import { useState } from "react";
import { useParams } from "react-router-dom";
import { api, type ClassReport as Data } from "../api";
import { Async, Badge, Card, Empty } from "../components/Ui";
import { errorText, useLoad } from "../hooks";
import { DateRange, query } from "./MyAttendance";

export function ClassReport() {
  const id = Number(useParams().id);
  const [range, setRange] = useState({ from: "", to: "" });
  const [error, setError] = useState<string | null>(null);
  const q = query(range.from, range.to);
  const state = useLoad(() => api.get<Data>(`/api/v1/classes/${id}/attendance-report?${q}`), [id, q]);

  async function exportCsv() {
    try {
      await api.download(`/api/v1/classes/${id}/attendance-report?${q}&format=csv`, `class-${id}-attendance.csv`);
    } catch (e) {
      setError(errorText(e));
    }
  }

  return (
    <Async state={state}>
      {(d) => (
        <Card title={`Attendance report — ${d.classLabel}`}
              actions={<div className="row"><DateRange from={range.from} to={range.to} onChange={(from, to) => setRange({ from, to })} />
                <button onClick={exportCsv}>Export CSV</button></div>}>
          {error && <div className="alert error" role="alert">{error}</div>}
          <p className="muted small">{d.from} to {d.to} · {d.sessionsCounted} finished session(s) counted. Open sessions are not counted yet.</p>
          {d.students.length === 0 ? <Empty>No students enrolled.</Empty> : (
            <table>
              <thead><tr><th>Code</th><th>Name</th><th>Present</th><th>Absent</th><th>Rate</th></tr></thead>
              <tbody>{d.students.map((s) => (
                <tr key={s.studentId}><td>{s.studentCode}</td><td>{s.studentName}{s.enrollmentStatus === "DROPPED" && <> <Badge value="DROPPED" /></>}</td><td>{s.present}</td><td>{s.absent}</td>
                  <td>{s.attendanceRate === null ? "—" : `${s.attendanceRate}%`}</td></tr>
              ))}</tbody>
            </table>
          )}
        </Card>
      )}
    </Async>
  );
}
