import { http } from "./client";

const base = (projectId: number) => `/api/projects/${projectId}/supervision/phase3a`;

export interface EmotionalArcNode {
  atSec: number;
  tensionScore: number;
  label?: string;
}

export interface NarrativeGateIssue {
  code: string;
  severity: string;
  episodeNumber: number | null;
  beatOrder: number | null;
  beatId: number | null;
  characterAssetId: number | null;
  factOrThreadCode: string | null;
  message: string;
  prescription: string | null;
}

export interface EpisodeContractView {
  id: number;
  projectId: number;
  episodeNumber: number;
  episodeId: number | null;
  openingHookType: string;
  openingHookDeadlineSec: number;
  targetDurationSec: number;
  maxBeatGapSec: number;
  maxPureDialogueRunSec: number;
  cliffhangerType: string | null;
  cliffhangerPayoffEpisode: number | null;
  isFinale: boolean;
  emotionalArc: EmotionalArcNode[];
  retentionReadinessScore: number;
  gatePassed: boolean;
  lastGateIssues: NarrativeGateIssue[];
  version: number;
  updateTime: string | null;
}

export interface BeatNodeView {
  id: number;
  projectId: number;
  episodeNumber: number;
  sceneId: number | null;
  beatOrder: number;
  beatType: string;
  startEstSec: number;
  durationEstSec: number;
  dialogueChars: number;
  actionDensityScore: number;
  tensionScore: number;
  summary: string;
  referencedFactCodes: string[];
  linkedShotIds: number[];
  actorAssetIds: number[];
  version: number;
  updateTime: string | null;
}

export interface ForeshadowView {
  id: number;
  projectId: number;
  threadCode: string;
  title: string;
  description: string | null;
  plantedEpisode: number;
  plantedBeatId: number | null;
  expectedPayoffEpisode: number;
  actualPayoffEpisode: number | null;
  actualPayoffBeatId: number | null;
  clueAssetId: number | null;
  status: "PLANTED" | "REINFORCED" | "PAID_OFF" | "WAIVED";
  version: number;
  updateTime: string | null;
}

export interface EpistemicStateView {
  id: number;
  projectId: number;
  factCode: string;
  factStatement: string;
  leakKeywords: string[];
  characterAssetId: number;
  characterName: string | null;
  knownFromEpisode: number;
  knownFromBeatOrder: number;
  knowledgeMode: "UNKNOWN" | "SUSPECTS" | "KNOWS_TRUTH" | "MISLED";
  notes: string | null;
  version: number;
  updateTime: string | null;
}

export interface NarrativeGateReport {
  projectId: number;
  episodeNumber: number;
  gatePassed: boolean;
  retentionReadinessScore: number;
  openingHookScore: number;
  dialogueActionRatio: number;
  totalEstimatedDurationSec: number;
  beatCount: number;
  leakCount: number;
  overdueForeshadowCount: number;
  issues: NarrativeGateIssue[];
}

export interface HeartbeatPoint {
  episodeNumber: number;
  beatOrder: number;
  startSec: number;
  durationSec: number;
  tensionScore: number;
  actionDensityScore: number;
  beatType: string;
}

export interface EpisodeHeartbeatSummary {
  episodeNumber: number;
  beatCount: number;
  openingHookScore: number;
  retentionReadinessScore: number;
  gatePassed: boolean;
  dialogueActionRatio: number;
  totalEstimatedDurationSec: number;
  cliffhangerType: string | null;
  issueCount: number;
  points: HeartbeatPoint[];
}

export interface SeasonHeartbeatMap {
  projectId: number;
  totalEpisodes: number;
  passedEpisodes: number;
  episodes: EpisodeHeartbeatSummary[];
  openForeshadows: ForeshadowView[];
  overdueForeshadows: ForeshadowView[];
}

export interface StageActorInput {
  assetId?: number;
  variantId?: number;
  label?: string;
  x: number;
  z: number;
  facingDeg: number;
  posture?: string;
  heldPropAssetId?: number;
  heldPropHand?: "LEFT" | "RIGHT" | "BOTH" | "NONE";
  repositioned?: boolean;
  previewMediaId?: string;
}

export interface CameraRigInput {
  camX: number;
  camZ: number;
  lookAtX: number;
  lookAtZ: number;
  fovDeg?: number;
  elevation?: "EYE_LEVEL" | "LOW_ANGLE" | "HIGH_ANGLE";
  rigPreset?: "ESTABLISHING" | "OTS_A_TO_B" | "OTS_B_TO_A" | "TWO_SHOT" | "SINGLE_CU";
}

