import { decisionBody, type ApprovalEvidence } from "../approval-evidence";
import { http } from "./client";
import type { Overview } from "./supervision-phase5b";

export interface Timing {
  projectedCompletionAt: string | null;
  deadlineBreach: boolean | null;
  latestStartAt: Record<string, string>;
}
export interface Progress extends Timing {
  runId: number | null;
  runEpoch: number | null;
  status: string | null;
  budget: { spentActualUnits: number; reservedUnits: number; frozenCount: number };
  latestEventCursor: string;
}
export interface Target {
  targetId: number;
  targetKind: string;
  targetVersion: number | null;
}
export interface Risk {
  tier: number;
  costImpact: number;
  affectedCount: number;
  slackSeconds: number | null;
}
export interface DecisionLink extends Target {
  summary?: string;
  evidence?: Record<string, unknown>;
  risk?: Risk;
  evidenceGrade?: string;
  thumbnailUrl?: string;
  recommendedTab?: string;
  overrides?: Review["overrides"];
  title: string;
  decisionId: number | null;
  decisionVersion: number | null;
  dependencyDigest: string | null;
  sessionId: number | null;
  orcaStatus: string | null;
  requestedBudgetUnits: number | null;
}
export interface Card {
  causeGroupKey: string;
  items: DecisionLink[];
}
export interface Proof {
  targetVersion: number;
  dependencyDigest: string;
  shotNumber: string;
  lockState: string;
  lockVersion: number;
}
export interface Member extends Proof {
  targetId: number;
}
export interface Group {
  groupKey: string;
  shots: Member[];
}
export interface SignResult extends Group {
  status: "REOPENED" | "SIGNED";
  conflicts: { expected: Member | null; current: Member | null; reason: string }[];
}
export interface Review {
  groups: Group[];
  sessionIds: number[];
  triage: { green: number; amber: number; red: number; greenSigned: boolean } | null;
  overrides: (Target & { allowedAction: string; expiresAt: string; status: string })[];
}
export interface Source {
  sourceKind: string;
  sourceId: number;
  runId: number;
  runEpoch: number;
}
export interface Impact extends Timing {
  source: Source;
  affectedShots: (Proof & { shotId: number; minUnits: number; maxUnits: number })[];
  spentActualUnits: number;
  estimatedIncrementalMinUnits: number;
  estimatedIncrementalMaxUnits: number;
  representativeRequired: boolean;
  scopeDigest: string;
  maxDirectBulkReshootShots: number;
}
export interface Candidate {
  candidateId: number;
  branchLabel: string;
  videoUrl: string;
  audioUrl: string | null;
  durationMs: number;
  actualUnits: number;
  quoteUpperBound: number;
  model: string;
  dialect: string;
  evidenceGrade: string;
  qualityScore: number | null;
  characterConsistencyScore: number | null;
  motionAnatomyScore: number | null;
  width: number;
  height: number;
  hasAudio: boolean;
  promptDiff: string;
}
export interface Comparison {
  trialMode: "REAL_TRIAL" | "LOCAL_PREVIEW" | null;
  sessionId: number;
  decisionId: number | null;
  representativeShotId: number;
  targetVersion: number;
  dependencyDigest: string;
  scopeDigest: string;
  status: string;
  winnerCandidateId: number | null;
  candidates: Candidate[];
}
export interface Rule {
  id: number;
  constraintText: string;
  status: string;
  version: number;
  effectiveFromEpisode: number;
  effectiveToEpisode: number;
}
export interface Replay {
  rule: Rule;
  replayDigest: string;
  potentialFalseImpactShots: { shotId: number; shotNumber: string; lockState: string; targetVersion: number; reason: string }[];
}
export interface Snapshot {
  progress: Progress;
  cards: Card[];
  review: Review | null;
  overview: Overview;
  episode?: number;
  rules: Rule[];
}

export interface ImpactPreview {
  previewDigest: string;
  dependencyDigest: string;
  affectedShots: { shotId: number; units: number }[];
  invalidatedSignatures: string[];
  incrementalUnits: number;
  projectedCompletionAt: string | null;
}

