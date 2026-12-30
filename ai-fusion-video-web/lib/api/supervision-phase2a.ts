import { http } from "./client";

export interface CharacterVariantView {
  id: number;
  projectId: number;
  characterAssetId: number;
  characterName: string | null;
  variantCode: string;
  variantName: string;
  fromEpisode: number;
  fromScene: number;
  toEpisode: number;
  toScene: number;
  appearanceTraits: string;
  costumeDamageTraits: string | null;
  referenceMediaIds: string[];
  propAssetIds: number[];
  notes: string | null;
  version: number;
  active: boolean;
  updateTime: string | null;
}

export interface CharacterVariantUpsertRequest {
  characterAssetId: number;
  variantCode: string;
  variantName?: string;
  fromEpisode?: number;
  fromScene?: number;
  toEpisode?: number;
  toScene?: number;
  appearanceTraits: string;
  costumeDamageTraits?: string;
  referenceMediaIds?: string[];
  propAssetIds?: number[];
  notes?: string;
  active?: boolean;
  expectedVersion?: number;
}

export interface SceneRigView {
  id: number;
  projectId: number;
  episodeNumber: number;
  sceneId: number;
  sceneCode: string | null;
  establishingMasterMediaId: string | null;
  lightingDirection: string;
  colorTempTag: string;
  axis180Rule: string;
  timeWeatherTag: string | null;
  characterVariantMap: Record<string, string>;
  presentPropAssetIds: number[];
  spatialNotes: string | null;
  version: number;
  updateTime: string | null;
}

export interface SceneRigUpsertRequest {
  episodeNumber?: number;
  sceneId: number;
  sceneCode?: string;
  establishingMasterMediaId?: string;
  lightingDirection: string;
  colorTempTag: string;
  axis180Rule: string;
  timeWeatherTag?: string;
  characterVariantMap?: Record<string, string>;
  presentPropAssetIds?: number[];
  spatialNotes?: string;
  expectedVersion?: number;
}

export interface NeighborHandoffView {
  previousShotId: number | null;
  previousShotNumber: string | null;
  incomingLinkMode: string | null;
  tailFrameMediaId: string | null;
  previousEndFrameState: string | null;
  eyelineDirection: string | null;
  audioLeadLagMs: number;
  nextShotId: number | null;
  nextShotNumber: string | null;
  outgoingLinkMode: string | null;
}

export interface DefectSummaryItem {
  source: string;
  verdictOrDecision: string;
  tags: string[];
  note: string | null;
  createTime: string | null;
}

export interface RecommendedRecipeSummary {
  recipeId: number;
  title: string;
  framingScale: string;
  cameraMotion: string;
  optimalDurationMinSec: number | null;
  optimalDurationMaxSec: number | null;
  continuityLinkMode: string | null;
  winRateScore: number;
  matchScore: number;
  negativeGuardTerms: string[];
  promptSkeletonSummary: Record<string, string>;
}

export interface ContextPackView {
  projectId: number;
  episodeId: number | null;
  episodeNumber: number | null;
  sceneId: number | null;
  shotId: number | null;
  scriptSnippet: string;
  activeCharacterVariants: CharacterVariantView[];
  sceneRig: SceneRigView | null;
  neighborHandoff: NeighborHandoffView | null;
  positiveExemplars: string[];
  negativeAvoidanceRules: string[];
  directorDirectives: string[];
  unresolvedDefects: DefectSummaryItem[];
  recommendedRecipes: RecommendedRecipeSummary[];
  tokenBudgetChars: number | null;
  estimatedChars: number;
  trimmed: boolean;
  trimmedSections: string[];
}

export type TransitionLinkMode =
  | "TAIL_TO_HEAD_FRAME"
  | "AXIS_EYELINE_MATCH_CUT"
  | "AUDIO_JL_BRIDGE"
  | "INTENTIONAL_MONTAGE"
  | "SCENE_HARD_CUT";

export interface ContinuityLinkView {
  id: number;
  projectId: number;
  sceneId: number;
  chainGroupId: string;
  sequenceOrder: number;
  fromShotId: number;
  toShotId: number;
  transitionLinkMode: TransitionLinkMode;
  tailFrameMediaId: string | null;
  eyelineDirection: string | null;
  audioLeadLagMs: number;
  handoffPoseNote: string | null;
  version: number;
  updateTime: string | null;
}

