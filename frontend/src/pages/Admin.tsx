import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { api, fmt, type Assignment, type AuditEvent, type Course, type Enrollment, type FacultyMember, type ModelInUse, type RecognitionModel, type Section, type Student } from "../api";
import { SimpleForm } from "../components/SimpleForm";
import { Async, Badge, Card, Empty, ErrorBox, Pager } from "../components/Ui";
import { errorText, useLoad, usePage } from "../hooks";

/** For someone who forgot their password. Their earlier sign-ins end. */
function ResetPassword({ kind, person, onClose }: { kind: "students" | "faculty"; person: { id: number; displayName: string }; onClose: () => void }) {
  return (
    <Card title={`Reset the password of ${person.displayName}`} actions={<button onClick={onClose}>Close</button>}>
      <p className="muted small">Give them the new password in person and ask them to change it after signing in.</p>
      <SimpleForm key={person.id} submitLabel="Reset password" fields={[
        { name: "newPassword", label: "New password (8+)", type: "password", autoComplete: "new-password" }]}
        onSubmit={(v) => api.post(`/api/v1/admin/${kind}/${person.id}/password`, { newPassword: v.newPassword })} />
    </Card>
  );
}

/** Waits until typing pauses, so that a search does not send a request per letter. */
function useDebounced(value: string) {
  const [settled, setSettled] = useState(value);
  useEffect(() => { const t = setTimeout(() => setSettled(value), 300); return () => clearTimeout(t); }, [value]);
  return settled;
}

export function AdminStudents() {
  const [search, setSearch] = useState("");
  const [review, setReview] = useState(false);
  const { state, page, setPage } = usePage<Student>(`/api/v1/admin/students?search=${encodeURIComponent(useDebounced(search))}&faceDataReview=${review}`);
  const reviews = useLoad(() => api.page<Student>("/api/v1/admin/students?faceDataReview=true", 0, 1));
  const [resetting, setResetting] = useState<Student | null>(null);
  const [error, setError] = useState<string | null>(null);
  const toggle = async (s: Student) => {
    if (s.status === "ACTIVE" && s.faceSamples > 0 &&
        !window.confirm(`${s.displayName} has ${s.faceSamples} stored face samples. After deactivating, delete their face data (retention policy).`)) return;
    try {
      await api.patch(`/api/v1/admin/students/${s.id}/status`, { status: s.status === "ACTIVE" ? "INACTIVE" : "ACTIVE" });
      state.reload();
      reviews.reload();
    } catch (e) { setError(errorText(e)); }
  };
  return (
    <>
      <Card title="Register student">
        <p className="muted small">The student code must match the ID used in the recognition dataset folder (<code>dataset/&lt;code&gt;_&lt;name&gt;</code>).</p>
        <SimpleForm submitLabel="Register" fields={[
          { name: "studentCode", label: "Student code" }, { name: "displayName", label: "Full name" },
          { name: "email", label: "Email", type: "email" }, { name: "initialPassword", label: "Initial password (8+)", type: "password" }]}
          onSubmit={async (v) => { await api.post("/api/v1/admin/students", v); state.reload(); }} />
      </Card>
      <Card title="Students">
        {error && <ErrorBox message={error} />}
        {(reviews.data?.total ?? 0) > 0 &&
          <div className="alert warn">{reviews.data!.total} inactive student(s) still have stored face samples. Open their face enrollment and delete the face data.</div>}
        <div className="row filters">
          <input type="search" aria-label="Search students" placeholder="Search by code or name" value={search} onChange={(e) => setSearch(e.target.value)} />
          <label className="inline"><input type="checkbox" checked={review} onChange={(e) => setReview(e.target.checked)} /> Only inactive students with face data</label>
        </div>
        <Async state={state}>
          {({ items, total }) => total === 0 ? <Empty>{search || review ? "No students match." : "No students registered."}</Empty> : (<>
            <table>
              <thead><tr><th>Code</th><th>Name</th><th>Email</th><th>Status</th><th>Face samples</th><th aria-label="Actions" /></tr></thead>
              <tbody>{items.map((s) => (
                <tr key={s.id}><td>{s.studentCode}</td><td>{s.displayName}</td><td>{s.email}</td><td><Badge value={s.status} /></td>
                  <td>{s.faceSamples}{s.faceDataReviewNeeded && <> <span className="badge b-absent" title="Inactive student still has face data: delete it">delete face data</span></>}</td>
                  <td className="row"><Link to={`/admin/students/${s.id}/face`}>Face enrollment</Link>
                    <button className="link" onClick={() => toggle(s)}>{s.status === "ACTIVE" ? "Deactivate" : "Reactivate"}</button>
                    <button className="link" onClick={() => setResetting(s)}>Reset password</button></td></tr>
              ))}</tbody>
            </table>
            <Pager page={page} total={total} onPage={setPage} />
          </>)}
        </Async>
      </Card>
      {resetting && <ResetPassword kind="students" person={resetting} onClose={() => setResetting(null)} />}
    </>
  );
}

