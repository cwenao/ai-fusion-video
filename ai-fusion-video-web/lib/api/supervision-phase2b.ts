import { http } from "./client";

export type TournamentAnchorType =
  | "CHARACTER_LOOKDEV"
  | "SCENE_KEY_VISUAL"
  | "ACTION_STORYBOARD"
  | "VIDEO_PROMPT_VARIANT";

export type RepairLevel =
  | "L1_TIMELINE_AUDIO_TRIM"
  | "L2_ANCHORED_CONTROLLED_REGEN"
  | "L3_UPSTREAM_LINEAGE_DIRTY";

export type Phase2bEventType =
  | "EXTERNAL_DELIVERY_STATUS_CHANGED"
  | "EXTERNAL_DELIVERY_ESCALATED"
  | "RUN_STAGE_UPDATED"
  | "REVIEW_REQUESTED"
  | "GENERATION_COMPLETED"
  | "CRITIC_SELF_HEAL_REQUIRED"
  | "DECISION_RESOLVED"
  | "TOURNAMENT_RESOLVED"
  | "REPAIR_PRESCRIPTION_ISSUED"
  | "LINEAGE_DIRTY_PROPAGATED";

export interface BudgetPoolStatus {
  projectId: number;
  explorationQuota: number;
  explorationConsumed: number;
  explorationRemaining: number;
  explorationUsagePct: number;
  productionQuota: number;
  productionConsumed: number;
  productionRemaining: number;
  productionUsagePct: number;
  hardStopEnabled: boolean;
  totalMaxComputeUnits: number;
  totalConsumedUnits: number;
  version: number;
}

export interface AbsorbedTrait {
  sourceCandidateId: number;
  dimension: string;
  traitNote?: string;
}

export interface TournamentCandidateView {
  id: number;
  sessionId: number;
  projectId: number;
  branchLabel: string;
  strategyTags: string[];
  compositionFraming: string | null;
  cameraMotion: string | null;
  durationBeatPlan: Record<string, unknown>;
  promptText: string | null;
  seedValue: string | null;
  params: Record<string, unknown>;
  mediaResourceId: string | null;
  mediaUrl: string | null;
  computeUnitsCost: number;
  qualityScore: number | null;
  status: string;
  createTime: string;
}

export interface TournamentSessionView {
  id: number;
  projectId: number;
  targetKind: string;
  targetId: number;
  anchorType: TournamentAnchorType;
  title: string;
  brief: string | null;
  maxCandidates: number;
  status: string;
  winnerCandidateId: number | null;
  absorbedTraits: AbsorbedTrait[];
  mergedConstraintSummary: string | null;
  aestheticMemoryId: number | null;
  resolvedAt: string | null;
  version: number;
  createTime: string;
  candidates: TournamentCandidateView[];
}

export interface RegionBox {
  x: number;
  y: number;
  width: number;
  height: number;
}

export interface RepairPrescriptionView {
  id: number;
  projectId: number;
  annotationId: number;
  targetKind: string;
  targetId: number;
  frameTimestampMs: number | null;
  regionBox: RegionBox | null;
  directorComment: string;
  defectTags: string[];
  repairLevel: RepairLevel;
  status: string;
  intentSummary: string;
  timelinePatch: Record<string, unknown> | null;
  lockContract: Record<string, unknown> | null;
  lineageImpact: Record<string, unknown> | null;
  estimatedComputeUnits: number;
  acknowledgedBy: number | null;
  acknowledgedAt: string | null;
  ackNote: string | null;
  createTime: string;
  updateTime: string;
}

export interface ProductionStageStateView {
  id: number;
  stageOrder: number;
  stageCode: string;
  stageName: string;
  status: string;
  revisionRound: number;
  maxRevisionRounds: number;
  lastReviewerSessionId: string | null;
  lastDecisionId: number | null;
  lastNote: string | null;
  startedAt: string | null;
  completedAt: string | null;
  version: number;
}

export interface ProductionRunView {
  id: number;
  projectId: number;
  runCode: string;
  episodeRange: string | null;
  directorAgentId: string | null;
  reviewerSessionId: string | null;
  reviewerBoundAt: string | null;
  currentStageCode: string;
  status: string;
  version: number;
  createTime: string;
  updateTime: string;
  stages: ProductionStageStateView[];
}

export interface EventSubscriptionView {
  id: number;
  projectId: number;
  subscriberName: string;
  targetUrl: string;
  secretKey?: string | null;
  hasSecretKey: boolean;
  eventTypes: Phase2bEventType[];
  active: boolean;
  timeoutMs: number;
  maxRetries: number;
  createTime: string;
  updateTime: string;
}