export interface ActorProjection {
  assetId: number | null;
  label: string;
  x: number;
  z: number;
  facingDeg: number;
  depthM: number;
  lateralM: number;
  screenX: number;
  screenSlot: string;
  depthRole: string;
  viewAngle: string;
  gazeDirection: string;
  heldPropHand: string;
  propScreenSide: string;
  behindCamera: boolean;
}

export interface DerivedProjection {
  actors: ActorProjection[];
  primaryAxisSideSigned: number | null;
  compiledFramingAxisClause: string;
  compiledInitialStateClause: string;
  compiledEndStateClause: string;
  handednessGuardClause: string;
}

export interface SpatialIssue {
  code: string;
  severity: string;
  shotId: number;
  previousShotId: number | null;
  actorAssetId: number | null;
  suggestedCamX: number | null;
  suggestedCamZ: number | null;
  distanceMeters: number | null;
  message: string;
}

export interface BlockingPlanView {
  id: number;
  projectId: number;
  sceneId: number;
  shotId: number;
  stageWidthM: number;
  stageDepthM: number;
  primaryAxisAAssetId: number | null;
  primaryAxisBAssetId: number | null;
  intentionalAxisCross: boolean;
  actors: StageActorInput[];
  camera: CameraRigInput;
  projection: DerivedProjection;
  geometricPassed: boolean;
  issues: SpatialIssue[];
  version: number;
  updateTime: string | null;
}

export interface KeyframeAnchorPairView {
  id: number;
  projectId: number;
  shotId: number;
  blockingPlanId: number;
  stageGuideMediaId: string | null;
  firstKeyframeMediaId: string | null;
  lastKeyframeMediaId: string | null;
  compiledFramingAxisClause: string;
  compiledInitialStateClause: string;
  compiledEndStateClause: string;
  handednessGuardClause: string;
  syncToPromptSpec: boolean;
  version: number;
  updateTime: string | null;
}

export interface BlockingDetailView {
  plan: BlockingPlanView | null;
  anchorPair: KeyframeAnchorPairView | null;
}

export interface SceneSpatialValidationReport {
  projectId: number;
  sceneId: number;
  shotCount: number;
  geometricPassed: boolean;
  axisCrossCount: number;
  teleportCount: number;
  issues: SpatialIssue[];
  plans: BlockingPlanView[];
}

export interface PerformanceIssue {
  code: string;
  severity: string;
  message: string;
}

export interface DialogueTrackView {
  id: number;
  projectId: number;
  shotId: number;
  characterAssetId: number | null;
  deliveryMode: "ON_SCREEN_LIPSYNC" | "INNER_MONOLOGUE_OS" | "OFF_SCREEN_VO" | "NON_VERBAL_BREATH";
  dialogueText: string | null;
  emotionStyle: string | null;
  prosodyMarkers: Record<string, unknown>;
  speechStartMs: number;
  speechEndMs: number;
  envelopeBins: number[];
  dialogueAudioMediaId: string | null;
  lipsyncVideoMediaId: string | null;
  lipsyncAlignmentScore: number | null;
  mouthGuardPromptClause: string;
  gatePassed: boolean;
  issues: PerformanceIssue[];
  version: number;
  updateTime: string | null;
}

export interface SoundscapeCueView {
  id: number;
  projectId: number;
  cueCode: string;
  category: "BGM" | "SFX_IMPACT" | "SFX_WHOOSH" | "SFX_AMBIENCE";
  title: string;
  moodTags: string[];
  bpm: number | null;
  hitPointMs: number;
  audioMediaId: string;
  durationMs: number;
  version: number;
  updateTime: string | null;
}

export interface BgmSegment {
  cueId: number;
  startMs: number;
  endMs: number;
  baseGainDb: number;
  fadeInMs: number;
  fadeOutMs: number;
}

export interface SfxEvent {
  cueId: number;
  shotId?: number;
  triggerMs: number;
  gainDb: number;
}

export interface MixPlanView {
  id: number;
  projectId: number;
  episodeId: number;
  timelineManifestId: number | null;
  bgmSegments: BgmSegment[];
  sfxEvents: SfxEvent[];
  duckingEnabled: boolean;
  duckingAttenuationDb: number;
  targetLufs: number;
  subtitleTheme: "COMIC_CHARACTER_BADGE" | "CINEMATIC_CLEAN" | "VERTICAL_DRAMA_HIGHLIGHT";
  version: number;
  updateTime: string | null;
}

export interface MasteredEpisodeJobView {
  id: number;
  projectId: number;
  episodeId: number;
  mixPlanId: number | null;
  masteredVideoMediaId: string | null;
  renderJobId: number;
  status: "QUEUED" | "RUNNING" | "COMPLETED" | "FAILED" | null;
  errorCode: string | null;
  durationMs: number;
  measuredLufs: number | null;
  measuredTruePeakDb: number | null;
  duckingWindowsCount: number;
  sfxMixedCount: number;
  lipsyncCheckedShots: number;
  qcPassed: boolean;
  qcDetail: Record<string, unknown>;
  actorId: number | null;
  createdAt: string | null;
}

