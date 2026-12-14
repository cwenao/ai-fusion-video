import { http } from "./client";

export const CODEX_LOCAL_PROVIDER = "codex_cli";

export interface CodexDiscovery {
  status: "disabled" | "missing" | "login_required" | "ready";
  version: string | null;
  message: string;
}

export interface CodexDeviceCode {
  loginId: string;
  verificationUrl: string;
  userCode: string;
}

export interface CodexLoginStatus {
  status: "pending" | "ready" | "failed" | "expired" | "canceled";
}

const codexPath = "/api/ai/local-agents/codex";
const loginPath = `${codexPath}/login`;

export const localAgentApi = {
  discoverCodex: (signal?: AbortSignal) => http.get<never, CodexDiscovery>(codexPath, { signal }),
  startLogin: () => http.post<never, CodexDeviceCode>(loginPath),
  loginStatus: (id: string, signal: AbortSignal) =>
    http.get<never, CodexLoginStatus>(`${loginPath}/${encodeURIComponent(id)}`, { signal }),
  cancelLogin: (id: string) => http.delete<never, CodexLoginStatus>(`${loginPath}/${encodeURIComponent(id)}`),
  logout: () => http.post<never, CodexDiscovery>(`${codexPath}/logout`),
  addCodex: () => http.post<never, { apiConfigId: number; createdModels: number; existingModels: number }>(codexPath),
};
