import { useCallback, useEffect, useState } from "react";
import { api, ApiError } from "./api";

/** Load data with loading/error state and a reload function. */
export function useLoad<T>(loader: () => Promise<T>, deps: unknown[] = []) {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  // eslint-disable-next-line react-hooks/exhaustive-deps
  const load = useCallback(loader, deps);
  const reload = useCallback(() => {
    setLoading(true);
    setError(null);
    load().then(setData).catch((e) => setError(errorText(e))).finally(() => setLoading(false));
  }, [load]);
  useEffect(reload, [reload]);
  return { data, error, loading, reload };
}

export const PAGE_SIZE = 50;

/** One page of a long list. A different url, such as a new search, starts at the first page again. */
export function usePage<T>(url: string) {
  const [at, setAt] = useState({ url, page: 0 });
  const page = at.url === url ? at.page : 0;
  const state = useLoad(() => api.page<T>(url, page, PAGE_SIZE), [url, page]);
  return { state, page, setPage: (p: number) => setAt({ url, page: p }) };
}

export function errorText(e: unknown): string {
  if (e instanceof ApiError) {
    if (e.fieldErrors) return `${e.message}: ${Object.entries(e.fieldErrors).map(([k, v]) => `${k} ${v}`).join(", ")}`;
    return e.message;
  }
  // Our own checks throw a plain Error; other kinds, such as TypeError, are bugs and stay generic
  return e instanceof Error && e.constructor === Error ? e.message : "Something went wrong";
}
