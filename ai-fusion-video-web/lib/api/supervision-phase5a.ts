import { http } from "./client";

export interface AssetDeclaration {
  type: "character" | "scene" | "prop";
  name: string;
}

export interface Block {
  sceneCode: string;
  blockType: "VISUAL_ACTION" | "DIALOGUE" | "INNER_OS" | "VO_NARRATION" | "CLIFFHANGER_HOOK";
  speakerCharacterId: number | null;
  referencedSceneRigId: number | null;
  newAssetDeclarations: AssetDeclaration[] | null;
  visualActionText: string | null;
  dialogueText: string | null;
  estimatedDurationMs: number;
  cliffhangerRefCode: string | null;
  cliffhangerPayoffEpisodeNo: number | null;
}

export interface Compile {
  episodeId: number;
  expectedVersion: number | null;
  targetDurationSec: number;
  newCharacterBudgetMax: number;
  newSceneBudgetMax: number;
  newPropBudgetMax: number;
  blocks: Block[];
}

export interface Lock {
  episodeId: number;
  scriptVersion: number;
}

export interface ScriptResult {
  script: EpisodeScriptIr;
  blocks: Block[];
  violations: string[];
  extractionDraft: AssetDeclaration[];
}

export interface Motion {
  shotId: number;
  phase: "WIND_UP" | "DASH" | "CLASH" | "RECOIL" | "POSE";
  entryVectorDeg: number;
  exitVectorDeg: number;
  momentumLevel: number;
  cutBridgeType: "NONE" | "WHIP_PAN_BRIDGE" | "IMPACT_CLASH_REVERSAL" | null;
  pose: string;
}

export interface TimeRemap {
  slowMoFactor: number;
  fastStepFactor: number;
  animeStepCadence: "TWOS" | "THREES";
  hitStopFreezeMs: number;
}

export interface Render {
  sequenceCode: string;
  timeRemapSpec: TimeRemap;
}

export interface Sequence extends Render {
  episodeId: number;
  title: string;
  shots: Motion[];
}

export interface Review {
  runId: number;
  workbenchSessionId: number | null;
  stageCode: string;
  roundNo: number;
  pinnedReviewerSessionId: string;
  resetReviewer: boolean;
  targetKeys: string[];
  reviewVerdict: "PENDING" | "PASSED" | "REJECTED";
}

export type GatewayOutcome =
  | "SUCCESS" | "RATE_LIMITED_429" | "TIMEOUT" | "SAFETY_FALSE_POSITIVE_SANITIZED"
  | "SAME_MODEL_ENDPOINT_SWITCH" | "AUTHORIZED_TIER_FAILOVER" | "ESCALATED_BLOCKED";

export interface Gateway {
  modality: ProviderGatewayHealthAudit["modality"];
  primaryProviderCode: string;
  primaryModelCode: string;
  targetKind: "SHOT" | "ASSET";
  targetId: number;
  attemptNo: number;
  outcomeType: GatewayOutcome;
  latencyMs: number;
  effectiveProviderCode: string;
  effectiveModelCode: string;
  retryModelId: number | null;
}

export interface Health {
  audit: ProviderGatewayHealthAudit;
  rateLimitedRatio: number;
  safetyFalsePositiveRatio: number;
  retryAfterMs: number;
  retryTaskId: string | null;
}

export interface EpisodeScriptIr {
  id: number;
  projectId: number;
  episodeId: number;
  scriptVersion: number;
  targetDurationSec: number;
  newCharacterBudgetMax: number;
  newSceneBudgetMax: number;
  newPropBudgetMax: number;
  actualNewCharacterCount: number;
  actualNewSceneCount: number;
  actualNewPropCount: number;
  totalDialogueChars: number;
  estimatedSpeechSec: number;
  opening3sHasVisualOrConflict: boolean;
  maxConsecutiveStaticDialogueBlocks: number;
  unshootableProseBlockCount: number;
  retentionRiskWarningsJson: string;
  gateStatus: "DRAFT" | "PASSED" | "BLOCKED" | "LOCKED";
  derivedBeatCount: number;
  lockedBy: number | null;
  lockedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface ActionSequenceStrip {
  id: number;
  projectId: number;
  episodeId: number;
  sequenceCode: string;
  title: string;
  orderedShotIdsJson: string;
  beatPhasesJson: string;
  compiledMotionSlotsJson: string;
  momentumGateStatus: "PENDING" | "PASSED" | "BLOCKED";
  violationDetailsJson: string;
  timeRemapSpecJson: string;
  renderedSequenceMediaId: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface RunDeltaReviewPacket {
  id: number;
  projectId: number;
  runId: number;
  workbenchSessionId: number | null;
  stageCode: string;
  roundNo: number;
  pinnedReviewerSessionId: string;
  baselineSnapshotSha256: string | null;
  currentSnapshotSha256: string;
  unresolvedBlockersJson: string;
  changedTargetsDiffJson: string;
  impactedLineageGateReceiptsJson: string;
  unchangedPassedDigestsJson: string;
  fullPayloadTokenEstimate: number;
  deltaPayloadTokenEstimate: number;
  noiseReductionRatio: number;
  reviewVerdict: "PENDING" | "PASSED" | "REJECTED" | "ESCALATED_TO_HUMAN";
  createdAt: string;
  updatedAt: string;
}

export interface ProviderGatewayHealthAudit {
  id: number;
  projectId: number;
  modality: "IMAGE" | "VIDEO" | "TTS";
  primaryProviderCode: string;
  primaryModelCode: string;
  targetKind: string;
  targetId: number;
  attemptNo: number;
  outcomeType: GatewayOutcome;
  latencyMs: number;
  originalPromptSha256: string;
  sanitizedPromptCopy: string | null;
  effectiveProviderCode: string;
  effectiveModelCode: string;
  whitelistPolicyRef: string | null;
  rollingSuccessRate: number;
  rollingP95Ms: number;
  createdAt: string;
  updatedAt: string;
}

export interface Overview {
  scripts: EpisodeScriptIr[];
  sequences: ActionSequenceStrip[];
  reviews: RunDeltaReviewPacket[];
  channels: Health[];
}

const base = (projectId: number) => `/api/projects/${projectId}/supervision/phase5a`;

export const supervisionPhase5aApi = {
  compileAndGate(projectId: number, body: Compile) {
    return http.post<never, ScriptResult>(`${base(projectId)}/script-ir/compile-and-gate`, body);
  },
  lockAndDeriveScriptIr(projectId: number, body: Lock) {
    return http.post<never, ScriptResult>(`${base(projectId)}/script-ir/lock-and-derive`, body);
  },
  upsertAndGate(projectId: number, body: Sequence) {
    return http.post<never, ActionSequenceStrip>(`${base(projectId)}/action-sequence/upsert-and-gate`, body);
  },
  renderActionHitStop(projectId: number, body: Render) {
    return http.post<never, ActionSequenceStrip>(`${base(projectId)}/action-hitstop/render`, body, { timeout: 420000 });
  },
  compileDeltaReview(projectId: number, body: Review) {
    return http.post<never, RunDeltaReviewPacket>(`${base(projectId)}/run/delta-review/compile`, body);
  },
  executeOrRecord(projectId: number, body: Gateway) {
    return http.post<never, Health>(`${base(projectId)}/provider-gateway/execute-or-record`, body);
  },
  loadScript(projectId: number, episodeId: number) {
    return http.get<never, ScriptResult>(`${base(projectId)}/script-ir/${episodeId}`);
  },
  overview(projectId: number) {
    return http.get<never, Overview>(`${base(projectId)}/overview`);
  },
};
