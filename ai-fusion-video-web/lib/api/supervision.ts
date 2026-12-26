import { http } from "./client";

export type GovernanceState =
  | "DRAFT"
  | "IN_REVIEW"
  | "PRECHECK_FAILED"
  | "APPROVED"
  | "LOCKED"
  | "REJECTED"
  | "DIRTY";

export interface GovernanceSnapshot {
  id: number | null;
  projectId: number;
  targetKind: string;
  targetId: number;
  state: GovernanceState;
  version: number;
  lockedBy: number | null;
  lockedAt: string | null;
  lockReason: string | null;
  dirtyReason: string | null;
  dirtySourceKind: string | null;
  dirtySourceId: number | null;
  revisionCount: number;
  consecutiveReworks: number;
  lastDefectTags: string[];
  lastReviewNote: string | null;
  lastReviewTimecode: string | null;
  updateTime: string | null;
}

export interface LeaseView {
  leaseId: number;
  targetKey: string;
  status: "ACTIVE" | "RELEASED" | "EXPIRED";
  ownedByCurrentPrincipal: boolean;
  canForceRelease: boolean;
  projectId: number;
  targetKind: string;
  targetId: number;
  holderId: string;
  dispatchId: string | null;
  purpose: string | null;
  acquiredAt: string;
  expiresAt: string;
  active: boolean;
}

export interface GateCheckResult {
  code: string;
  name: string;
  passed: boolean;
  actual: number | string;
  expected: number | string;
  blockerCount: number;
}

export interface GateBlocker {
  gateCode: string;
  severity: string;
  targetKind: string;
  targetId: string;
  field: string;
  code: string;
  message: string;
  details: Record<string, unknown>;
}

export interface GateReport {
  projectId: number;
  passed: boolean;
  evaluatedAt: string;
  metrics: Record<string, unknown>;
  gates: GateCheckResult[];
  blockers: GateBlocker[];
}

export interface MediaPrecheckSegment {
  startSec: number;
  endSec: number;
  durationSec: number;
}

export interface MediaPrecheckReport {
  id: number;
  projectId: number;
  targetKind: string;
  targetId: number;
  mediaResourceId: string | null;
  mediaUrl: string | null;
  passed: boolean;
  status: string;
  durationMs: number | null;
  width: number | null;
  height: number | null;
  fps: number | null;
  hasVideo: boolean;
  hasAudio: boolean;
  blackSegments: MediaPrecheckSegment[];
  silenceSegments: MediaPrecheckSegment[];
  keyframeTimestampsSec: number[];
  subtitleAlignment: Record<string, unknown>;
  defectCodes: string[];
  governanceState: string | null;
  createTime: string;
}

export interface DecisionView {
  id: number;
  projectId: number;
  decisionType: "MILESTONE_LOCK" | "EXCEPTION_ESCALATION";
  category: string;
  title: string;
  summary: string | null;
  status: string;
  targetKind: string | null;
  targetId: number | null;
  targetIds: number[];
  evidence: Record<string, unknown>;
  requestedBy: number | null;
  requesterRole: string | null;
  requestedBudgetUnits: number | null;
  decisionAction: string | null;
  decisionNote: string | null;
  decidedBy: number | null;
  decidedAt: string | null;
  overrideToken: string | null;
  overrideTokensByTarget?: Record<string, string>;
  version: number;
  createTime: string;
  updateTime: string;
}

export interface DefectTagInfo {
  code: string;
  label: string;
  guidance: string;
}

export interface CandidateRevision {
  eventId: number;
  revisionNo: number;
  decision: string;
  defectTags: string[];
  timecode: string | null;
  note: string | null;
  promptSnapshot: string | null;
  mediaUrl: string | null;
  precheckId: number | null;
  createTime: string;
}

export interface TargetDiffView {
  targetVersion: number;
  dependencyDigest: string;
  projectId: number;
  targetKind: string;
  targetId: number;
  title: string;
  governance: GovernanceSnapshot;
  currentPrompt: string | null;
  previousPrompt: string | null;
  promptChanged: boolean;
  currentMediaUrl: string | null;
  previousMediaUrl: string | null;
  mediaChanged: boolean;
  latestPrecheck: MediaPrecheckReport | null;
  previousPrecheck: MediaPrecheckReport | null;
  precheckMetricDelta: Record<string, unknown>;
  revisions: CandidateRevision[];
}

export interface LineageEdge {
  id: number;
  projectId: number;
  upstreamKind: string;
  upstreamId: number;
  downstreamKind: string;
  downstreamId: number;
  relationType: string;
  createTime: string;
}

