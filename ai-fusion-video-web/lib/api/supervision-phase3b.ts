import { http } from "./client";
import type { RegionBox, RepairPrescriptionView, TournamentSessionView } from "./supervision-phase2b";

export type ShotTier = "S_HERO" | "A_CORE" | "B_TRANSITION";
export type ShotArchetype =
  | "OPENING_HOOK"
  | "CLIMAX_ACTION"
  | "DIALOGUE_ACTING"
  | "OTS_REVERSE"
  | "AMBIENT_ESTABLISHING"
  | "PROP_CUTAWAY";
export type GenerationMode =
  | "FIRST_FRAME_I2V"
  | "FIRST_LAST_FRAME_FLF"
  | "MULTI_SUBJECT_R2V"
  | "STATIC_25D_MOTION";
export type DialectFamily =
  | "STRUCTURED_8SLOT_H3"
  | "NATURAL_FLF_MOTION"
  | "INDEXED_SUBJECT_R2V"
  | "KEN_BURNS_25D_SPEC";
export type RouteOutcomeCode =
  | "FIRST_PASS_APPROVED"
  | "TIMEOUT"
  | "SAFETY_FALSE_POSITIVE"
  | "MOTION_COLLAPSE";
export type Motion25dPreset =
  | "SLOW_PUSH_IN"
  | "SLOW_PULL_OUT"
  | "PAN_LEFT_TO_RIGHT"
  | "PAN_RIGHT_TO_LEFT";
export type AutonomyProfileMode =
  | "CONSERVATIVE"
  | "BALANCED_SHOWRUNNER"
  | "OVERNIGHT_AUTOPILOT"
  | "CUSTOM";
export type TasteOverrideType = "REJECT_FALSE_PASS" | "APPROVE_FALSE_FAIL";
export type TasteDimension =
  | "CHARACTER_FACE_TEXTURE"
  | "LIGHTING_MOOD"
  | "CAMERA_PACING"
  | "MOTION_STYLE"
  | "COLOR_GRADING";
export type ScreeningActionType =
  | "BATCH_SIGN_OFF_RANGE"
  | "ROUTE_REPAIR"
  | "SWAP_TOURNAMENT_WINNER"
  | "CALIBRATE_TASTE";

export interface ModelProfileView {
  id: number;
  projectId: number;
  isPlatformDefault: boolean;
  modelCode: string;
  generationMode: GenerationMode;
  dialectFamily: DialectFamily;
  displayName: string | null;
  minDurationSec: number;
  maxDurationSec: number;
  costUnitsPerSec: number;
  priorAlpha: number;
  priorBeta: number;
  attemptCount: number;
  firstPassCount: number;
  smoothedWinRate: number;
  fallbackModelCode: string | null;
  enabled: boolean;
  updateTime: string;
}

export interface RoutingPlanView {
  id: number;
  projectId: number;
  episodeId: number | null;
  shotId: number;
  shotTier: ShotTier;
  shotArchetype: ShotArchetype;
  selectedModelCode: string;
  selectedGenerationMode: GenerationMode;
  dialectFamily: DialectFamily;
  tournamentBranchCount: number;
  budgetPoolTarget: "EXPLORATION_POOL" | "PRODUCTION_POOL";
  estimatedComputeUnits: number;
  compiledDialectPrompt: string | null;
  referenceBindings: Record<string, unknown>;
  fallbackChain: string[];
  attemptIndex: number;
  lastFailureCode: string | null;
  renderedMediaId: string | null;
  status: string;
  recipeBonusApplied: number;
  updateTime: string;
}

export interface RoutingSummaryView {
  projectId: number;
  totalRoutedShots: number;
  sTierCount: number;
  aTierCount: number;
  bTierCount: number;
  totalEstimatedUnits: number;
  baselineAllFlagshipUnits: number;
  estimatedSavingsUnits: number;
  estimatedSavingsPct: number;
  profiles: ModelProfileView[];
}

