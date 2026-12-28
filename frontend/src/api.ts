// Thin fetch wrapper: adds the bearer token and turns Problem Details into ApiError.
export type Role = "STUDENT" | "FACULTY" | "ADMIN";

export interface Me {
  userId: number;
  email: string;
  role: Role;
  displayName: string;
  studentId: number | null;
  studentCode: string | null;
  facultyId: number | null;
  photoUploadAllowed: boolean;
}

export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string, public fieldErrors?: Record<string, string>) {
    super(message);
  }
}

const TOKEN_KEY = "facetrack.token";
export const tokenStore = {
  get: () => sessionStorage.getItem(TOKEN_KEY),
  set: (t: string) => sessionStorage.setItem(TOKEN_KEY, t),
  clear: () => sessionStorage.removeItem(TOKEN_KEY),
};

let onUnauthorized: () => void = () => {};
export function setUnauthorizedHandler(fn: () => void) {
  onUnauthorized = fn;
}

const TIMEOUT_MS = 30_000;
const TRAINING_TIMEOUT_MS = 150_000; // the backend itself waits up to 2 minutes for a retrain

function connectionError(e: unknown) {
  return e instanceof DOMException && e.name === "TimeoutError"
    ? new ApiError(0, "TIMEOUT", "The server took too long to answer. Refresh the page to see whether it was saved before you try again")
    : new ApiError(0, "NETWORK", "Cannot reach the server");
}

async function send(method: string, url: string, body?: unknown, timeoutMs = TIMEOUT_MS): Promise<Response> {
  const headers: Record<string, string> = {};
  const token = tokenStore.get();
  if (token) headers.Authorization = `Bearer ${token}`;
  let payload: BodyInit | undefined;
  if (body instanceof FormData) payload = body;
  else if (body !== undefined) {
    headers["Content-Type"] = "application/json";
    payload = JSON.stringify(body);
  }
  let res: Response;
  try {
    res = await fetch(url, { method, headers, body: payload, signal: AbortSignal.timeout(timeoutMs) });
  } catch (e) {
    throw connectionError(e);
  }
  if (res.status === 401 && token) onUnauthorized();
  if (!res.ok) {
    let code = "HTTP_" + res.status, detail = res.statusText || "Request failed", errors;
    try {
      const p = await res.json();
      code = p.code ?? code;
      detail = p.detail ?? detail;
      errors = p.errors;
    } catch { /* non-JSON error */ }
    throw new ApiError(res.status, code, detail, errors);
  }
  return res;
}

async function request<T>(method: string, url: string, body?: unknown, timeoutMs?: number): Promise<T> {
  const res = await send(method, url, body, timeoutMs);
  const ct = res.headers.get("content-type") ?? "";
  return (ct.includes("json") ? res.json() : res.text()) as Promise<T>;
}

/** One page of a long list. */
export interface Page<T> { items: T[]; total: number }

export const api = {
  get: <T>(url: string) => request<T>("GET", url),
  async page<T>(url: string, page: number, size: number): Promise<Page<T>> {
    const res = await send("GET", `${url}${url.includes("?") ? "&" : "?"}page=${page}&size=${size}`);
    return { items: await res.json(), total: Number(res.headers.get("X-Total-Count")) };
  },
  post: <T>(url: string, body?: unknown) => request<T>("POST", url, body ?? {}),
  train: <T>(url: string) => request<T>("POST", url, {}, TRAINING_TIMEOUT_MS),
  patch: <T>(url: string, body: unknown) => request<T>("PATCH", url, body),
  del: <T>(url: string) => request<T>("DELETE", url, undefined, TRAINING_TIMEOUT_MS), // deleting face data also retrains
  upload: <T>(url: string, form: FormData) => request<T>("POST", url, form),
  async download(url: string, filename: string) {
    const res = await fetch(url, { headers: { Authorization: `Bearer ${tokenStore.get()}` } });
    if (!res.ok) throw new ApiError(res.status, "DOWNLOAD_FAILED", "Download failed");
    const a = document.createElement("a");
    a.href = URL.createObjectURL(await res.blob());
    a.download = filename;
    a.click();
    URL.revokeObjectURL(a.href);
  },
};

// ---- response types (mirror backend DTOs) ----
export type SessionStatus = "OPEN" | "CLOSED";
export interface Session {
  id: number; classSectionId: number; classLabel: string; facultyId: number; title: string | null;
  startsAt: string; endsAt: string; status: SessionStatus; acceptingAttendance: boolean; closedAt: string | null;
}
export type Decision = "MARKED" | "ALREADY_RECORDED" | "CORRECTED" | "RETRY_CAPTURE" | "MANUAL_REVIEW_REQUIRED";
export interface DecisionResponse {
  decision: Decision; reasonCode: string | null; message: string; recognitionResultId: number | null;
  attendanceRecordId: number | null; studentCode: string | null; studentName: string | null;
}
export interface RosterRow {
  studentId: number; studentCode: string; studentName: string; status: string; method: string | null; markedAt: string | null;
}
export interface ReviewItem {
  recognitionResultId: number; createdAt: string; resultStatus: string; reasonCode: string;
  signedInStudentId: number | null; signedInStudentCode: string | null; signedInStudentName: string | null;
  candidateStudentId: number | null; candidateStudentCode: string | null; candidateStudentName: string | null;
}
export interface SessionRecords {
  session: Session; roster: RosterRow[]; reviewQueue: ReviewItem[]; presentCount: number; absentCount: number; notMarkedCount: number;
}
export interface ClassSummary {
  classSectionId: number; courseCode: string; courseTitle: string; sectionName: string; academicTerm: string; activeEnrollments: number;
}
export interface EligibleSession { sessionId: number; classLabel: string; title: string | null; startsAt: string; endsAt: string; alreadyRecorded: boolean }
export interface MyAttendance {
  from: string; to: string; present: number; absent: number; pending: number;
  sessions: { sessionId: number; classLabel: string; title: string | null; startsAt: string; status: string; method: string | null; markedAt: string | null }[];
}
export interface ClassReport {
  classSectionId: number; classLabel: string; from: string; to: string; sessionsCounted: number;
  students: { studentId: number; studentCode: string; studentName: string; sessionsCounted: number; present: number; absent: number; attendanceRate: number | null; enrollmentStatus: "ACTIVE" | "DROPPED" }[];
}
export interface Student {
  id: number; studentCode: string; displayName: string; email: string; status: "ACTIVE" | "INACTIVE";
  faceSamples: number; faceDataStatus: string; faceDataReviewNeeded: boolean;
}
export interface FacultyMember { id: number; displayName: string; email: string; status: "ACTIVE" | "INACTIVE" }
export interface Course { id: number; code: string; title: string }
export interface Section { id: number; courseId: number; courseCode: string; courseTitle: string; sectionName: string; academicTerm: string; activeEnrollments: number }
export interface Enrollment { id: number; studentId: number; studentCode: string; studentName: string; classSectionId: number; status: "ACTIVE" | "DROPPED" }
export interface Assignment { id: number; facultyId: number; facultyName: string; classSectionId: number }
export interface RecognitionModel { id: number; modelVersion: string; artifactReference: string; distanceThreshold: number; thresholdVersion: string; deployedAt: string; active: boolean }
export interface ModelInUse { expectedVersion: string | null; runningVersion: string | null; inSync: boolean }
export interface AuditEvent { id: number; actorId: number | null; action: string; entityType: string; entityId: number | null; createdAt: string; metadata: string | null }

export const fmt = (iso: string | null) => (iso ? new Date(iso).toLocaleString() : "—");