export function AdminFaculty() {
  const { state, page, setPage } = usePage<FacultyMember>("/api/v1/admin/faculty");
  const [resetting, setResetting] = useState<FacultyMember | null>(null);
  const [error, setError] = useState<string | null>(null);
  const toggle = async (f: FacultyMember) => {
    try {
      await api.patch(`/api/v1/admin/faculty/${f.id}/status`, { status: f.status === "ACTIVE" ? "INACTIVE" : "ACTIVE" });
      state.reload();
    } catch (e) { setError(errorText(e)); }
  };
  return (
    <>
      <Card title="Register faculty">
        <SimpleForm submitLabel="Register" fields={[
          { name: "displayName", label: "Full name" }, { name: "email", label: "Email", type: "email" },
          { name: "initialPassword", label: "Initial password (8+)", type: "password" }]}
          onSubmit={async (v) => { await api.post("/api/v1/admin/faculty", v); state.reload(); }} />
      </Card>
      <Card title="Faculty">
        {error && <ErrorBox message={error} />}
        <Async state={state}>
          {({ items, total }) => total === 0 ? <Empty>No faculty registered.</Empty> : (<>
            <table>
              <thead><tr><th>Name</th><th>Email</th><th>Status</th><th aria-label="Actions" /></tr></thead>
              <tbody>{items.map((f) => (
                <tr key={f.id}><td>{f.displayName}</td><td>{f.email}</td><td><Badge value={f.status} /></td>
                  <td className="row"><button className="link" onClick={() => toggle(f)}>{f.status === "ACTIVE" ? "Deactivate" : "Reactivate"}</button>
                    <button className="link" onClick={() => setResetting(f)}>Reset password</button></td></tr>
              ))}</tbody>
            </table>
            <Pager page={page} total={total} onPage={setPage} />
          </>)}
        </Async>
      </Card>
      {resetting && <ResetPassword kind="faculty" person={resetting} onClose={() => setResetting(null)} />}
    </>
  );
}

const CHOICES = 200; // the most one request returns

function SectionMembers({ section }: { section: Section }) {
  const [search, setSearch] = useState("");
  const query = useDebounced(search);
  const students = useLoad(() => api.page<Student>(`/api/v1/admin/students?search=${encodeURIComponent(query)}`, 0, CHOICES), [query]);
  const faculty = useLoad(() => api.page<FacultyMember>("/api/v1/admin/faculty", 0, CHOICES));
  const enr = useLoad(() => api.get<Enrollment[]>(`/api/v1/admin/enrollments?classSectionId=${section.id}`), [section.id]);
  const asg = useLoad(() => api.get<Assignment[]>(`/api/v1/admin/faculty-assignments?classSectionId=${section.id}`), [section.id]);
  const [error, setError] = useState<string | null>(null);
  const setStatus = async (e: Enrollment) => {
    try {
      await api.patch(`/api/v1/admin/enrollments/${e.id}/status`, { status: e.status === "ACTIVE" ? "DROPPED" : "ACTIVE" });
      enr.reload();
    } catch (err) { setError(errorText(err)); }
  };
  return (
    <div className="grid2">
      <div>
        <h3>Faculty assigned</h3>
        <SimpleForm submitLabel="Assign" fields={[{ name: "facultyId", label: "Faculty",
          options: (faculty.data?.items ?? []).filter((f) => f.status === "ACTIVE").map((f) => ({ value: String(f.id), label: f.displayName })) }]}
          onSubmit={async (v) => { await api.post("/api/v1/admin/faculty-assignments", { facultyId: Number(v.facultyId), classSectionId: section.id }); asg.reload(); }} />
        <Async state={asg}>{(list) => list.length === 0 ? <Empty>Nobody assigned.</Empty> :
          <ul>{list.map((a) => <li key={a.id}>{a.facultyName}</li>)}</ul>}</Async>
      </div>
      <div>
        <h3>Enrollments</h3>
        <input type="search" aria-label="Find a student to enroll" placeholder="Find a student by code or name" value={search} onChange={(e) => setSearch(e.target.value)} />
        {(students.data?.total ?? 0) > CHOICES && <p className="muted small">The list shows the first {CHOICES} of {students.data!.total}. Search to narrow it down.</p>}
        <SimpleForm submitLabel="Enroll" fields={[{ name: "studentId", label: "Student",
          options: (students.data?.items ?? []).filter((s) => s.status === "ACTIVE").map((s) => ({ value: String(s.id), label: `${s.studentCode} — ${s.displayName}` })) }]}
          onSubmit={async (v) => { await api.post("/api/v1/admin/enrollments", { studentId: Number(v.studentId), classSectionId: section.id }); enr.reload(); }} />
        {error && <ErrorBox message={error} />}
        <Async state={enr}>{(list) => list.length === 0 ? <Empty>No enrollments.</Empty> : (
          <table><tbody>{list.map((e) => (
            <tr key={e.id}><td>{e.studentCode}</td><td>{e.studentName}</td><td><Badge value={e.status} /></td>
              <td><button className="link" onClick={() => setStatus(e)}>{e.status === "ACTIVE" ? "Drop" : "Re-enroll"}</button></td></tr>
          ))}</tbody></table>
        )}</Async>
      </div>
    </div>
  );
}

