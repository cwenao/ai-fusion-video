import { http } from "./client";
import type { DecisionView } from "./supervision";

export type WorkbenchStageCode =
  | "SCRIPT"
  | "ASSET_ANCHOR"
  | "SHOT_PLAN"
  | "VIDEO_PROMPT"
  | "VIDEO_SUBMIT"
  | "SURGICAL_REPAIR"
  | "MASTER_RELEASE";

export type DriftAlertLevel = "HEALTHY" | "WARN" | "CIRCUIT_TRIP";
export type BriefOptionCode = "OPTION_A_SALVAGE" | "OPTION_B_HERO_UPGRADE" | "OPTION_C_WAIVER";
export type PlatformProfile =
  | "DOUYIN_9X16"
  | "HONGGUO_9X16"
  | "KUAISHOU_9X16"
  | "BILIBILI_16X9"
  | "REELSHORT_9X16";
export type AttributionClass = "VIRAL_HOOK_PEAK" | "HIGH_HOLD" | "DROP_OFF_SPIKE" | "DRAG_ZONE";

export interface WorkbenchSessionView {
  id: number;
  projectId: number;
  runId: number | null;
  stageCode: WorkbenchStageCode;
  scopeTargetKey: string;
  holderId: string;
  leaseIds: number[];
  curatedToolNames: string[];
  gateChecklist: string[];
  tokenBudget: number;
  compressedContext: Record<string, unknown>;
  sessionStatus: "ACTIVE" | "COMMITTED" | "ABORTED";
  checkedOutAt: string;
  committedAt: string | null;
  updatedAt: string;
}

export interface WorkbenchCheckoutReceipt extends WorkbenchSessionView {
  leaseTokens: string[];
}

export interface WorldStateSnapshotView {
  id: number;
  projectId: number;
  episodeNo: number;
  boundaryType: "ENTRY" | "EXIT";
  entityKey: string;
  locationSceneCode: string | null;
  activeVariantId: number | null;
  injuryStateTag: string;
  propInventory: string[];
  relationshipTension: Record<string, number>;
  timelineMarker: string | null;
  stateHash: string;
  locked: boolean;
  updatedAt: string;
}

export interface ContinuityViolation {
  entityKey: string;
  violationCode: string;
  detail: string;
  exitValue: string | null;
  entryValue: string | null;
}

export interface ContinuityGateResult {
  projectId: number;
  fromEpisodeNo: number;
  toEpisodeNo: number;
  passed: boolean;
  checkedEntities: number;
  violations: ContinuityViolation[];
}

export interface GoldenDriftAuditView {
  id: number;
  projectId: number;
  episodeNo: number;
  baselineEpisodeNo: number;
  paletteHistogramDrift: number;
  identityFeatureDrift: number;
  personaSpeechDrift: number;
  compositeDriftScore: number;
  alertLevel: DriftAlertLevel;
  autopilotHalted: boolean;
  diagnosis: Record<string, unknown>;
  updatedAt: string;
}

export interface DeadEndMemoryView {
  id: number;
  projectId: number;
  scopeTargetKey: string;
  stageCode: WorkbenchStageCode;
  signatureHash: string;
  failedMutationSummary: string;
  rejectionCode: string;
  avoidanceDirective: string;
  hitCount: number;
  active: boolean;
  updatedAt: string;
}

export interface OptionCard {
  optionCode: BriefOptionCode;
  title: string;
  summary: string;
  strategyLevel: string;
  estimatedCreditsCost: number;
  targetModelCode: string | null;
  historicalWinRatePct: number | null;
  riskLevel: string;
  recommended: boolean;
}

export interface ExecutiveBriefView {
  id: number;
  projectId: number;
  decisionId: number;
  targetKey: string;
  headlineConflict: string;
  attemptsRootCause: string;
  visualEvidence: Record<string, unknown>;
  optionCards: OptionCard[];
  recommendedOptionCode: BriefOptionCode;
  selectedOptionCode: BriefOptionCode | null;
  resolvedBy: number | null;
  resolvedAt: string | null;
  updatedAt: string;
}