export interface OutcomeReportResult {
  plan: RoutingPlanView;
  updatedProfile: ModelProfileView;
  fellBack: boolean;
  exhaustedEscalated: boolean;
  decisionInboxId: number | null;
}

export interface Render25dResult {
  plan: RoutingPlanView;
  renderedMediaId: string;
  mediaReference: string;
  motionPreset: Motion25dPreset;
  durationSec: number;
  width: number;
  height: number;
  writtenBackToShot: boolean;
}

export interface AutonomyPolicyView {
  id: number | null;
  projectId: number;
  profileMode: AutonomyProfileMode;
  bTierAutoApproveMinVlm: number;
  aTierAutoApproveMinVlm: number;
  sTierRequireHuman: boolean;
  mandatoryHumanGates: string[];
  maxCriticRuleDivergence: number;
  maxBudgetOverrunPct: number;
  enabled: boolean;
  policyVersion: number;
  updateTime: string | null;
}

export interface TasteAnchorView {
  id: number;
  projectId: number;
  targetKind: string;
  targetId: number;
  mediaId: string | null;
  vlmScoreAtOverride: number | null;
  vlmVerdictAtOverride: string | null;
  humanOverrideType: TasteOverrideType;
  tasteDimension: TasteDimension;
  tasteTag: string;
  directorNote: string | null;
  scorePenaltyOrBoost: number;
  active: boolean;
  createTime: string;
}

export interface TasteCalibrationPack {
  projectId: number;
  activeAnchorCount: number;
  dimensionOffsets: Record<string, number>;
  negativeAnchors: TasteAnchorView[];
  positiveAnchors: TasteAnchorView[];
  fewShotCalibrationPrompt: string;
}

export interface AutonomyDecisionView {
  auditId: number;
  projectId: number;
  episodeId: number | null;
  targetKind: string;
  targetId: number;
  shotTier: ShotTier;
  rawVlmScore: number | null;
  calibratedVlmScore: number | null;
  deterministicGatePassed: boolean;
  continuityWarningsCount: number;
  policyVersion: number;
  verdict: string;
  autoApproved: boolean;
  reasonDetail: string | null;
  decisionInboxId: number | null;
  matchedTasteTags: string[];
  createdAt: string;
}

export interface ScreeningTimelineShotView {
  targetVersion: number | null;
  dependencyDigest: string | null;
  clipIndex: number;
  shotId: number | null;
  shotNumber: string | null;
  startTimeMs: number;
  endTimeMs: number;
  durationSec: number;
  shotTier: ShotTier;
  selectedModelCode: string;
  estimatedComputeUnits: number;
  mediaResourceId: string | null;
  rawVlmScore: number | null;
  calibratedVlmScore: number | null;
  vlmVerdict: string | null;
  autonomyVerdict: string | null;
  noteCount: number;
  narrativeBeatTypes: string[];
  dialogueDeliveryMode: string | null;
  lipsyncAlignmentScore: number | null;
}

export interface ScreeningNoteView {
  id: number;
  projectId: number;
  episodeId: number | null;
  screeningMediaId: string | null;
  episodeTimecodeMs: number;
  resolvedShotId: number | null;
  shotRelativeMs: number | null;
  regionBox: RegionBox | null;
  actionType: ScreeningActionType;
  directorComment: string;
  repairPrescriptionId: number | null;
  tasteAnchorId: number | null;
  createdAt: string;
}

export interface ScreeningWorkspaceView {
  projectId: number;
  episodeId: number | null;
  manifestId: number | null;
  roughCutMediaId: string | null;
  animaticMediaId: string | null;
  masteredVideoMediaId: string | null;
  measuredLufs: number | null;
  measuredTruePeakDb: number | null;
  masteredQcPassed: boolean | null;
  masteredDuckingWindowsCount: number | null;
  masteredSfxMixedCount: number | null;
  masteredLipsyncCheckedShots: number | null;
  activePlaybackMediaId: string | null;
  totalDurationSec: number;
  autonomySavedApprovalsCount: number;
  estimatedSavedUnits: number;
  activePolicy: AutonomyPolicyView;
  timelineShots: ScreeningTimelineShotView[];
  candidateComparisons: TournamentSessionView[];
  recentNotes: ScreeningNoteView[];
  recentAudits: AutonomyDecisionView[];
}