export function AdminClasses() {
  const courses = useLoad(() => api.get<Course[]>("/api/v1/admin/courses"));
  const sections = useLoad(() => api.get<Section[]>("/api/v1/admin/class-sections"));
  const [selected, setSelected] = useState<number | null>(null);
  return (
    <>
      <Card title="Courses">
        <SimpleForm submitLabel="Add course" fields={[{ name: "code", label: "Code (e.g. CS301)" }, { name: "title", label: "Title" }]}
          onSubmit={async (v) => { await api.post("/api/v1/admin/courses", v); courses.reload(); }} />
        <Async state={courses}>{(list) => list.length === 0 ? <Empty>No courses.</Empty> :
          <p>{list.map((c) => <span key={c.id} className="chip">{c.code} — {c.title}</span>)}</p>}</Async>
      </Card>
      <Card title="Class sections">
        <Async state={courses}>{(cs) => (
          <SimpleForm submitLabel="Add section" fields={[
            { name: "courseId", label: "Course", options: cs.map((c) => ({ value: String(c.id), label: c.code })) },
            { name: "sectionName", label: "Section (e.g. A)" }, { name: "academicTerm", label: "Term (e.g. 2026-EVEN)" }]}
            onSubmit={async (v) => { await api.post("/api/v1/admin/class-sections", { ...v, courseId: Number(v.courseId) }); sections.reload(); }} />
        )}</Async>
        <Async state={sections}>{(list) => list.length === 0 ? <Empty>No sections.</Empty> : (
          <table>
            <thead><tr><th>Class</th><th>Term</th><th>Enrolled</th><th aria-label="Actions" /></tr></thead>
            <tbody>{list.map((s) => (
              <tr key={s.id} className={selected === s.id ? "selected" : ""}>
                <td>{s.courseCode} {s.sectionName} — {s.courseTitle}</td><td>{s.academicTerm}</td><td>{s.activeEnrollments}</td>
                <td className="row"><button className="link" onClick={() => setSelected(selected === s.id ? null : s.id)}>Manage</button>
                  <Link to={`/classes/${s.id}/report`}>Report</Link></td>
              </tr>
            ))}</tbody>
          </table>
        )}</Async>
      </Card>
      {selected && sections.data && (
        <Card title="Manage section">
          <SectionMembers section={sections.data.find((s) => s.id === selected)!} />
        </Card>
      )}
    </>
  );
}