export interface ContinuityLinkUpsertRequest {
  sceneId: number;
  chainGroupId?: string;
  sequenceOrder?: number;
  fromShotId: number;
  toShotId: number;
  transitionLinkMode: TransitionLinkMode;
  tailFrameMediaId?: string;
  eyelineDirection?: string;
  audioLeadLagMs?: number;
  handoffPoseNote?: string;
  expectedVersion?: number;
}

export interface ShotPlanInput {
  shotId?: number;
  shotNumber?: string;
  durationSec?: number;
  actionDescription?: string;
  cameraMovement?: string;
  dialogue?: string;
  measuredDialogueSec?: number;
  transitionLinkMode?: TransitionLinkMode;
  intentionalMontage?: boolean;
}

export interface PlanIssue {
  code: string;
  severity: string;
  shotId: number | null;
  shotNumber: string | null;
  message: string;
  suggestion: string;
}

export interface SubShotBeat {
  subIndex: number;
  suggestedShotNumber: string;
  suggestedDurationSec: number;
  atomicActionFocus: string;
  transitionLinkMode: TransitionLinkMode;
  suggestedAudioLeadLagMs: number;
  continuityRequirement: string;
}

export interface BeatSplitProposal {
  sourceShotId: number | null;
  sourceShotNumber: string;
  originalDurationSec: number;
  chainGroupId: string;
  reason: string;
  subShots: SubShotBeat[];
}

export interface ShotPlanValidationReport {
  projectId: number;
  sceneId: number | null;
  profile: {
    profileCode: string;
    minOptimalSec: number;
    maxOptimalSec: number;
    hardMaxSec: number;
    maxActionBeats: number;
    minFragmentSec: number;
    maxConsecutiveShortShots: number;
  };
  passed: boolean;
  shotCount: number;
  blockerCount: number;
  warningCount: number;
  fragmentationAlert: boolean;
  issues: PlanIssue[];
  splitProposals: BeatSplitProposal[];
  continuityLinks: ContinuityLinkView[];
}

export interface VideoPromptSlots {
  subjectVariantAnchors: string;
  sceneLightingAnchor: string;
  framingAndAxis: string;
  cameraMovement: string;
  initialFrameState: string;
  atomicActionArc: string;
  endFrameHandoffState: string;
  styleAndNegativeGuards: string;
}

export interface PromptGateIssue {
  code: string;
  slotName: string;
  severity: string;
  message: string;
  repairPrescription: string;
}

export interface CompletenessGateReport {
  projectId: number;
  shotId: number | null;
  completenessScore: number;
  passThreshold: number;
  passed: boolean;
  slotScores: Record<string, number>;
  missingSlots: string[];
  shortSlots: string[];
  issues: PromptGateIssue[];
  repairPrescriptions: string[];
}

export interface RecipeGuidance {
  recipeId: number;
  recipeTitle: string;
  recommendedContinuityMode: string | null;
  optimalDurationMinSec: number | null;
  optimalDurationMaxSec: number | null;
  withinOptimalDurationWindow: boolean;
  injectedNegativeGuards: string[];
  durationAdvisory: string;
}

export interface PromptShotSpecView {
  id: number;
  projectId: number;
  episodeId: number | null;
  sceneId: number | null;
  shotId: number;
  modelProfile: string;
  targetDurationSec: number;
  slots: VideoPromptSlots;
  referenceMediaIds: string[];
  compiledPrompt: string | null;
  compiledVersion: number;
  slotSnapshotHash: string | null;
  completenessScore: number;
  gatePassed: boolean;
  gateIssues: PromptGateIssue[];
  version: number;
  updateTime: string | null;
  recipeGuidance?: RecipeGuidance | null;
}

export interface CriticDefectFrame {
  frameIndex: number;
  timestampSec: number;
  code: string;
  detail: string;
}

export interface CriticSlotRepairSuggestion {
  slotName: string;
  dimension: string;
  instruction: string;
}