export interface RerunManifestItem {
  targetKind: string;
  targetId: number;
  state: GovernanceState;
  version: number;
  defectTags: string[];
  reviewNote: string | null;
  timecode: string | null;
  dirtyReason: string | null;
  dirtySourceKind: string | null;
  dirtySourceId: number | null;
  consecutiveReworks: number;
  latestPrecheck: MediaPrecheckReport | null;
}

export interface MinimalRerunManifest {
  projectId: number;
  totalRerunTargets: number;
  countByState: Record<string, number>;
  items: RerunManifestItem[];
}

export interface AestheticMemoryRule {
  id: number;
  projectId: number;
  ruleType: "EXEMPLAR" | "DEFECT_AVOIDANCE" | "DIRECTIVE";
  title: string;
  content: string;
  defectTag: string | null;
  targetKind: string | null;
  targetId: number | null;
  mediaUrl: string | null;
  source: string;
  hitCount: number;
  active: number;
  createdBy: number | null;
  createTime: string;
  updateTime: string;
}

export interface AestheticContext {
  projectId: number;
  exemplars: AestheticMemoryRule[];
  avoidanceRules: AestheticMemoryRule[];
  directives: AestheticMemoryRule[];
  promptConstraintBlock: string;
}

export interface ComputeLedgerRow {
  id: number;
  projectId: number;
  runId: string | null;
  requestId: string | null;
  operationType: string;
  targetCount: number;
  unitsDelta: number;
  note: string | null;
  actorId: number | null;
  createTime: string;
}

export interface BudgetStatus {
  projectId: number;
  maxComputeUnits: number;
  warningThresholdPct: number;
  consumedUnits: number;
  remainingUnits: number;
  usagePct: number;
  imageUnitCost: number;
  videoUnitCost: number;
  imageRuns: number;
  videoRuns: number;
  hardStopEnabled: boolean;
  warningTriggered: boolean;
  budgetExceeded: boolean;
  version: number;
  recentLedger: ComputeLedgerRow[];
}

export interface DefectRankItem {
  tag: string;
  label: string;
  count: number;
}

export interface PipelineFunnel {
  projectId: number;
  stageTotals: Record<string, number>;
  stateDistribution: Record<string, number>;
  gateFirstPassRatePct: number;
  precheckTotal: number;
  precheckPassed: number;
  reworkDistribution: Record<string, number>;
  topDefects: DefectRankItem[];
  budget: BudgetStatus;
}