export interface Round {
  id: number;
  attempt: number | null;
  status: string;
  timecodeStartMs: number;
  timecodeEndMs: number;
  decisionId: number | null;
  faultCode: string;
  strategy: object;
  evidenceGrade: string;
  comparison: { checks?: { previous?: string; next?: string }; beforeScore?: number; afterScore?: number };
  costUnits: number;
  cumulativeUnits: number;
}

export function directorApi(id: number) {
  const base = `/api/supervision/projects/${id}`;
  const get = <T>(path: string) => http.get<never, T>(base + path);
  const post = <T>(path: string, data: object) => http.post<never, T>(base + path, data, { timeout: 180000 });
  const decide = (decisionId: number, expectedVersion: number, action: string, proof: ApprovalEvidence, fields?: object) =>
    post<{ overrideGrantId: string | null; evidence: { snapshotDigest?: string } }>(`/decisions/${decisionId}/decide`, decisionBody(action, expectedVersion, proof, fields));
  const requestOverride = (target: Target) =>
    post<{ id: number; version: number; evidence: { targetVersion: number } }>("/decisions", {
      decisionType: "EXCEPTION_ESCALATION", category: "LOCKED_OVERRIDE",
      title: "画框微创 · 单次覆写", targetKind: target.targetKind, targetId: target.targetId,
      evidence: { allowedAction: "CANVAS_REDLINE", revision: target.targetVersion },
    });
  return {
    requestOverride,
    async snapshot(selected?: number, runId?: number, locate?: URLSearchParams): Promise<Snapshot> {
      const query = new URLSearchParams();
      if (selected) {
        query.set("episodeId", String(selected));
      }
      if (runId) {
        query.set("runId", String(runId));
      }
      for (const key of ["group", "targetKind", "targetId"]) {
        const value = locate?.get(key);
        if (value) {
          query.set(key, value);
        }
      }
      query.set("auto", String(!locate?.has("task") && !locate?.has("sessionId")));
      return get<Snapshot>(`/director/bootstrap?${query}`);
    },
    decide,
    decideSeason: (action: string, items: DecisionLink[]) =>
      post<{ id: string; status: string; differences?: Record<string, unknown> }[]>("/decisions/batch", {
        action,
        scopeIds: items.map(row => ({
          id: row.decisionId, expectedVersion: row.decisionVersion,
          targetVersion: row.targetVersion, dependencyDigest: row.dependencyDigest,
        })),
      }),
    requestFreeze: (episode: number) => post("/delivery/" + episode + "/freeze", {}),
    history: (id: number) => get<Round[]>(`/self-heal/candidates/shot:${id}/history`),
    preview: (target: Target) => post<ImpactPreview>("/overrides/preview", target),
    confirm: (target: Target, previewDigest: string) =>
      post<{ overrideGrantId: string }>("/overrides/confirm", { target, previewDigest }),
    commitScope: ({ source, scopeDigest }: Impact) => post<Impact>("/lineage/confirm-scope", { source, scopeDigest }),
    sign: (groups: Group[]) => post<SignResult[]>("/signoff/groups", { groups, lockApproved: true }),
    impact: (source: Source) => post<Impact>("/lineage/impact", source),
    trial: (data: object) => post<Comparison>("/tournaments/representative", data),
    compare: (session: number) => get<Comparison>(`/tournaments/${session}/compare`),
    approve: ({ sessionId, targetVersion, dependencyDigest, scopeDigest }: Comparison) =>
      post<Impact>("/lineage/approve-representative", {
        representativeApproved: true, sessionId, targetVersion, dependencyDigest, scopeDigest,
      }),
    draft: (data: object) => post<Replay>("/critique-rules", data),
    replay: (ruleId: number) => get<Replay>(`/critique-rules/${ruleId}`),
    change: (rule: Rule, action: "activate" | "revoke", replayDigest?: string) =>
      post<Replay>(`/critique-rules/${rule.id}/${action}`, { version: rule.version, replayDigest }),
  };
}