export interface ChooseOptionResult {
  brief: ExecutiveBriefView;
  decision: DecisionView;
  createdPrescriptionId: number | null;
  overrideGrantId: string | null;
  surgeryPlanId: number | null;
}

export interface MatchedTargetItem {
  targetKey: string;
  shotId: number;
  episodeId: number | null;
  episodeNumber: number | null;
  shotNumber: string | null;
  shotTier: string;
  locked: boolean;
  currentDurationSec: number;
  projectedDurationSec: number;
  estimatedCreditsCost: number;
}

export interface DirectiveView {
  previewDigest: string;
  id: number;
  projectId: number;
  directiveCode: string;
  rawDirectiveText: string;
  scopeSelector: Record<string, unknown>;
  patchActions: Record<string, unknown>;
  matchedTargets: MatchedTargetItem[];
  lockedTargetBreakCount: number;
  estimatedCreditsCost: number;
  estimatedDurationDeltaMs: number;
  status: "DRY_RUN_READY" | "EXECUTED" | "CANCELLED";
  batchOverrideGrantId: string | null;
  executedBy: number | null;
  executedAt: string | null;
  updatedAt: string;
}

export interface CoverCandidateView {
  variantIndex: number;
  mediaResourceId: string;
  timestampSec: number;
  contrastScore: number;
  label: string;
}

export interface ReleaseBundleView {
  id: number;
  projectId: number;
  episodeId: number;
  platformProfile: PlatformProfile;
  masterVideoMediaId: string;
  aspectRatioMatched: boolean;
  safeZonePassed: boolean;
  subtitleOcclusionRisk: number;
  subjectRoiOcclusionRisk: number;
  safeZonePreviewMediaId: string | null;
  coverCandidates: CoverCandidateView[];
  hookTeaserMediaId: string | null;
  complianceManifest: Record<string, unknown>;
  bundleStatus: "PRECHECKED" | "PACKAGED" | "BLOCKED";
  updatedAt: string;
}

export interface TimecodeBucket {
  startMs: number;
  endMs: number;
  retentionPct: number;
}

export interface RetentionCurveView {
  id: number;
  projectId: number;
  episodeId: number;
  platformProfile: PlatformProfile;
  sampleViews: number;
  hook3sRetentionRate: number;
  completionRate: number;
  paywallConversionRate: number;
  timecodeBuckets: TimecodeBucket[];
  updatedAt: string;
}

export interface ShotAttributionView {
  id: number;
  projectId: number;
  telemetryId: number;
  episodeId: number;
  shotId: number;
  startMs: number;
  endMs: number;
  retentionDeltaPct: number;
  attributionClass: AttributionClass;
  linkedBeatType: string | null;
  linkedRecipeId: number | null;
  recipeWeightDelta: number;
  playbookRecommendation: string | null;
  createdAt: string;
}

export interface PlaybookRecommendationView {
  projectId: number;
  episodeId: number | null;
  totalAnalyzedShots: number;
  viralHookCount: number;
  dropOffSpikeCount: number;
  dragZoneCount: number;
  recommendations: string[];
  topHooks: ShotAttributionView[];
  topDropOffs: ShotAttributionView[];
}

const base = (projectId: number) => `/api/projects/${projectId}/supervision/phase4b`;