export interface ScreeningActionResult {
  note: ScreeningNoteView;
  resolvedShotId: number | null;
  shotRelativeMs: number | null;
  repairPrescription: RepairPrescriptionView | null;
  tasteAnchor: TasteAnchorView | null;
  signedOffRange: boolean;
}

export interface HumanStopPoint {
  episodeNumber: number;
  gateCode: string;
  description: string;
}

export interface DryRunReportView {
  id: number;
  projectId: number;
  episodeNumbers: number[];
  totalEpisodes: number;
  totalShots: number;
  sTierShots: number;
  aTierShots: number;
  bTierShots: number;
  estimatedUnitsMin: number;
  estimatedUnitsExpected: number;
  estimatedUnitsMax: number;
  availableBudgetUnits: number;
  explorationRemainingUnits: number | null;
  productionRemainingUnits: number | null;
  budgetSufficient: boolean;
  humanStopPoints: HumanStopPoint[];
  readinessWarnings: string[];
  createdAt: string;
}

export interface DagNodeView {
  id: number;
  batchId: number;
  projectId: number;
  episodeNumber: number;
  episodeId: number | null;
  stageCode: string;
  dependsOnNodeIds: number[];
  sharedAssetIds: number[];
  sharedTargetRefs?: string[];
  claimedByWorker: string | null;
  linkedRunId: number | null;
  status: string;
  estimatedUnits: number;
  actualUnits: number;
  freezeReason: string | null;
  updatedAt: string;
}

export interface CircuitEventView {
  id: number;
  projectId: number;
  batchId: number;
  sourceEpisodeNumber: number;
  dirtyTargetKind: string;
  dirtyTargetId: number;
  affectedEpisodeNumbers: number[];
  frozenNodeIds: number[];
  preventedWasteUnits: number;
  status: "TRIPPED" | "RECOVERED";
  reason: string | null;
  trippedAt: string;
  recoveredAt: string | null;
}

export interface SeasonBatchView {
  id: number;
  projectId: number;
  batchCode: string;
  title: string;
  episodeNumbers: number[];
  maxParallelEpisodes: number;
  budgetCapUnits: number | null;
  consumedUnits: number;
  autonomyProfileMode: AutonomyProfileMode;
  status: string;
  activeCircuitBreaks: number;
  version: number;
  createTime: string;
  updateTime: string;
  nodes: DagNodeView[];
  circuitEvents: CircuitEventView[];
}

export interface ClaimNodeResult {
  claimed: boolean;
  skipReason: string | null;
  node: DagNodeView | null;
}

const base = (projectId: number) => `/api/projects/${projectId}/supervision/phase3b`;

