import { Link, NavLink, Outlet } from "react-router-dom";
import logoMark from "../assets/logo-mark.webp";
import { useAuth } from "../auth";
import { DemoBanner, PUBLIC_DEMO } from "./PublicDemo";

const NAV = {
  STUDENT: [["/", "Check in"], ["/my-attendance", "My attendance"]],
  FACULTY: [["/", "My classes"], ["/sessions", "Sessions"]],
  ADMIN: [["/", "Students"], ["/admin/faculty", "Faculty"], ["/admin/classes", "Courses & classes"],
          ["/sessions", "Sessions"], ["/admin/models", "Recognition models"], ["/admin/audit", "Audit log"]],
} as const;

export function Layout() {
  const { me, logout } = useAuth();
  if (!me) return null;
  return (
    <div className="app">
      <header className="topbar">
        <Link to="/" className="brand" aria-label="FaceTrack home">
          <img src={logoMark} alt="" width="44" height="44" />
          <span>Face<b>Track</b></span>
        </Link>
        <nav>
          {NAV[me.role].map(([to, label]) => (
            <NavLink key={to} to={to} end>{label}</NavLink>
          ))}
        </nav>
        <span className="who">{me.displayName} · {me.role.toLowerCase()}</span>
        {!PUBLIC_DEMO && <Link to="/account">Password</Link>}
        <button className="link" onClick={logout}>Sign out</button>
      </header>
      {PUBLIC_DEMO && <DemoBanner />}
      <main><Outlet /></main>
    </div>
  );
}