export const supervisionPhase4bApi = {
  // 能力 4：精简工作台 / 世界状态 / 防漂移 / 死胡同记忆
  checkoutWorkbench(
    projectId: number,
    body: {
      runId?: number;
      stageCode: WorkbenchStageCode;
      scopeTargetKey: string;
      holderId: string;
      dispatchId?: string;
      episodeNo?: number;
      tokenBudget?: number;
      leaseTtlSeconds?: number;
    },
  ) {
    return http.post<never, WorkbenchCheckoutReceipt>(`${base(projectId)}/workbench/checkout`, body);
  },

  commitWorkbench(
    projectId: number,
    body: {
      sessionId: number;
      leaseTokens: string[];
      holderId: string;
      completedGateCodes?: string[];
      abort?: boolean;
      commitNote?: string;
    },
  ) {
    return http.post<never, WorkbenchSessionView>(`${base(projectId)}/workbench/commit`, body);
  },

  listWorkbenchSessions(projectId: number, holderId: string, status?: string) {
    return http.get<never, WorkbenchSessionView[]>(`${base(projectId)}/workbench/sessions`, {
      params: { holderId, status },
    });
  },

  applyWorldStateDelta(
    projectId: number,
    body: {
      episodeNo: number;
      entityKey: string;
      entryLocationSceneCode?: string;
      entryActiveVariantId?: number;
      entryInjuryStateTag?: string;
      entryProps?: string[];
      entryTimelineMarker?: string;
      variantSwitch?: number;
      injuryUpdate?: string;
      propAcquire?: string[];
      propLose?: string[];
      locationMove?: string;
      relationshipDelta?: Record<string, number>;
      timelineMarker?: string;
      lockExitSnapshot?: boolean;
    },
  ) {
    return http.post<never, WorldStateSnapshotView>(`${base(projectId)}/world-state/delta`, body);
  },

  listWorldStateSnapshots(projectId: number, episodeNo?: number) {
    return http.get<never, WorldStateSnapshotView[]>(`${base(projectId)}/world-state/snapshots`, {
      params: episodeNo ? { episodeNo } : undefined,
    });
  },

  evaluateContinuityGate(projectId: number, body: { fromEpisodeNo: number; toEpisodeNo: number }) {
    return http.post<never, ContinuityGateResult>(`${base(projectId)}/world-state/continuity-gate`, body);
  },

  evaluateGoldenDrift(
    projectId: number,
    body: {
      episodeNo: number;
      baselineEpisodeNo?: number;
      baselineMediaId?: string;
      candidateMediaId?: string;
      identityFeatureDrift?: number;
      dialogueLines?: string[];
      forbiddenPhrases?: string[];
      circuitTripThreshold?: number;
      haltAutopilotOnTrip?: boolean;
    },
  ) {
    return http.post<never, GoldenDriftAuditView>(`${base(projectId)}/golden-drift/evaluate`, body);
  },

  listGoldenDriftAudits(projectId: number) {
    return http.get<never, GoldenDriftAuditView[]>(`${base(projectId)}/golden-drift/audits`);
  },

  recordDeadEndMemory(
    projectId: number,
    body: {
      action?: "RECORD";
      scopeTargetKey: string;
      stageCode: WorkbenchStageCode;
      signatureHash?: string;
      failedMutationSummary: string;
      rejectionCode: string;
      avoidanceDirective: string;
    },
  ) {
    return http.post<never, DeadEndMemoryView>(`${base(projectId)}/dead-end/record`, body);
  },

  listDeadEndMemories(
    projectId: number,
    params?: { scopeTargetKey?: string; stageCode?: string; activeOnly?: boolean },
  ) {
    return http.get<never, DeadEndMemoryView[]>(`${base(projectId)}/dead-end/list`, { params });
  },

  // 能力 5：十秒拍板简报舱与全局导演手令
  generateOrGetBrief(projectId: number, decisionId: number, forceRegenerate = false) {
    return http.post<never, ExecutiveBriefView>(`${base(projectId)}/executive-briefs/${decisionId}`, {
      forceRegenerate,
    });
  },

  chooseBriefOption(
    projectId: number,
    decisionId: number,
    body: { selectedOptionCode: BriefOptionCode; note?: string; overrideTtlMinutes?: number },
  ) {
    return http.post<never, ChooseOptionResult>(`${base(projectId)}/executive-briefs/${decisionId}/choose`, body);
  },

  listBriefs(projectId: number) {
    return http.get<never, ExecutiveBriefView[]>(`${base(projectId)}/executive-briefs`);
  },

  dryRunDirective(
    projectId: number,
    body: {
      directiveCode?: string;
      rawDirectiveText?: string;
      scopeSelector?: {
        episodeNumbers?: number[];
        sceneKeyword?: string;
        emotionKeyword?: string;
        characterKeyword?: string;
        shotTier?: string;
        explicitShotIds?: number[];
      };
      patchActions?: {
        maxDurationSec?: number;
        appendNegativeGuard?: string;
        bgmDuckingDb?: number;
        lutPreset?: string;
        motionPreset?: string;
        setShotTier?: string;
        panelLayout?: string;
        speedlineStyle?: string;
        acousticSpacePreset?: string;
      };
    },
  ) {
    return http.post<never, DirectiveView>(`${base(projectId)}/directives/dry-run`, body);
  },

  saveDirective(projectId: number, request: { directiveCode: string; rawDirectiveText: string }, previewDigest: string) {
    return http.post<never, DirectiveView>(`${base(projectId)}/directives/drafts`, { request, previewDigest });
  },

  executeDirective(
    projectId: number,
    body: {
      directiveCode: string;
      confirmBreakLocks?: boolean;
      propagateDirty?: boolean;
      executionNote?: string;
    },
  ) {
    return http.post<never, DirectiveView>(`${base(projectId)}/directives/execute`, body);
  },

  listDirectives(projectId: number, status?: string) {
    return http.get<never, DirectiveView[]>(`${base(projectId)}/directives`, {
      params: status ? { status } : undefined,
    });
  },

  // 能力 6：多端投放安全区封装器与观众留存归因飞轮
  precheckSafeZone(
    projectId: number,
    body: { episodeId: number; platformProfile: PlatformProfile; masterVideoMediaId: string },
  ) {
    return http.post<never, ReleaseBundleView>(`${base(projectId)}/release/safe-zone-precheck`, body);
  },

  packageBundle(
    projectId: number,
    body: {
      episodeId: number;
      platformProfile: PlatformProfile;
      masterVideoMediaId: string;
      coverTitle?: string;
      coverBadgeText?: string;
      hookDurationSec?: number;
      sourceRunId?: string;
    },
  ) {
    return http.post<never, ReleaseBundleView>(`${base(projectId)}/release/bundle-package`, body);
  },

  listBundles(projectId: number, episodeId?: number) {
    return http.get<never, ReleaseBundleView[]>(`${base(projectId)}/release/bundles`, {
      params: episodeId ? { episodeId } : undefined,
    });
  },

  ingestRetention(
    projectId: number,
    body: {
      episodeId: number;
      platformProfile: PlatformProfile;
      sampleViews?: number;
      hook3sRetentionRate?: number;
      completionRate?: number;
      paywallConversionRate?: number;
      timecodeBuckets: TimecodeBucket[];
    },
  ) {
    return http.post<never, RetentionCurveView>(`${base(projectId)}/retention/telemetry`, body);
  },

  listRetention(projectId: number, episodeId?: number) {
    return http.get<never, RetentionCurveView[]>(`${base(projectId)}/retention/telemetry`, {
      params: episodeId ? { episodeId } : undefined,
    });
  },

  analyzeRetention(
    projectId: number,
    body: {
      telemetryId?: number;
      episodeId?: number;
      platformProfile?: PlatformProfile;
      shotRecipeBindings?: Record<number, number>;
      writeBackRecipeWeights?: boolean;
    },
  ) {
    return http.post<never, ShotAttributionView[]>(`${base(projectId)}/retention/analyze`, body);
  },

  getRetentionPlaybook(projectId: number, episodeId?: number) {
    return http.get<never, PlaybookRecommendationView>(`${base(projectId)}/retention/playbook`, {
      params: episodeId ? { episodeId } : undefined,
    });
  },
};