export interface VlmCriticReportView {
  id: number;
  projectId: number;
  targetKind: string;
  targetId: number;
  mediaResourceId: string;
  contactSheetMediaId: string | null;
  tailFrameMediaId: string | null;
  providerMode: string;
  attemptNo: number;
  consecutiveFailures: number;
  maxSelfHealAttempts: number;
  overallScore: number;
  characterConsistencyScore: number;
  sceneLightingScore: number;
  framingCameraScore: number;
  actionCompletionScore: number;
  motionAnatomyScore: number;
  verdict: "PASS" | "SELF_HEAL_REQUIRED" | "ESCALATED_TO_HUMAN";
  defectFrames: CriticDefectFrame[];
  violatedDimensions: string[];
  slotRepairSuggestions: CriticSlotRepairSuggestion[];
  signalMetrics: Record<string, unknown>;
  decisionId: number | null;
  summary: string | null;
  createTime: string | null;
}

export interface VoiceCastView {
  id: number;
  projectId: number;
  characterAssetId: number;
  characterName: string | null;
  voiceCode: string;
  voiceName: string;
  speechRate: number;
  defaultEmotion: string | null;
  sampleMediaId: string | null;
  notes: string | null;
  version: number;
  updateTime: string | null;
}

export interface DialogueAudioView {
  id: number;
  projectId: number;
  episodeId: number | null;
  sceneId: number | null;
  shotId: number;
  characterAssetId: number | null;
  voiceCode: string | null;
  dialogueText: string | null;
  audioMediaId: string;
  isGuideTrack: boolean;
  measuredDurationSec: number;
  sampleRate: number | null;
  channels: number | null;
  leadLagMs: number;
  version: number;
  updateTime: string | null;
}

export interface TimelineVideoClip {
  shotId: number;
  shotNumber?: string | null;
  sceneId?: number | null;
  mediaResourceId?: string | null;
  mediaKind?: "VIDEO" | "IMAGE";
  trimInSec: number;
  trimOutSec: number;
  playbackRate: number;
  cameraPreset?: string;
  transitionMode?: string;
  subtitleText?: string | null;
}

export interface TimelineDialogueClip {
  shotId?: number | null;
  mediaResourceId: string;
  timelineStartSec: number;
  leadLagMs: number;
  durationSec: number;
  volume: number;
}

export interface TimelineBgmSfxClip {
  clipType: "BGM" | "SFX";
  mediaResourceId: string;
  timelineStartSec: number;
  durationSec: number;
  baseVolume: number;
  duckingVolume: number;
}

export interface TimelineSubtitleCue {
  shotId?: number | null;
  startSec: number;
  endSec: number;
  text: string;
  speaker?: string | null;
}

export interface TimelineTimecodeEntry {
  clipIndex: number;
  shotId: number;
  shotNumber: string | null;
  sceneId: number | null;
  startSec: number;
  endSec: number;
  durationSec: number;
  transitionMode: string | null;
  mediaResourceId: string | null;
}

export interface TimelineManifestView {
  id: number;
  projectId: number;
  episodeId: number | null;
  sceneId: number | null;
  scopeKey: string;
  title: string;
  fps: number;
  width: number;
  height: number;
  videoClips: TimelineVideoClip[];
  dialogueClips: TimelineDialogueClip[];
  bgmSfxClips: TimelineBgmSfxClip[];
  subtitleCues: TimelineSubtitleCue[];
  animaticMediaId: string | null;
  animaticDecisionId: number | null;
  animaticApproved: boolean;
  roughCutMediaId: string | null;
  roughCutStale: boolean;
  totalDurationSec: number;
  timecodeMap: TimelineTimecodeEntry[];
  version: number;
  updateTime: string | null;
}

export interface AnimaticRenderResult {
  manifestId: number;
  renderJobId: number;
  animaticMediaId: string | null;
  status: "QUEUED";
  totalDurationSec: number;
  clipCount: number;
  timecodeMap: TimelineTimecodeEntry[];
  animaticDecisionId: number | null;
  animaticApproved: boolean;
}

export interface PreVideoReadinessView {
  projectId: number;
  manifestId: number | null;
  episodeId: number | null;
  sceneId: number | null;
  animaticRendered: boolean;
  animaticMediaId: string | null;
  animaticDecisionId: number | null;
  decisionStatus: string | null;
  animaticApproved: boolean;
}

export interface RoughCutRenderResult {
  manifestId: number;
  renderJobId: number;
  roughCutMediaId: string | null;
  status: "QUEUED";
  totalDurationSec: number;
  clipCount: number;
  timecodeMap: TimelineTimecodeEntry[];
  roughCutStale: boolean;
}

