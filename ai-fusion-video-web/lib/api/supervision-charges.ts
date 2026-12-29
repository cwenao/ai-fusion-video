import { http } from "./client";
import type { BudgetStatus } from "./supervision";
import { chargeQuery, type Bill, type receipt } from "../supervision-charges";

export interface Charge {
  id: number;
  submissionKey: string;
  targetKey: string;
  status: string;
  modality: string;
  quoteUpperBound: number;
  actualUnits: number | null;
  externalBillingId: string | null;
  providerCode: string | null;
  specKey: string | null;
  reviewedBy: number | null;
  terminalState: Bill["terminalState"] | null;
  auditNote: string | null;
  evidence: string | null;
  lateChargeExceeded: boolean;
}

export interface Review {
  order: Charge;
  price: { effectiveUnitPrice: number; sampleCount: number } | null;
  audits: { id: number; actorId: number; createdAt: string; evidence: string | null; note: string | null }[];
}

export function chargeApi(project: number) {
  const root = `/api/projects/${project}/supervision/phase2b/charges`;
  const item = (key: string) => root + "/" + encodeURIComponent(key);
  return {
    list: (status: string, target: string, beforeId?: number) =>
      http.get<never, Charge[]>(root + "?" + chargeQuery(status, target, beforeId)),
    get: (key: string) => http.get<never, Charge>(item(key)),
    review: (key: string) => http.get<never, Review>(item(key) + "/review"),
    verify: (key: string) => http.post<never, Bill>(item(key) + "/verify"),
    reconcile: (key: string, data: ReturnType<typeof receipt>) =>
      http.post<never, Charge>(item(key) + "/reconcile", data),
    budget: () => http.get<never, BudgetStatus>(`/api/supervision/projects/${project}/budget`),
  };
}
