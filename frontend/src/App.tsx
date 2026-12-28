import { BrowserRouter, Navigate, Route, Routes } from "react-router-dom";
import { AuthProvider, useAuth } from "./auth";
import { Layout } from "./components/Layout";
import { Loading } from "./components/Ui";
import { Account } from "./pages/Account";
import { AdminAudit, AdminClasses, AdminFaculty, AdminModels, AdminStudents } from "./pages/Admin";
import { ClassReport } from "./pages/ClassReport";
import { FaceEnrollment } from "./pages/FaceEnrollment";
import { FacultyClasses } from "./pages/FacultyClasses";
import { Login } from "./pages/Login";
import { MyAttendance } from "./pages/MyAttendance";
import { SessionDetail } from "./pages/SessionDetail";
import { Sessions } from "./pages/Sessions";
import { StudentHome } from "./pages/StudentHome";

// Role-aware routing is a UX convenience only; the backend enforces every permission.
function RoleRoutes() {
  const { me, loading } = useAuth();
  if (loading) return <Loading />;
  if (!me) return <Login />;
  return (
    <Routes>
      <Route element={<Layout />}>
        {me.role === "STUDENT" && <>
          <Route index element={<StudentHome />} />
          <Route path="my-attendance" element={<MyAttendance />} />
        </>}
        {me.role === "FACULTY" && <>
          <Route index element={<FacultyClasses />} />
        </>}
        {me.role === "ADMIN" && <>
          <Route index element={<AdminStudents />} />
          <Route path="admin/students/:id/face" element={<FaceEnrollment />} />
          <Route path="admin/faculty" element={<AdminFaculty />} />
          <Route path="admin/classes" element={<AdminClasses />} />
          <Route path="admin/models" element={<AdminModels />} />
          <Route path="admin/audit" element={<AdminAudit />} />
        </>}
        {me.role !== "STUDENT" && <>
          <Route path="sessions" element={<Sessions />} />
          <Route path="sessions/:id" element={<SessionDetail />} />
          <Route path="classes/:id/report" element={<ClassReport />} />
        </>}
        <Route path="account" element={<Account />} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Route>
    </Routes>
  );
}

export default function App() {
  return (
    <AuthProvider>
      <BrowserRouter><RoleRoutes /></BrowserRouter>
    </AuthProvider>
  );
}