export interface TimecodeResolution {
  manifestId: number;
  queryTimecodeSec: number;
  matched: boolean;
  clipIndex: number | null;
  shotId: number | null;
  shotNumber: string | null;
  sceneId: number | null;
  clipStartSec: number;
  clipEndSec: number;
  relativeOffsetSec: number;
  transitionMode: string | null;
  mediaResourceId: string | null;
}

const base = (projectId: number) => `/api/projects/${projectId}/supervision/phase2a`;

export const supervisionPhase2aApi = {
  listCharacterVariants(projectId: number, params?: { characterAssetId?: number; episodeNumber?: number; sceneNumber?: number }) {
    return http.get<never, CharacterVariantView[]>(`${base(projectId)}/bible/variants`, { params });
  },

  upsertCharacterVariant(projectId: number, payload: CharacterVariantUpsertRequest) {
    return http.post<never, CharacterVariantView>(`${base(projectId)}/bible/variants`, payload);
  },

  listSceneRigs(projectId: number, episodeNumber?: number) {
    return http.get<never, SceneRigView[]>(`${base(projectId)}/bible/scene-rigs`, {
      params: episodeNumber == null ? undefined : { episodeNumber },
    });
  },

  upsertSceneRig(projectId: number, payload: SceneRigUpsertRequest) {
    return http.post<never, SceneRigView>(`${base(projectId)}/bible/scene-rigs`, payload);
  },

  getContextPack(projectId: number, params?: { episodeId?: number; sceneId?: number; shotId?: number; tokenBudgetChars?: number }) {
    return http.get<never, ContextPackView>(`${base(projectId)}/context-pack`, { params });
  },

  listContinuityLinks(projectId: number, sceneId?: number) {
    return http.get<never, ContinuityLinkView[]>(`${base(projectId)}/shot-plan/links`, {
      params: sceneId == null ? undefined : { sceneId },
    });
  },

  upsertContinuityLink(projectId: number, payload: ContinuityLinkUpsertRequest) {
    return http.post<never, ContinuityLinkView>(`${base(projectId)}/shot-plan/links`, payload);
  },

  validateShotPlan(projectId: number, payload: { sceneId?: number; modelProfile?: string; shots?: ShotPlanInput[] }) {
    return http.post<never, ShotPlanValidationReport>(`${base(projectId)}/shot-plan/validate`, payload);
  },

  listPromptSpecs(projectId: number, sceneId?: number) {
    return http.get<never, PromptShotSpecView[]>(`${base(projectId)}/prompts`, {
      params: sceneId == null ? undefined : { sceneId },
    });
  },

  getPromptSpec(projectId: number, shotId: number) {
    return http.get<never, PromptShotSpecView | null>(`${base(projectId)}/prompts/${shotId}`);
  },

  compilePrompt(
    projectId: number,
    payload: {
      episodeId?: number;
      sceneId?: number;
      shotId: number;
      modelProfile?: string;
      targetDurationSec?: number;
      slots: Partial<VideoPromptSlots>;
      extraReferenceMediaIds?: string[];
      autoInheritBibleAndContinuity?: boolean;
      syncToStoryboard?: boolean;
      expectedVersion?: number;
      recipeId?: number;
    },
  ) {
    return http.post<never, PromptShotSpecView>(`${base(projectId)}/prompts/compile`, payload);
  },

  evaluateCompletenessGate(
    projectId: number,
    payload: {
      shotId?: number;
      sceneId?: number;
      modelProfile?: string;
      targetDurationSec?: number;
      slots?: Partial<VideoPromptSlots>;
      rawPromptText?: string;
      minPassScore?: number;
    },
  ) {
    return http.post<never, CompletenessGateReport>(`${base(projectId)}/prompts/completeness-gate`, payload);
  },

  evaluateVlmCritic(
    projectId: number,
    payload: {
      targetKind: string;
      targetId: number;
      mediaResourceId: string;
      gridLayout?: "2x2" | "3x2";
      maxSelfHealAttempts?: number;
      minOverallScore?: number;
      minDimensionScore?: number;
      referenceMediaIds?: string[];
    },
  ) {
    return http.post<never, VlmCriticReportView>(`${base(projectId)}/vlm-critic/evaluate`, payload);
  },

  getLatestVlmCritic(projectId: number, targetKind: string, targetId: number) {
    return http.get<never, VlmCriticReportView | null>(`${base(projectId)}/vlm-critic/latest`, {
      params: { targetKind, targetId },
    });
  },

  listVlmCriticReports(projectId: number, limit = 30) {
    return http.get<never, VlmCriticReportView[]>(`${base(projectId)}/vlm-critic/reports`, {
      params: { limit },
    });
  },

  listVoiceCasts(projectId: number) {
    return http.get<never, VoiceCastView[]>(`${base(projectId)}/voice-cast`);
  },

  upsertVoiceCast(
    projectId: number,
    payload: {
      characterAssetId: number;
      voiceCode: string;
      voiceName?: string;
      speechRate?: number;
      defaultEmotion?: string;
      sampleMediaId?: string;
      notes?: string;
      expectedVersion?: number;
    },
  ) {
    return http.post<never, VoiceCastView>(`${base(projectId)}/voice-cast`, payload);
  },

  listDialogueAudios(projectId: number, sceneId?: number) {
    return http.get<never, DialogueAudioView[]>(`${base(projectId)}/dialogue-audio`, {
      params: sceneId == null ? undefined : { sceneId },
    });
  },

  bindDialogueAudio(
    projectId: number,
    payload: {
      episodeId?: number;
      sceneId?: number;
      shotId: number;
      characterAssetId?: number;
      voiceCode?: string;
      dialogueText?: string;
      audioMediaId?: string;
      generateGuideTrack?: boolean;
      guideDurationSec?: number;
      leadLagMs?: number;
      syncShotDuration?: boolean;
      expectedVersion?: number;
    },
  ) {
    return http.post<never, DialogueAudioView>(`${base(projectId)}/dialogue-audio/bind`, payload);
  },

  listTimelineManifests(projectId: number, episodeId?: number) {
    return http.get<never, TimelineManifestView[]>(`${base(projectId)}/timeline/manifests`, {
      params: episodeId == null ? undefined : { episodeId },
    });
  },

  upsertTimelineManifest(
    projectId: number,
    payload: {
      episodeId?: number;
      sceneId?: number;
      title?: string;
      fps?: number;
      width?: number;
      height?: number;
      videoClips: TimelineVideoClip[];
      dialogueClips?: TimelineDialogueClip[];
      bgmSfxClips?: TimelineBgmSfxClip[];
      subtitleCues?: TimelineSubtitleCue[];
      expectedVersion?: number;
    },
  ) {
    return http.post<never, TimelineManifestView>(`${base(projectId)}/timeline/manifests`, payload);
  },

  renderAnimatic(
    projectId: number,
    payload: {
      manifestId?: number;
      episodeId?: number;
      sceneId?: number;
      title?: string;
      width?: number;
      height?: number;
      fps?: number;
      submitMilestoneLock?: boolean;
    },
  ) {
    return http.post<never, AnimaticRenderResult>(`${base(projectId)}/timeline/animatic/render`, payload);
  },

  getPreVideoReadiness(projectId: number, params: { episodeId?: number; sceneId?: number }) {
    return http.get<never, PreVideoReadinessView>(`${base(projectId)}/timeline/pre-video-readiness`, { params });
  },

  hotSwapShot(
    projectId: number,
    payload: { episodeId?: number; shotId: number; newMediaId: string; expectedVersion?: number },
  ) {
    return http.post<
      never,
      {
        manifestId: number;
        shotId: number;
        previousMediaId: string | null;
        newMediaId: string;
        roughCutStale: boolean;
        manifestVersion: number;
        manifest: TimelineManifestView;
      }
    >(`${base(projectId)}/timeline/hot-swap`, payload);
  },

  renderRoughCut(projectId: number, payload: { manifestId?: number; episodeId?: number; sceneId?: number }) {
    return http.post<never, RoughCutRenderResult>(`${base(projectId)}/timeline/rough-cut/render`, payload);
  },

  resolveTimecode(projectId: number, manifestId: number, timecodeSec: number) {
    return http.get<never, TimecodeResolution>(`${base(projectId)}/timeline/manifests/${manifestId}/resolve-timecode`, {
      params: { timecodeSec },
    });
  },
};
