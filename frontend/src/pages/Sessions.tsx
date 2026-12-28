import { Link } from "react-router-dom";
import { fmt, type Session } from "../api";
import { Async, Badge, Card, Empty, Pager } from "../components/Ui";
import { usePage } from "../hooks";

export function Sessions() {
  const { state, page, setPage } = usePage<Session>("/api/v1/attendance-sessions");
  return (
    <Card title="Attendance sessions" actions={<button onClick={state.reload}>Refresh</button>}>
      <Async state={state}>
        {({ items, total }) => total === 0 ? <Empty>No sessions yet.</Empty> : (<>
          <table>
            <thead><tr><th>Class</th><th>Title</th><th>Window</th><th>Status</th><th aria-label="Actions" /></tr></thead>
            <tbody>{items.map((s) => (
              <tr key={s.id}>
                <td>{s.classLabel}</td><td>{s.title ?? "—"}</td><td>{fmt(s.startsAt)} – {fmt(s.endsAt)}</td>
                <td><Badge value={s.acceptingAttendance ? "ACCEPTING" : s.status} /></td>
                <td><Link to={`/sessions/${s.id}`}>Open</Link></td>
              </tr>
            ))}</tbody>
          </table>
          <Pager page={page} total={total} onPage={setPage} />
        </>)}
      </Async>
    </Card>
  );
}
