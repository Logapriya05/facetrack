import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from "react";
import { api, setUnauthorizedHandler, tokenStore, type Me } from "./api";

interface AuthState {
  me: Me | null;
  loading: boolean;
  login: (email: string, password: string) => Promise<void>;
  changePassword: (currentPassword: string, newPassword: string) => Promise<void>;
  logout: () => void;
}

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [me, setMe] = useState<Me | null>(null);
  const [loading, setLoading] = useState(true);

  const logout = useCallback(() => {
    tokenStore.clear();
    setMe(null);
  }, []);

  useEffect(() => {
    setUnauthorizedHandler(logout);
    if (!tokenStore.get()) {
      setLoading(false);
      return;
    }
    api.get<Me>("/api/v1/auth/me").then(setMe).catch(logout).finally(() => setLoading(false));
  }, [logout]);

  const login = async (email: string, password: string) => {
    const res = await api.post<{ accessToken: string; user: Me }>("/api/v1/auth/login", { email, password });
    tokenStore.set(res.accessToken);
    setMe(res.user);
  };

  const changePassword = async (currentPassword: string, newPassword: string) => {
    const res = await api.post<{ accessToken: string }>("/api/v1/auth/password", { currentPassword, newPassword });
    tokenStore.set(res.accessToken); // the old token stopped working
  };

  return <AuthContext.Provider value={{ me, loading, login, changePassword, logout }}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error("useAuth outside AuthProvider");
  return ctx;
}
