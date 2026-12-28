import type { ReactNode } from "react";
import { PAGE_SIZE } from "../hooks";

export function Loading() {
  return <p className="muted" role="status">Loading…</p>;
}

export function ErrorBox({ message, onRetry }: { message: string; onRetry?: () => void }) {
  return (
    <div className="alert error" role="alert">
      {message} {onRetry && <button className="link" onClick={onRetry}>Retry</button>}
    </div>
  );
}

export function Empty({ children }: { children: ReactNode }) {
  return <p className="muted empty">{children}</p>;
}

/** Renders loading / error / content consistently. */
export function Async<T>({ state, children }: { state: { data: T | null; error: string | null; loading: boolean; reload: () => void }; children: (d: T) => ReactNode }) {
  if (state.error) return <ErrorBox message={state.error} onRetry={state.reload} />;
  if (state.loading && state.data === null) return <Loading />;
  return state.data === null ? null : <>{children(state.data)}</>;
}

/** Shown only when a list has more than one page. */
export function Pager({ page, total, onPage }: { page: number; total: number; onPage: (page: number) => void }) {
  if (total <= PAGE_SIZE && page === 0) return null;
  const last = Math.max(Math.ceil(total / PAGE_SIZE) - 1, 0);
  return (
    <nav className="pager" aria-label="Pages">
      <button disabled={page === 0} onClick={() => onPage(Math.min(page - 1, last))}>Previous</button>
      <span className="muted small">Page {page + 1} of {last + 1} ({total} in all)</span>
      <button disabled={page >= last} onClick={() => onPage(page + 1)}>Next</button>
    </nav>
  );
}

export function Badge({ value }: { value: string }) {
  return <span className={`badge b-${value.toLowerCase()}`}>{value.replace(/_/g, " ")}</span>;
}

export function Card({ title, children, actions }: { title: string; children: ReactNode; actions?: ReactNode }) {
  return (
    <section className="card">
      <header className="card-head"><h2>{title}</h2>{actions}</header>
      {children}
    </section>
  );
}