export const supervisionApi = {
  // 能力一
  listGovernanceTargets(projectId: number, params?: { targetKind?: string; state?: string }) {
    return http.get<never, GovernanceSnapshot[]>(
      `/api/supervision/projects/${projectId}/governance/targets`,
      { params },
    );
  },

  transitionTarget(
    projectId: number,
    body: {
      targetKind: string;
      targetId: number;
      expectedVersion?: number;
      targetState: GovernanceState;
      reason?: string;
      overrideToken?: string;
    },
  ) {
    return http.post<never, GovernanceSnapshot>(
      `/api/supervision/projects/${projectId}/governance/transition`,
      body,
    );
  },

  listLeases(projectId: number) {
    return http.get<never, LeaseView[]>(`/api/supervision/projects/${projectId}/leases`);
  },

  releaseLease(projectId: number, body: { leaseId: number; force: true } | { leaseToken: string; holderId: string; force?: false }) {
    return http.post<never, LeaseView>(
      `/api/supervision/projects/${projectId}/leases/release`,
      body,
    );
  },

  // 能力二
  evaluateGates(projectId: number, body?: { episodeId?: number; requireMediaReady?: boolean }) {
    return http.post<never, GateReport>(
      `/api/supervision/projects/${projectId}/gates/evaluate`,
      body ?? {},
    );
  },

  listPrechecks(projectId: number, limit = 30) {
    return http.get<never, MediaPrecheckReport[]>(
      `/api/supervision/projects/${projectId}/prechecks`,
      { params: { limit } },
    );
  },

  // 能力三
  listDecisions(projectId: number, params?: { status?: string; decisionType?: string }) {
    return http.get<never, DecisionView[]>(
      `/api/supervision/projects/${projectId}/decisions`,
      { params },
    );
  },

  submitDecision(
    projectId: number,
    body: {
      decisionType: "MILESTONE_LOCK" | "EXCEPTION_ESCALATION";
      category: string;
      title: string;
      summary?: string;
      targetKind?: string;
      targetId?: number;
      targetIds?: number[];
      requestedBudgetUnits?: number;
      enforceGateCheck?: boolean;
    },
  ) {
    return http.post<never, DecisionView>(
      `/api/supervision/projects/${projectId}/decisions`,
      body,
    );
  },

  decide(
    projectId: number,
    decisionId: number,
    body: {
      action:
        | "APPROVE_AND_LOCK"
        | "REJECT_WITH_INSTRUCTIONS"
        | "GRANT_OVERRIDE"
        | "UNLOCK"
        | "APPROVE_BUDGET_TOPUP";
      note?: string;
      defectTags?: string[];
      grantMode?: "SINGLE_USE" | "UNLOCK";
      overrideTtlMinutes?: number;
      approvedBudgetUnits?: number;
      expectedVersion?: number;
    },
  ) {
    return http.post<never, DecisionView>(
      `/api/supervision/projects/${projectId}/decisions/${decisionId}/decide`,
      body,
    );
  },

  // 能力四
  listDefectTags(projectId: number) {
    return http.get<never, DefectTagInfo[]>(
      `/api/supervision/projects/${projectId}/signoff/defect-tags`,
    );
  },

  batchSignOff(
    projectId: number,
    body: {
      approvals: {
        targetKind: string;
        targetId: number;
        targetVersion: number;
        dependencyDigest: string;
        note?: string;
      }[];
      rejections: {
        targetVersion: number;
        dependencyDigest: string;
        targetKind: string;
        targetId: number;
        defectTags: string[];
        timecode?: string;
        note?: string;
      }[];
      lockApproved: boolean;
    },
  ) {
    return http.post<never, {
      projectId: number;
      approvedTargets: GovernanceSnapshot[];
      rejectedTargets: GovernanceSnapshot[];
    }>(`/api/supervision/projects/${projectId}/signoff/batch`, body);
  },

  getTargetDiff(projectId: number, targetKind: string, targetId: number) {
    return http.get<never, TargetDiffView>(
      `/api/supervision/projects/${projectId}/signoff/diff`,
      { params: { targetKind, targetId } },
    );
  },

  syncLineage(projectId: number) {
    return http.post<never, LineageEdge[]>(`/api/supervision/projects/${projectId}/lineage/sync`);
  },

  listLineageEdges(projectId: number) {
    return http.get<never, LineageEdge[]>(`/api/supervision/projects/${projectId}/lineage/edges`);
  },

  getRerunManifest(projectId: number) {
    return http.get<never, MinimalRerunManifest>(
      `/api/supervision/projects/${projectId}/lineage/rerun-manifest`,
    );
  },

  // 能力五
  getAestheticContext(projectId: number) {
    return http.get<never, AestheticContext>(
      `/api/supervision/projects/${projectId}/aesthetic-memory/context`,
    );
  },

  listAestheticMemory(projectId: number) {
    return http.get<never, AestheticMemoryRule[]>(
      `/api/supervision/projects/${projectId}/aesthetic-memory`,
    );
  },

  createAestheticRule(
    projectId: number,
    body: {
      ruleType: "EXEMPLAR" | "DEFECT_AVOIDANCE" | "DIRECTIVE";
      title: string;
      content: string;
      defectTag?: string;
      targetKind?: string;
      targetId?: number;
      mediaUrl?: string;
    },
  ) {
    return http.post<never, AestheticMemoryRule>(
      `/api/supervision/projects/${projectId}/aesthetic-memory`,
      body,
    );
  },

  updateAestheticRule(
    projectId: number,
    ruleId: number,
    body: { title?: string; content?: string; active?: boolean },
  ) {
    return http.put<never, AestheticMemoryRule>(
      `/api/supervision/projects/${projectId}/aesthetic-memory/${ruleId}`,
      body,
    );
  },

  deleteAestheticRule(projectId: number, ruleId: number) {
    return http.delete<never, boolean>(
      `/api/supervision/projects/${projectId}/aesthetic-memory/${ruleId}`,
    );
  },

  getPipelineFunnel(projectId: number) {
    return http.get<never, PipelineFunnel>(
      `/api/supervision/projects/${projectId}/observability/funnel`,
    );
  },

  updateBudget(
    projectId: number,
    body: {
      maxComputeUnits?: number;
      warningThresholdPct?: number;
      imageUnitCost?: number;
      videoUnitCost?: number;
      hardStopEnabled?: boolean;
    },
  ) {
    return http.put<never, BudgetStatus>(
      `/api/supervision/projects/${projectId}/budget`,
      body,
    );
  },
};