export interface OutboxEventView {
  id: number;
  projectId: number;
  runId: number | null;
  eventType: Phase2bEventType;
  aggregateKind: string;
  aggregateId: number | null;
  payload: Record<string, unknown>;
  status: string;
  attemptCount: number;
  maxAttempts: number;
  nextAttemptAt: string;
  lastError: string | null;
  createTime: string;
}

export interface PullEventsResult {
  projectId: number;
  consumerId: string | null;
  acknowledgedCursor: number;
  nextCursor: number;
  hasMore: boolean;
  events: OutboxEventView[];
}

export interface EventDeliveryLogView {
  id: number;
  eventId: number;
  subscriptionId: number;
  projectId: number;
  deliveryId: string;
  targetUrl: string;
  attemptNo: number;
  status: string;
  httpStatus: number | null;
  responseSnippet: string | null;
  errorMessage: string | null;
  durationMs: number;
  createTime: string;
}

export interface TrajectoryStepView {
  id: number;
  projectId: number;
  episodeNumber: number | null;
  targetKind: string;
  targetId: number;
  versionNo: number;
  durationSec: number | null;
  actionBeatCount: number | null;
  promptDimensions: Record<string, unknown>;
  promptText: string | null;
  promptDiffSummary: string | null;
  refMediaIds: string[];
  modelCode: string | null;
  modelParams: Record<string, unknown>;
  precheckScore: number | null;
  gateScore: number | null;
  repairLevel: "INITIAL" | "L1" | "L2" | "L3";
  computeUnitsCost: number;
  verdictStatus: string;
  recipeId: number | null;
  createTime: string;
}

export interface DimensionDelta {
  dimension: string;
  previousValue: unknown;
  currentValue: unknown;
}

export interface StepTransitionDiff {
  fromVersion: number;
  toVersion: number;
  durationDeltaSec: number | null;
  actionBeatDelta: number | null;
  changedPromptDimensions: DimensionDelta[];
  promptTextChanged: boolean;
  refMediaChanged: boolean;
  modelParamsChanged: boolean;
  precheckScoreDelta: number | null;
  gateScoreDelta: number | null;
  repairLevel: string;
  stepComputeCost: number;
  verdictStatus: string;
  summary: string;
}

export interface TargetTrajectoryDiffView {
  projectId: number;
  targetKind: string;
  targetId: number;
  totalVersions: number;
  totalComputeUnitsCost: number;
  latestVerdictStatus: string;
  stuckDiagnosis: string;
  steps: TrajectoryStepView[];
  transitions: StepTransitionDiff[];
}

export interface ShotRecipeView {
  id: number;
  projectId: number;
  scope: "PROJECT" | "GLOBAL";
  title: string;
  genreStyleTag: string;
  sceneCategory: string;
  framingScale: string;
  cameraMotion: string;
  optimalDurationMinSec: number;
  optimalDurationMaxSec: number;
  continuityLinkMode: string | null;
  promptSlotSkeleton: Record<string, unknown>;
  refBindingPattern: string[];
  negativeGuardTerms: string[];
  modelParams: Record<string, unknown>;
  sourceTargetKind: string | null;
  sourceTargetId: number | null;
  sourceStepId: number | null;
  reuseCount: number;
  approvedCount: number;
  rejectedCount: number;
  winRateScore: number;
  matchScore: number;
  active: boolean;
  createTime: string;
  updateTime: string;
}

export interface EpisodeFlywheelPoint {
  episodeNumber: number;
  totalTargets: number;
  approvedTargets: number;
  oneShotApprovedTargets: number;
  oneShotApprovalRatePct: number;
  totalComputeUnits: number;
  avgCostPerApprovedShot: number;
}

export interface FlywheelMetricsView {
  projectId: number;
  activeRecipeCount: number;
  overallOneShotApprovalRatePct: number;
  avgCostPerApprovedShot: number;
  repairLevelDistribution: Record<string, number>;
  repairLevelRatioPct: Record<string, number>;
  episodeTrend: EpisodeFlywheelPoint[];
  topRecipes: ShotRecipeView[];
}

const base = (projectId: number) => `/api/projects/${projectId}/supervision/phase2b`;