export const supervisionPhase3bApi = {
  // 3B-1: 模型能力画像与 S/A/B 算力分级路由
  listModelProfiles(projectId: number) {
    return http.get<never, ModelProfileView[]>(`${base(projectId)}/router/profiles`);
  },

  upsertModelProfile(
    projectId: number,
    body: {
      modelCode: string;
      generationMode: GenerationMode;
      dialectFamily: DialectFamily;
      displayName?: string;
      minDurationSec?: number;
      maxDurationSec?: number;
      costUnitsPerSec?: number;
      priorAlpha?: number;
      priorBeta?: number;
      fallbackModelCode?: string;
      enabled?: boolean;
    },
  ) {
    return http.post<never, ModelProfileView>(`${base(projectId)}/router/profiles`, body);
  },

  getRoutingSummary(projectId: number) {
    return http.get<never, RoutingSummaryView>(`${base(projectId)}/router/summary`);
  },

  listRoutingPlans(projectId: number, params?: { episodeId?: number; shotTier?: string }) {
    return http.get<never, RoutingPlanView[]>(`${base(projectId)}/router/plans`, { params });
  },

  classifyAndRouteShot(
    projectId: number,
    body: {
      episodeId?: number;
      shotId: number;
      explicitTier?: ShotTier;
      explicitArchetype?: ShotArchetype;
      shotSequenceIndex?: number;
      motionIntensityScore?: number;
      hasDialogue?: boolean;
      subjectCount?: number;
      firstFrameMediaId?: string;
      lastFrameMediaId?: string;
      subjectMediaIds?: string[];
      sceneMediaId?: string;
      targetDurationSec?: number;
      preferZeroGpu25d?: boolean;
      slotOverrides?: Record<string, string>;
    },
  ) {
    return http.post<never, RoutingPlanView>(`${base(projectId)}/router/classify-and-route`, body);
  },

  reportRouteOutcome(
    projectId: number,
    body: {
      shotId: number;
      outcomeCode: RouteOutcomeCode;
      failureDetail?: string;
      slotOverrides?: Record<string, string>;
    },
  ) {
    return http.post<never, OutcomeReportResult>(`${base(projectId)}/router/report-outcome`, body);
  },

  renderBTier25d(
    projectId: number,
    body: {
      shotId: number;
      stillImageMediaId: string;
      motionPreset?: Motion25dPreset;
      durationSec?: number;
      width?: number;
      height?: number;
      fps?: number;
      writeBackToShot?: boolean;
    },
  ) {
    return http.post<never, Render25dResult>(`${base(projectId)}/router/render-25d`, body);
  },

  // 3B-2: 分级自动驾驶、VLM 审美校准与沉浸看片室
  getAutonomyPolicy(projectId: number) {
    return http.get<never, AutonomyPolicyView>(`${base(projectId)}/autonomy/policy`);
  },

  upsertAutonomyPolicy(
    projectId: number,
    body: {
      profileMode?: AutonomyProfileMode;
      bTierAutoApproveMinVlm?: number;
      aTierAutoApproveMinVlm?: number;
      sTierRequireHuman?: boolean;
      mandatoryHumanGates?: string[];
      maxCriticRuleDivergence?: number;
      maxBudgetOverrunPct?: number;
      enabled?: boolean;
    },
  ) {
    return http.put<never, AutonomyPolicyView>(`${base(projectId)}/autonomy/policy`, body);
  },

  evaluateAutonomyGate(
    projectId: number,
    body: {
      episodeId?: number;
      targetKind: string;
      targetId: number;
      milestoneCategory?: string;
      shotTier?: ShotTier;
      rawVlmScore?: number;
      deterministicGatePassed?: boolean;
      targetVersion?: number;
      dependencyDigest?: string;
      continuityWarningsCount?: number;
      budgetOverrunPct?: number;
      matchedTasteTags?: string[];
      note?: string;
    },
  ) {
    return http.post<never, AutonomyDecisionView>(`${base(projectId)}/autonomy/evaluate`, body);
  },

  listAutonomyAudits(projectId: number, params?: { episodeId?: number; limit?: number }) {
    return http.get<never, AutonomyDecisionView[]>(`${base(projectId)}/autonomy/audits`, { params });
  },

  recordTasteCalibration(
    projectId: number,
    body: {
      targetKind: string;
      targetId: number;
      mediaId?: string;
      vlmScoreAtOverride?: number;
      vlmVerdictAtOverride?: string;
      humanOverrideType: TasteOverrideType;
      tasteDimension: TasteDimension;
      tasteTag: string;
      directorNote?: string;
      scorePenaltyOrBoost?: number;
    },
  ) {
    return http.post<never, TasteAnchorView>(`${base(projectId)}/taste/calibrations`, body);
  },

  toggleTasteCalibration(projectId: number, anchorId: number, active: boolean) {
    return http.put<never, TasteAnchorView>(`${base(projectId)}/taste/calibrations/${anchorId}/toggle`, {
      active,
    });
  },

  getTasteCalibrationPack(projectId: number) {
    return http.get<never, TasteCalibrationPack>(`${base(projectId)}/taste/calibration-pack`);
  },

  getScreeningWorkspace(projectId: number, params?: { episodeId?: number; manifestId?: number }) {
    return http.get<never, ScreeningWorkspaceView>(`${base(projectId)}/screening/workspace`, { params });
  },

  submitScreeningAction(
    projectId: number,
    body: {
      episodeId?: number;
      manifestId?: number;
      screeningMediaId?: string;
      episodeTimecodeMs?: number;
      fallbackShotId?: number;
      regionBox?: RegionBox;
      actionType: ScreeningActionType;
      directorComment: string;
      defectTags?: string[];
      preferredRepairLevel?: string;
      alsoCalibrateTaste?: boolean;
      tasteOverrideType?: TasteOverrideType;
      tasteDimension?: TasteDimension;
      tasteTag?: string;
      tasteScoreDelta?: number;
      tournamentSessionId?: number;
      winnerCandidateId?: number;
      targetVersion?: number;
      dependencyDigest?: string;
    },
  ) {
    return http.post<never, ScreeningActionResult>(`${base(projectId)}/screening/actions`, body);
  },

  // 3B-3: 整季多集并行 DAG、零算力试算沙盒与跨集熔断
  simulateDryRun(projectId: number, body: { episodeNumbers: number[] }) {
    return http.post<never, DryRunReportView>(`${base(projectId)}/season/dry-run`, body);
  },

  listDryRuns(projectId: number, limit = 10) {
    return http.get<never, DryRunReportView[]>(`${base(projectId)}/season/dry-runs`, { params: { limit } });
  },

  listBatches(projectId: number) {
    return http.get<never, SeasonBatchView[]>(`${base(projectId)}/season/batches`);
  },

  getBatch(projectId: number, batchId: number) {
    return http.get<never, SeasonBatchView>(`${base(projectId)}/season/batches/${batchId}`);
  },

  createAndStartBatch(
    projectId: number,
    body: {
      batchCode: string;
      title?: string;
      episodeNumbers: number[];
      maxParallelEpisodes?: number;
      budgetCapUnits?: number;
      autonomyProfileMode?: AutonomyProfileMode;
      episodeSharedAssetIds?: Record<string, number[]>;
      estimatedUnitsPerVideoStage?: number;
    },
  ) {
    return http.post<never, SeasonBatchView>(`${base(projectId)}/season/batches`, body);
  },

  redistributeBudget(projectId: number, batchId: number, limits: Record<number, number>) {
    return http.put<never, Record<number, number>>(
      `${base(projectId)}/season/batches/${batchId}/allocations`,
      limits,
    );
  },

  claimNextReadyNode(projectId: number, batchId: number, workerId: string) {
    return http.post<never, ClaimNodeResult>(`${base(projectId)}/season/batches/${batchId}/claim-next`, {
      workerId,
    });
  },

  completeDagNode(
    projectId: number,
    batchId: number,
    nodeId: number,
    body: {
      status?: "SUCCEEDED" | "FAILED" | "WAITING_HUMAN";
      actualUnits?: number;
      linkedRunId?: number;
      workerId?: string;
    },
  ) {
    return http.post<never, SeasonBatchView>(
      `${base(projectId)}/season/batches/${batchId}/nodes/${nodeId}/complete`,
      body,
    );
  },

  tripCircuitBreaker(
    projectId: number,
    batchId: number,
    body: {
      sourceEpisodeNumber?: number;
      dirtyTargetKind: string;
      dirtyTargetId: number;
      reason?: string;
      markTargetDirty?: boolean;
    },
  ) {
    return http.post<never, CircuitEventView>(
      `${base(projectId)}/season/batches/${batchId}/circuit/trip`,
      body,
    );
  },

  recoverCircuitBreaker(
    projectId: number,
    batchId: number,
    body: {
      circuitEventId: number;
      reason?: string;
    },
  ) {
    return http.post<never, CircuitEventView>(
      `${base(projectId)}/season/batches/${batchId}/circuit/recover`,
      body,
    );
  },
};
