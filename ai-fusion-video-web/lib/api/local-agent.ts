import { http } from "./client";

export const CODEX_LOCAL_PROVIDER = "codex_cli";

export interface CodexDiscovery {
  status: "disabled" | "missing" | "login_required" | "ready";
  version: string | null;
  message: string;
}

const codexPath = "/api/ai/local-agents/codex";

export const localAgentApi = {
  discoverCodex: (signal?: AbortSignal) => http.get<never, CodexDiscovery>(codexPath, { signal }),
  addCodex: () => http.post<never, { apiConfigId: number; createdModels: number; existingModels: number }>(codexPath),
};