export const supervisionPhase2bApi = {
  // 2B-1: 双预算池与多变体赛马
  getBudgetPools(projectId: number) {
    return http.get<never, BudgetPoolStatus>(`${base(projectId)}/budget-pools`);
  },

  updateBudgetPools(
    projectId: number,
    body: { explorationQuota?: number; productionQuota?: number; hardStopEnabled?: boolean },
  ) {
    return http.put<never, BudgetPoolStatus>(`${base(projectId)}/budget-pools`, body);
  },

  listTournaments(projectId: number, status?: string) {
    return http.get<never, TournamentSessionView[]>(`${base(projectId)}/tournaments`, {
      params: status && status !== "ALL" ? { status } : undefined,
    });
  },

  createTournament(
    projectId: number,
    body: {
      targetKind: string;
      targetId: number;
      anchorType: TournamentAnchorType;
      title: string;
      brief?: string;
      maxCandidates?: number;
    },
  ) {
    return http.post<never, TournamentSessionView>(`${base(projectId)}/tournaments`, body);
  },

  submitTournamentCandidate(
    projectId: number,
    sessionId: number,
    body: {
      branchLabel?: string;
      strategyTags?: string[];
      compositionFraming?: string;
      cameraMotion?: string;
      durationBeatPlan?: Record<string, unknown>;
      promptText?: string;
      seedValue?: string;
      params?: Record<string, unknown>;
      mediaResourceId?: string;
      mediaUrl?: string;
      computeUnitsCost?: number;
      qualityScore?: number;
    },
  ) {
    return http.post<never, TournamentCandidateView>(
      `${base(projectId)}/tournaments/${sessionId}/candidates`,
      body,
    );
  },

  resolveTournament(
    projectId: number,
    sessionId: number,
    body: {
      winnerCandidateId: number;
      absorbedTraits?: AbsorbedTrait[];
      directorNote?: string;
    },
  ) {
    return http.post<never, TournamentSessionView>(
      `${base(projectId)}/tournaments/${sessionId}/resolve`,
      body,
    );
  },

  // 2B-1: 帧级时空锚点批注与 L1/L2/L3 微创返修
  annotateAndCompileRepair(
    projectId: number,
    body: {
      targetKind: string;
      targetId: number;
      frameTimestampMs?: number;
      regionBox?: RegionBox;
      directorComment: string;
      defectTags?: string[];
      mediaResourceId?: string;
      preferredLevel?: RepairLevel;
      lockedSeed?: string;
      firstFrameAnchorMediaId?: string;
      lastFrameAnchorMediaId?: string;
      upstreamSourceKind?: string;
      upstreamSourceId?: number;
      autoApplyL1ToTimeline?: boolean;
      timelineManifestId?: number;
    },
  ) {
    return http.post<never, RepairPrescriptionView>(
      `${base(projectId)}/repair/annotate-and-compile`,
      body,
    );
  },

  listRepairPrescriptions(
    projectId: number,
    params?: { targetKind?: string; targetId?: number; status?: string },
  ) {
    return http.get<never, RepairPrescriptionView[]>(`${base(projectId)}/repair/prescriptions`, {
      params,
    });
  },

  ackRepairPrescription(
    projectId: number,
    prescriptionId: number,
    body?: { status?: "ACKNOWLEDGED" | "APPLIED" | "CANCELLED"; ackNote?: string },
  ) {
    return http.post<never, RepairPrescriptionView>(
      `${base(projectId)}/repair/prescriptions/${prescriptionId}/ack`,
      body ?? { status: "ACKNOWLEDGED" },
    );
  },

  applyL1PrescriptionToTimeline(
    projectId: number,
    prescriptionId: number,
    body?: { manifestId?: number },
  ) {
    return http.post<never, RepairPrescriptionView>(
      `${base(projectId)}/repair/prescriptions/${prescriptionId}/apply-timeline`,
      body ?? {},
    );
  },

  // 2B-2: Production Run 与 Event Outbox
  listRuns(projectId: number) {
    return http.get<never, ProductionRunView[]>(`${base(projectId)}/runs`);
  },

  createOrGetRun(
    projectId: number,
    body: {
      runCode: string;
      episodeRange?: string;
      directorAgentId?: string;
      reviewerSessionId?: string;
    },
  ) {
    return http.post<never, ProductionRunView>(`${base(projectId)}/runs`, body);
  },

  bindReviewer(
    projectId: number,
    runId: number,
    body: { reviewerSessionId: string; forceRebind?: boolean; reason?: string },
  ) {
    return http.post<never, ProductionRunView>(`${base(projectId)}/runs/${runId}/bind-reviewer`, body);
  },

  advanceRunStage(
    projectId: number,
    runId: number,
    body: {
      stageCode: string;
      action: "START" | "SUBMIT_REVIEW" | "APPROVE" | "REQUEST_REVISION" | "FORCE_RELEASE";
      reviewerSessionId?: string;
      note?: string;
    },
  ) {
    return http.post<never, ProductionRunView>(`${base(projectId)}/runs/${runId}/advance-stage`, body);
  },

  listEventSubscriptions(projectId: number) {
    return http.get<never, EventSubscriptionView[]>(`${base(projectId)}/events/subscriptions`);
  },

  upsertEventSubscription(
    projectId: number,
    body: {
      subscriberName: string;
      targetUrl: string;
      secretKey?: string;
      eventTypes?: Phase2bEventType[];
      active?: boolean;
      timeoutMs?: number;
      maxRetries?: number;
    },
  ) {
    return http.post<never, EventSubscriptionView>(`${base(projectId)}/events/subscriptions`, body);
  },

  pullOutboxEvents(
    projectId: number,
    params?: {
      afterEventId?: number;
      eventTypes?: Phase2bEventType[];
      runId?: number;
      consumerId?: string;
      limit?: number;
    },
  ) {
    return http.get<never, PullEventsResult>(`${base(projectId)}/events/outbox`, { params });
  },

  listDeliveryLogs(projectId: number, limit = 50) {
    return http.get<never, EventDeliveryLogView[]>(`${base(projectId)}/events/deliveries`, {
      params: { limit },
    });
  },

  replayOutboxEvent(projectId: number, eventId: number) {
    return http.post<never, OutboxEventView>(`${base(projectId)}/events/outbox/${eventId}/replay`);
  },

  dispatchOutboxEvents(projectId: number, batchSize = 20) {
    return http.post<never, {
      claimedCount: number;
      deliveredCount: number;
      retriedCount: number;
      deadLetterCount: number;
    }>(`${base(projectId)}/events/dispatch`, null, { params: { batchSize } });
  },

  // 2B-3: 创作轨迹透视与镜头配方飞轮
  recordTrajectoryStep(
    projectId: number,
    body: {
      episodeNumber?: number;
      targetKind: string;
      targetId: number;
      durationSec?: number;
      actionBeatCount?: number;
      promptDimensions?: Record<string, unknown>;
      promptText?: string;
      refMediaIds?: string[];
      modelCode?: string;
      modelParams?: Record<string, unknown>;
      precheckScore?: number;
      gateScore?: number;
      repairLevel?: "INITIAL" | "L1" | "L2" | "L3";
      computeUnitsCost?: number;
      verdictStatus?: string;
      recipeId?: number;
    },
  ) {
    return http.post<never, TrajectoryStepView>(`${base(projectId)}/trajectory/steps`, body);
  },

  getTrajectoryDiff(projectId: number, targetKind: string, targetId: number) {
    return http.get<never, TargetTrajectoryDiffView>(`${base(projectId)}/trajectory/diff`, {
      params: { targetKind, targetId },
    });
  },

  listRecentTrajectory(projectId: number, limit = 40) {
    return http.get<never, TrajectoryStepView[]>(`${base(projectId)}/trajectory/recent`, {
      params: { limit },
    });
  },

  distillShotRecipe(
    projectId: number,
    body: {
      scope?: "PROJECT" | "GLOBAL";
      title: string;
      genreStyleTag: string;
      sceneCategory: string;
      framingScale: string;
      cameraMotion: string;
      optimalDurationMinSec?: number;
      optimalDurationMaxSec?: number;
      continuityLinkMode?: string;
      promptSlotSkeleton?: Record<string, unknown>;
      refBindingPattern?: string[];
      negativeGuardTerms?: string[];
      modelParams?: Record<string, unknown>;
      sourceTargetKind?: string;
      sourceTargetId?: number;
      sourceStepId?: number;
    },
  ) {
    return http.post<never, ShotRecipeView>(`${base(projectId)}/recipes/distill`, body);
  },

  recommendShotRecipes(
    projectId: number,
    params?: {
      genreStyleTag?: string;
      sceneCategory?: string;
      framingScale?: string;
      cameraMotion?: string;
      targetDurationSec?: number;
      includeGlobal?: boolean;
      topK?: number;
    },
  ) {
    return http.get<never, ShotRecipeView[]>(`${base(projectId)}/recipes/recommend`, { params });
  },

  feedbackShotRecipe(
    projectId: number,
    body: { recipeId: number; approved: boolean; note?: string },
  ) {
    return http.post<never, ShotRecipeView>(`${base(projectId)}/recipes/feedback`, body);
  },

  getFlywheelMetrics(projectId: number) {
    return http.get<never, FlywheelMetricsView>(`${base(projectId)}/flywheel/metrics`);
  },
};