export function AdminModels() {
  const state = useLoad(() => api.get<RecognitionModel[]>("/api/v1/admin/recognition-models"));
  const inUse = useLoad(() => api.get<ModelInUse>("/api/v1/admin/recognition-models/in-use"));
  const [error, setError] = useState<string | null>(null);
  const [training, setTraining] = useState(false);
  const [trained, setTrained] = useState<string | null>(null);
  const retrain = async () => {
    setTraining(true); setError(null); setTrained(null);
    try {
      const r = await api.train<{ modelVersion: string; identities: number; samples: number; skippedStudentCodes: string[] }>("/api/v1/admin/recognition-models/train");
      setTrained(`Model ${r.modelVersion} trained on ${r.identities} student(s), ${r.samples} sample(s), and activated.` +
        (r.skippedStudentCodes.length ? ` Skipped (too few samples): ${r.skippedStudentCodes.join(", ")}.` : ""));
      state.reload();
    } catch (e) { setError(errorText(e)); } finally { setTraining(false); inUse.reload(); }
  };
  const acceptRunning = async () => {
    try { await api.post("/api/v1/admin/recognition-models/in-use/accept"); setError(null); inUse.reload(); state.reload(); } catch (e) { setError(errorText(e)); }
  };
  const activate = async (m: RecognitionModel) => {
    if (!window.confirm(`Activate ${m.modelVersion}? Its threshold will be used for every new check-in.`)) return;
    try { await api.post(`/api/v1/admin/recognition-models/${m.id}/activate`); state.reload(); inUse.reload(); } catch (e) { setError(errorText(e)); }
  };
  return (
    <>
      <Card title="Retrain from enrolled faces" actions={<button className="primary" disabled={training} onClick={retrain}>{training ? "Training…" : "Retrain model"}</button>}>
        <p className="muted small">Trains a new LBPH model from the stored face samples of active students with consent (students with fewer than 5 are skipped), then makes it the active model. The distance threshold is carried over from the current model.</p>
        {trained && <div className="alert ok" role="status">{trained}</div>}
        {error && <ErrorBox message={error} />}
        {inUse.data && !inUse.data.inSync && !training && (inUse.data.runningVersion === null
          ? <div className="alert warn">The recognition service is not reachable or has no model. Every check-in goes to manual review until this is fixed.</div>
          : <div className="alert warn">The recognition service uses {inUse.data.runningVersion}, but {inUse.data.expectedVersion ?? "no model"} is marked active here, so
              every check-in goes to manual review. This happens when a retrain finished late.{" "}
              <button onClick={acceptRunning}>Make {inUse.data.runningVersion} active</button></div>)}
      </Card>
      <Card title="Register model version">
        <p className="muted small">The model version must equal the recognition service's <code>MODEL_VERSION</code>. Set the distance threshold from a held-out evaluation (lower distance = closer match).</p>
        <SimpleForm submitLabel="Register" fields={[
          { name: "modelVersion", label: "Model version" }, { name: "artifactReference", label: "Artifact reference" },
          { name: "distanceThreshold", label: "Distance threshold", type: "number", step: "0.001" }, { name: "thresholdVersion", label: "Threshold version" }]}
          onSubmit={async (v) => { await api.post("/api/v1/admin/recognition-models", { ...v, distanceThreshold: Number(v.distanceThreshold) }); state.reload(); }} />
      </Card>
      <Card title="Recognition models">
        <Async state={state}>{(list) => (
          <table>
            <thead><tr><th>Version</th><th>Threshold</th><th>Threshold version</th><th>Deployed</th><th>Status</th><th aria-label="Actions" /></tr></thead>
            <tbody>{list.map((m) => (
              <tr key={m.id}><td>{m.modelVersion}</td><td>{m.distanceThreshold}</td><td>{m.thresholdVersion}</td><td>{fmt(m.deployedAt)}</td>
                <td>{m.active ? <Badge value="ACTIVE" /> : "—"}</td>
                <td>{!m.active && <button className="link" onClick={() => activate(m)}>Activate</button>}</td></tr>
            ))}</tbody>
          </table>
        )}</Async>
      </Card>
    </>
  );
}

export function AdminAudit() {
  const { state, page, setPage } = usePage<AuditEvent>("/api/v1/admin/audit-events");
  return (
    <Card title="Audit log" actions={<button onClick={state.reload}>Refresh</button>}>
      <Async state={state}>{({ items, total }) => total === 0 ? <Empty>No audit events.</Empty> : (<>
        <table>
          <thead><tr><th>When</th><th>Actor</th><th>Action</th><th>Entity</th><th>Details</th></tr></thead>
          <tbody>{items.map((a) => (
            <tr key={a.id}><td>{fmt(a.createdAt)}</td><td>{a.actorId ?? "system"}</td><td>{a.action}</td>
              <td>{a.entityType} #{a.entityId}</td><td className="small mono">{a.metadata ?? ""}</td></tr>
          ))}</tbody>
        </table>
        <Pager page={page} total={total} onPage={setPage} />
      </>)}</Async>
    </Card>
  );
}
