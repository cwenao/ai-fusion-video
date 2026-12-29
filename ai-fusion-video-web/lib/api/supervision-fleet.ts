import { http } from "./client";
import type { DecisionLink, Risk } from "./supervision-director";

export interface Pool {
  maxUnits: number | null;
  consumedUnits: number;
  stopped: boolean;
}
export interface Production {
  projectId: number;
  name: string;
  budget: Pool;
  slackSeconds: number | null;
  status: string | null;
}
export interface Fleet {
  globalBudget: Pool | null;
  projects: Production[];
  groups: { causeGroupKey: string; count: number; risk: Risk;
    items: { projectId: number; projectName: string; decision: DecisionLink; deepLink: string }[] }[];
}
export interface Binding {
  externalId: string;
  roleCode: "MANAGER" | "COMPLIANCE";
  userId: number;
  enabled: boolean;
}
export interface Configuration {
  targetUrl: string | null;
  enabled: boolean;
  secretConfigured: boolean;
  bindings: Binding[];
}

export const fleetApi = {
  overview: () => http.get<never, Fleet>("/api/supervision/fleet/overview"),
  budget: (maxUnits: number) => http.put("/api/supervision/fleet/budget", { maxUnits }),
};

export function externalApi(projectId: number) {
  const root = `/api/supervision/projects/${projectId}/external-approvals`;
  return {
    read: () => http.get<never, Configuration>(root + "/channel"),
    save: (targetUrl: string, enabled: boolean, secretKey?: string) =>
      http.put(root + "/channel", { targetUrl, enabled, secretKey }),
    bind: (binding: Binding) => http.put(root + "/bindings", binding),
    probe: () => http.post<never, boolean>(root + "/channel/test"),
    clear: () => http.post(root + "/channel/clear"),
  };
}
