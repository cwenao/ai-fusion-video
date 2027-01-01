import { http } from "./client";
import type { Box, Defect, RedPreview, Triage } from "./supervision-phase5b";
import { supervisionApi, type DecisionView } from "./supervision";
import { inboxProof } from "../approval-evidence";

export type Track = "SOLO_CREATOR" | "ENTERPRISE_COMPLIANCE";
export type Ruling = "VETO" | "CLEAR";
export interface Compliance {
  complianceTrack: Track;
  autoEscalated: boolean;
  escalation: { timestamp: string; source: string; matchedTerms: string[]; evidenceDigest: string } | null;
  csoVetoActive: boolean;
  csoStatus: "VETO" | "NOT_REQUIRED" | "CLEAR" | "PENDING" | "STALE";
  targetVersion: number;
  dependencyDigest: string;
  boundDecision: { decision: Ruling; targetVersion: number; dependencyDigest: string } | null;
  reviewer: number | null;
  requiredGates: string[];
  contentDigest: string;
  rulePackMissing: boolean;
}
export interface Modality {
  cloudVideoShots: number;
  bTier25dShots: number;
  unverifiedShots: number;
  cloudVideoSeconds: number;
  bTier25dSeconds: number;
  cloudVideoRatio: number | null;
  bTier25dRatio: number | null;
}
export interface Wallet {
  episodeNumber: number;
  allocated: number;
  spent: number;
  remaining: number;
  settled: number;
  accrued: number;
}
interface Billing {
  watermark: { SETTLED: number; ACCRUED_PENDING_RECONCILE: number };
  wallets: Wallet[];
  allocated: number;
  spent: number;
  remaining: number;
  projectLimit: number | null;
  unbucketedSpent: number | null;
  conserved: boolean;
}
export interface Episode {
  episodeId: number;
  episodeNumber: number;
  title: string;
  batchId: number | null;
  stages: { phase: string; status: string }[];
  phase: string;
  completed: number;
  total: number;
  wallet: Wallet | null;
  modality: Modality;
}
export interface Pulse {
  episodes: Episode[];
  billing: Billing;
  hourlyBurn: {
    projectUnits: number;
    projectLimit: number | null;
    globalLimit: number | null;
    tripped: boolean;
  };
  modality: Modality;
  compliance: Compliance;
}
export interface Finding {
  episodeId: number;
  shotId: number | null;
  version: number | null;
  severity: "HARD_RED" | "SOFT_YELLOW";
  category: string;
  status: string;
  mediaId: string | null;
  previewId: number | null;
  startMs: number | null;
  endMs: number | null;
}
export type Target = { episodeId: number; shotId: number; version: number | null };
export interface Sample extends Target {
  firstFrame: string | null;
  lastFrame: string | null;
  renderedMediaId: string | null;
  contactSheet: string | null;
  renderedFrame: string | null;
  consistencyScore: number | null;
  warnings: string[];
  previewId: number | null;
}
export interface Cast {
  assetId: number;
  name: string;
  itemId: number;
  reference: string | null;
  front: string | null;
  side: string | null;
  back: string | null;
  samples: Sample[];
}
interface Timing {
  wallClockMs: number | null;
  activeMs: number | null;
  activeWithinLimit: boolean;
  wallWithinLimit: boolean;
}
export interface EpisodeAudit {
  episodeId: number;
  timing: Timing;
  review: {
    status: "MISSING" | "STALE" | "QC_FAILED" | "PENDING" | "VERIFIED";
    jobId: number | null;
    mediaId: string | null;
    durationMs: number | null;
    qcPassed: boolean;
    digest: string | null;
    reviewer: number | null;
    signedAt: string | null;
  };
}
export interface Audit {
  episodes: EpisodeAudit[];
  timing: Timing;
  externalMcpCalls: number;
  mcpWithinLimit: boolean;
  reviewed: number;
  allTenReviewed: boolean;
  modality: Modality;
  billing: Billing;
  chain: {
    id: number;
    projectId: number;
    subjectId: number;
    operation: string;
    actorId: number;
    version: number;
    createdAt: string;
  }[];
}
export type Action = "ACTIVE_START" | "ACTIVE_STOP" | "BLIND_START" | "BLIND_SIGN" | "BLIND_ABORT";
export interface Draft {
  sourceKind: "CANVAS_REDLINE";
  sourceId: number;
  constraintText: string;
  positiveExamples: string[];
  negativeExamples: string[];
  characterIds: number[];
  sceneIds: number[];
  effectiveFromEpisode: number;
  effectiveToEpisode: number;
}
export interface RuleView {
  rule: { id: number; status: string; version: number };
  blastRadius: {
    affectedUnfrozenEpisodeIds: number[];
    affectedShotCount: number;
    estimatedIncrementalUnits: number;
    protectedFrozenEpisodeIds: number[];
    blastRadiusDigest: string;
    confirmationRequired: boolean;
  };
  replayDigest: string;
  potentialFalseImpactShots: {
    shotId: number;
    shotNumber: string;
    lockState: string;
    targetVersion: number;
    reason: string;
  }[];
}
export interface BatchResult {
  id: string;
  status: string;
  decisionId?: string;
  version?: number;
  differences?: Record<string, unknown>;
  code?: number;
}
export interface Evidence {
  callback: string;
  ticket: { deliverySnapshotId: number; snapshotDigest: string };
}
export function cockpitApi(project: number) {
  const base = `/api/supervision/projects/${project}/cockpit`;
  function post<T>(path: string, body: unknown) {
    return http.post<never, T>(base + path, body, { timeout: 600000 });
  }
  return {
    pulse: (signal: AbortSignal) => http.get<never, Pulse>(base + "/pulse", { signal }),
    exceptions: (signal: AbortSignal) => http.get<never, Finding[]>(base + "/exceptions", { signal }),
    wall: (signal: AbortSignal) => http.get<never, Cast[]>(base + "/cast-wall", { signal }),
    audit: (signal: AbortSignal) => http.get<never, Audit>(base + "/audit", { signal }),
    compliance: (signal: AbortSignal) => http.get<never, Compliance>(base + "/compliance", { signal }),
    pending: () => supervisionApi.listDecisions(project, { status: "PENDING" }),
    track: (track: Track) => http.put<never, Compliance>(base + "/compliance", { track }),
    rule: (decision: Ruling, { targetVersion, dependencyDigest }: Compliance) =>
      post<Compliance>("/compliance/biofood-cso", { decision, targetVersion, dependencyDigest }),
    preview: (episodeId: number) => post<Triage>("/repairs/preview", { episodeId }),
    redline: (episodeId: number, previewId: number, frameTimeMs: number, box: Box, defect: Defect) =>
      post<RedPreview>("/repairs/redline", { episodeId, previewId, frameTimeMs, box, defect }),
    submit: ({ episodeId, revision }: Triage, previewId: number) =>
      post<Triage>("/repairs/submit", {
        episodeId,
        revision,
        decision: "AUTHORIZE_PAID_L15",
        previewId,
        humanAction: true,
      }),
    dryRun: (draft: Draft) => post<RuleView>("/rules/dry-run", draft),
    promote: (draft: Draft, blastRadiusDigest: string) =>
      post<RuleView>("/rules/promote", { draft, blastRadiusDigest, confirmBlastRadius: true }),
    batch: (decisions: DecisionView[], freezeDelivery: boolean) => {
      const scopeIds = decisions.map(({ id, version, evidence }) => ({
        id,
        expectedVersion: version,
        ...inboxProof(evidence),
      }));
      return post<BatchResult[]>("/decisions", {
        action: freezeDelivery ? "freezeDelivery" : "APPROVE_AND_LOCK",
        scopeIds,
      });
    },
    event: ({ episodeId, review }: EpisodeAudit, action: Action) =>
      post<boolean>(
        `/episodes/${episodeId}/events`,
        action.startsWith("BLIND_")
          ? { action, jobId: review.jobId, digest: review.digest, playbackRate: 1.0 }
          : { action },
      ),
    exportEvidence: (input: Evidence) => post<unknown>("/orca/evidence/v1", input),
  };
}
export type CockpitApi = ReturnType<typeof cockpitApi>;