export const supervisionPhase3aApi = {
  listContracts(projectId: number) {
    return http.get<never, EpisodeContractView[]>(`${base(projectId)}/narrative/contracts`);
  },
  upsertContract(
    projectId: number,
    payload: {
      episodeNumber: number;
      episodeId?: number;
      openingHookType?: string;
      openingHookDeadlineSec?: number;
      targetDurationSec?: number;
      maxBeatGapSec?: number;
      maxPureDialogueRunSec?: number;
      cliffhangerType?: string;
      cliffhangerPayoffEpisode?: number;
      isFinale?: boolean;
      expectedVersion?: number;
    },
  ) {
    return http.post<never, EpisodeContractView>(`${base(projectId)}/narrative/contracts`, payload);
  },
  listBeats(projectId: number, episodeNumber?: number) {
    return http.get<never, BeatNodeView[]>(`${base(projectId)}/narrative/beats`, {
      params: episodeNumber == null ? undefined : { episodeNumber },
    });
  },
  upsertBeat(
    projectId: number,
    payload: {
      episodeNumber: number;
      sceneId?: number;
      beatOrder: number;
      beatType: string;
      startEstSec?: number;
      durationEstSec?: number;
      dialogueChars?: number;
      actionDensityScore?: number;
      tensionScore?: number;
      summary: string;
      referencedFactCodes?: string[];
      linkedShotIds?: number[];
      actorAssetIds?: number[];
      expectedVersion?: number;
    },
  ) {
    return http.post<never, BeatNodeView>(`${base(projectId)}/narrative/beats`, payload);
  },
  listForeshadows(projectId: number, status?: string) {
    return http.get<never, ForeshadowView[]>(`${base(projectId)}/narrative/foreshadows`, {
      params: status ? { status } : undefined,
    });
  },
  upsertForeshadow(
    projectId: number,
    payload: {
      threadCode: string;
      title: string;
      description?: string;
      plantedEpisode: number;
      expectedPayoffEpisode: number;
      actualPayoffEpisode?: number;
      clueAssetId?: number;
      status?: string;
      expectedVersion?: number;
    },
  ) {
    return http.post<never, ForeshadowView>(`${base(projectId)}/narrative/foreshadows`, payload);
  },
  listEpistemicStates(projectId: number, params?: { characterAssetId?: number; factCode?: string }) {
    return http.get<never, EpistemicStateView[]>(`${base(projectId)}/narrative/epistemic-states`, { params });
  },
  upsertEpistemicState(
    projectId: number,
    payload: {
      factCode: string;
      factStatement: string;
      leakKeywords?: string[];
      characterAssetId: number;
      knownFromEpisode?: number;
      knownFromBeatOrder?: number;
      knowledgeMode: "UNKNOWN" | "SUSPECTS" | "KNOWS_TRUTH" | "MISLED";
      notes?: string;
      expectedVersion?: number;
    },
  ) {
    return http.post<never, EpistemicStateView>(`${base(projectId)}/narrative/epistemic-states`, payload);
  },
  evaluateNarrativeGate(projectId: number, episodeNumber: number) {
    return http.post<never, NarrativeGateReport>(`${base(projectId)}/narrative/evaluate/${episodeNumber}`, {});
  },
  getSeasonHeartbeat(projectId: number) {
    return http.get<never, SeasonHeartbeatMap>(`${base(projectId)}/narrative/season-heartbeat`);
  },
  getNarrativeContextSlice(
    projectId: number,
    params: {
      episodeNumber: number;
      beatOrder?: number;
      characterAssetIds?: number[];
      tokenBudgetChars?: number;
    },
  ) {
    return http.get<never, Record<string, unknown>>(`${base(projectId)}/narrative/context-slice`, {
      params,
    });
  },
  upsertBlockingPlan(
    projectId: number,
    payload: {
      sceneId?: number;
      shotId: number;
      stageWidthM?: number;
      stageDepthM?: number;
      primaryAxisAAssetId?: number;
      primaryAxisBAssetId?: number;
      intentionalAxisCross?: boolean;
      actors: StageActorInput[];
      camera: CameraRigInput;
      expectedVersion?: number;
    },
  ) {
    return http.post<never, BlockingPlanView>(`${base(projectId)}/stage-blocking`, payload);
  },
  getBlockingDetail(projectId: number, shotId: number) {
    return http.get<never, BlockingDetailView>(`${base(projectId)}/stage-blocking/${shotId}`);
  },
  validateSceneSpatial(projectId: number, sceneId: number, maxStepMeters?: number) {
    return http.post<never, SceneSpatialValidationReport>(
      `${base(projectId)}/stage-blocking/scenes/${sceneId}/validate`,
      {},
      { params: maxStepMeters == null ? undefined : { maxStepMeters } },
    );
  },
  composeKeyframes(
    projectId: number,
    payload: {
      shotId: number;
      firstKeyframeMediaId?: string;
      lastKeyframeMediaId?: string;
      syncToPromptSpec?: boolean;
      holderId?: string;
      overrideToken?: string;
    },
  ) {
    return http.post<never, KeyframeAnchorPairView>(`${base(projectId)}/stage-blocking/compose-keyframes`, payload);
  },
  listDialogues(projectId: number, episodeId?: number) {
    return http.get<never, DialogueTrackView[]>(`${base(projectId)}/performance/dialogues`, {
      params: episodeId == null ? undefined : { episodeId },
    });
  },
  routeDialogue(
    projectId: number,
    payload: {
      shotId: number;
      characterAssetId?: number;
      deliveryMode: "ON_SCREEN_LIPSYNC" | "INNER_MONOLOGUE_OS" | "OFF_SCREEN_VO" | "NON_VERBAL_BREATH";
      dialogueText?: string;
      emotionStyle?: string;
      prosodyMarkers?: Record<string, unknown>;
      dialogueAudioMediaId?: string;
      lipsyncVideoMediaId?: string;
      syncToPromptSpec?: boolean;
      expectedVersion?: number;
    },
  ) {
    return http.post<never, DialogueTrackView>(`${base(projectId)}/performance/dialogues`, payload);
  },
  verifyLipsync(
    projectId: number,
    payload: { shotId: number; dialogueAudioMediaId?: string; lipsyncVideoMediaId?: string },
  ) {
    return http.post<never, DialogueTrackView>(`${base(projectId)}/performance/lipsync-verify`, payload);
  },
  searchCues(projectId: number, params?: { category?: string; moodKeyword?: string }) {
    return http.get<never, SoundscapeCueView[]>(`${base(projectId)}/soundscape/cues`, { params });
  },
  registerCue(
    projectId: number,
    payload: {
      cueCode: string;
      category: "BGM" | "SFX_IMPACT" | "SFX_WHOOSH" | "SFX_AMBIENCE";
      title: string;
      moodTags?: string[];
      bpm?: number;
      hitPointMs?: number;
      audioMediaId?: string;
      synthesizePreset?: string;
      synthesizeDurationSec?: number;
      expectedVersion?: number;
    },
  ) {
    return http.post<never, SoundscapeCueView>(`${base(projectId)}/soundscape/cues`, payload);
  },
  listMixPlans(projectId: number, episodeId?: number) {
    return http.get<never, MixPlanView[]>(`${base(projectId)}/soundscape/mix-plans`, {
      params: episodeId == null ? undefined : { episodeId },
    });
  },
  upsertMixPlan(
    projectId: number,
    payload: {
      episodeId: number;
      timelineManifestId?: number;
      bgmSegments: BgmSegment[];
      sfxEvents: SfxEvent[];
      duckingEnabled?: boolean;
      duckingAttenuationDb?: number;
      targetLufs?: number;
      subtitleTheme?: "COMIC_CHARACTER_BADGE" | "CINEMATIC_CLEAN" | "VERTICAL_DRAMA_HIGHLIGHT";
      expectedVersion?: number;
    },
  ) {
    return http.post<never, MixPlanView>(`${base(projectId)}/soundscape/mix-plans`, payload);
  },
  listMasterJobs(projectId: number, episodeId?: number) {
    return http.get<never, MasteredEpisodeJobView[]>(`${base(projectId)}/mastering/jobs`, {
      params: episodeId == null ? undefined : { episodeId },
    });
  },
  renderStatus(projectId: number, kind: string, id: number, signal: AbortSignal) {
    return http.get<never, { status: "QUEUED" | "RUNNING" | "COMPLETED" | "FAILED"; qcPassed: boolean | null }>(
      `${base(projectId)}/renders/${kind}/${id}`,
      { signal },
    );
  },
  publishMaster(projectId: number, job: MasteredEpisodeJobView) {
    return http.post<never, boolean>(`${base(projectId)}/mastering/${job.episodeId}/publish`, {
      mediaId: job.masteredVideoMediaId,
      ticket: job.qcDetail.deliverySnapshot,
    });
  },
  renderMastered(
    projectId: number,
    payload: {
      episodeId: number;
      mixPlanId?: number;
      width?: number;
      height?: number;
      fps?: number;
      syncToTimelineManifest?: boolean;
    },
  ) {
    return http.post<never, MasteredEpisodeJobView>(`${base(projectId)}/mastering/render`, payload);
  },
};
