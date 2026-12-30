import { http } from "./client";

const base = (projectId: number) => `/api/projects/${projectId}/supervision/phase4a`;

export interface AnchorMatrixView {
  id: number;
  projectId: number;
  targetKind: "CHARACTER_VARIANT" | "PROP";
  targetId: number;
  frontMediaId: string | null;
  side3qMediaId: string | null;
  backMediaId: string | null;
  expressionGridMediaId: string | null;
  propDetailMediaId: string | null;
  heightCm: number | null;
  bodyRatioTag: string | null;
  completenessScore: number;
  gatePassed: boolean;
  lockedVersion: number;
  updatedAt: string | null;
}

export interface CompletenessGateReport {
  projectId: number;
  targetKind: "CHARACTER_VARIANT" | "PROP";
  targetId: number;
  completenessScore: number;
  gatePassed: boolean;
  presentSlots: string[];
  missingRequiredSlots: string[];
  missingRecommendedSlots: string[];
  diagnosis: string;
}

export interface LineupMemberSpec {
  targetId: number;
  label?: string;
  heightCm?: number;
  bodyRatioTag?: string;
  mediaId?: string;
}

export interface ScaleLineupBoardView {
  id: number;
  projectId: number;
  boardCode: string;
  title: string;
  members: LineupMemberSpec[];
  renderedLineupMediaId: string | null;
  locked: boolean;
  updatedAt: string | null;
}

export interface SlotBinding {
  targetKind: string;
  targetId: number;
  label: string;
  slotKind: string;
  mediaId: string;
  relativeAzimuthDeg: number;
  priority: number;
  reason: string;
}

export interface AntiBleedZone {
  label: string;
  slotKind: string;
  x: number;
  y: number;
  width: number;
  height: number;
}

export interface ShotReferencePackView {
  id: number;
  projectId: number;
  shotId: number;
  cameraAzimuthDeg: number;
  shotScaleCode: string;
  maxSlotBudget: number;
  selectedSlotBindings: SlotBinding[];
  photobashedHeadPlateMediaId: string | null;
  photobashedTailPlateMediaId: string | null;
  antiBleedLayout: AntiBleedZone[];
  readinessPassed: boolean;
  diagnosisText: string | null;
  updatedAt: string | null;
}

export interface TimeRangeMs {
  startMs: number;
  endMs: number;
}

export interface SurgeryPlanView {
  id: number;
  projectId: number;
  shotId: number;
  sourceVideoMediaId: string;
  keepRanges: TimeRangeMs[];
  defectRanges: TimeRangeMs[];
  surgeryStrategy: "TAIL_BRIDGE_GEN" | "MID_IMPACT_MASK_BRIDGE" | "SPEED_RAMP_TRIM";
  extractedBridgeAnchorMediaId: string | null;
  bridgeClipMediaId: string | null;
  splicedOutputMediaId: string | null;
  savedComputePct: number;
  status: string;
  diagnosisNote: string | null;
  updatedAt: string | null;
}

export interface ImpactFlashFrame {
  startFrame: number;
  endFrame: number;
  invert: boolean;
}

export interface ShakeSegment {
  startSec: number;
  endSec: number;
  amplitudePx: number;
  frequencyHz: number;
}

export interface OnomatopoeiaItem {
  text: string;
  xRatio: number;
  yRatio: number;
  fontSize?: number;
  angleDeg?: number;
  colorHex?: string;
}

export interface MangaFxSpecView {
  id: number;
  projectId: number;
  shotId: number;
  panelLayout: "FULL" | "DUAL_DIAGONAL_CLASH" | "TRIPLE_STEP_ZOOM" | "INSET_REACTION_PIP";
  speedlineStyle: "NONE" | "RADIAL_FOCUS" | "DIRECTIONAL_RUSH";
  impactFlashFrames: ImpactFlashFrame[];
  cameraShakeCurve: ShakeSegment[];
  onomatopoeiaItems: OnomatopoeiaItem[];
  moodLutPreset: "NONE" | "MEMORY_DESAT_COOL" | "AWAKEN_CRIMSON_CONTRAST" | "DREAM_SOFT_BLOOM";
  partnerMediaIds: string[];
  renderedFxMediaId: string | null;
  appliedToTimeline: boolean;
  updatedAt: string | null;
}

export interface VocalActingScoreView {
  id: number;
  projectId: number;
  episodeId: number;
  shotId: number;
  lineIndex: number;
  speakerCharacterId: number | null;
  dialogueText: string;
  emotionTag: string;
  arousalLevel: number;
  paceMultiplier: number;
  beatPausesMs: number[];
  emphasisTokens: string[];
  nonVerbalCue: "NONE" | "COLD_LAUGH" | "GASP" | "HIT_GRUNT" | "SIGH";
  turnTakingMode: "SEQUENTIAL" | "OVERLAP_INTERRUPT" | "TENSION_SILENCE";
  transitionOffsetMs: number;
  sourceAudioMediaId: string | null;
  processedAudioMediaId: string | null;
  measuredRmsDb: number | null;
  measuredDynamicRangeDb: number | null;
  prosodyGatePassed: boolean;
  mismatchDiagnosis: string | null;
  updatedAt: string | null;
}

export interface SceneAcousticRigView {
  id: number;
  projectId: number;
  sceneId: number;
  spacePreset:
    | "DRY_STUDIO"
    | "SMALL_ROOM"
    | "GRAND_HALL"
    | "CAVE_ECHO"
    | "INNER_OS_ETHEREAL"
    | "TELEPATHY_BANDPASS"
    | "OUTDOOR_OPEN";
  reverbWetRatio: number;
  highpassHz: number;
  lowpassHz: number;
  distanceAttenuationDb: number;
  updatedAt: string | null;
}

export interface ProsodyGateLineResult {
  scoreId: number;
  shotId: number;
  lineIndex: number;
  emotionTag: string;
  arousalLevel: number;
  measuredRmsDb: number | null;
  measuredDynamicRangeDb: number | null;
  silenceRatio: number | null;
  passed: boolean;
  diagnosis: string;
}

export interface ProsodyGateReport {
  projectId: number;
  episodeId: number | null;
  checkedCount: number;
  mismatchCount: number;
  gatePassed: boolean;
  lines: ProsodyGateLineResult[];
}

export interface TableReadSessionView {
  id: number;
  projectId: number;
  episodeId: number;
  renderedAudioMediaId: string | null;
  renderedVideoMediaId: string | null;
  totalDurationMs: number;
  lineCount: number;
  overlapInterruptCount: number;
  emotionMismatchCount: number;
  gatePassed: boolean;
  humanApproved: boolean;
  approvedBy: number | null;
  approvedNote: string | null;
  approvedAt: string | null;
  updatedAt: string | null;
}

export const supervisionPhase4aApi = {
  listAnchors(projectId: number, targetKind?: string, targetId?: number) {
    const qs = new URLSearchParams();
    if (targetKind) {
      qs.set("targetKind", targetKind);
    }
    if (targetId) {
      qs.set("targetId", String(targetId));
    }
    const suffix = qs.toString() ? `?${qs.toString()}` : "";
    return http.get<never, AnchorMatrixView[]>(`${base(projectId)}/anchors${suffix}`);
  },
  upsertAnchor(projectId: number, payload: {
    targetKind: "CHARACTER_VARIANT" | "PROP";
    targetId: number;
    frontMediaId?: string;
    side3qMediaId?: string;
    backMediaId?: string;
    expressionGridMediaId?: string;
    propDetailMediaId?: string;
    heightCm?: number;
    bodyRatioTag?: string;
    lockBaseline?: boolean;
  }) {
    return http.post<never, AnchorMatrixView>(`${base(projectId)}/anchors`, payload);
  },
  checkAnchorCompleteness(projectId: number, payload: {
    targetKind: "CHARACTER_VARIANT" | "PROP";
    targetId: number;
    cameraAzimuthDeg?: number;
    shotScaleCode?: string;
    shotTier?: "S_HERO" | "A_CORE" | "B_TRANSITION";
  }) {
    return http.post<never, CompletenessGateReport>(`${base(projectId)}/anchors/completeness-gate`, payload);
  },
  listScaleLineups(projectId: number) {
    return http.get<never, ScaleLineupBoardView[]>(`${base(projectId)}/scale-lineups`);
  },
  composeScaleLineup(projectId: number, payload: {
    boardCode: string;
    title: string;
    members: LineupMemberSpec[];
    lockBoard?: boolean;
  }) {
    return http.post<never, ScaleLineupBoardView>(`${base(projectId)}/scale-lineups/compose`, payload);
  },
  compileRefPack(projectId: number, payload: {
    shotId: number;
    cameraAzimuthDeg?: number;
    shotScaleCode?: string;
    shotTier?: "S_HERO" | "A_CORE" | "B_TRANSITION";
    maxSlotBudget?: number;
    sceneBackdropMediaId?: string;
    colorTempTag?: string;
    actors?: Array<{
      characterVariantId: number;
      label?: string;
      facingDeg?: number;
      screenXRatio?: number;
      depthScale?: number;
    }>;
    propAssetIds?: number[];
  }) {
    return http.post<never, ShotReferencePackView>(`${base(projectId)}/ref-packs/compile`, payload);
  },
  getRefPack(projectId: number, shotId: number) {
    return http.get<never, ShotReferencePackView | null>(`${base(projectId)}/ref-packs/${shotId}`);
  },
  listSurgeryPlans(projectId: number, shotId?: number) {
    const suffix = shotId ? `?shotId=${shotId}` : "";
    return http.get<never, SurgeryPlanView[]>(`${base(projectId)}/surgery/plans${suffix}`);
  },
  createSurgeryPlan(projectId: number, payload: {
    shotId: number;
    sourceVideoMediaId: string;
    keepRanges: TimeRangeMs[];
    defectRanges: TimeRangeMs[];
    surgeryStrategy: "TAIL_BRIDGE_GEN" | "MID_IMPACT_MASK_BRIDGE" | "SPEED_RAMP_TRIM";
    diagnosisNote?: string;
  }) {
    return http.post<never, SurgeryPlanView>(`${base(projectId)}/surgery/plans`, payload);
  },
  executeSurgerySplice(projectId: number, planId: number, payload?: {
    bridgeClipMediaId?: string;
    speedFactor?: number;
    applyToShot?: boolean;
    applyToTimeline?: boolean;
  }) {
    return http.post<never, SurgeryPlanView>(`${base(projectId)}/surgery/plans/${planId}/splice`, payload ?? {});
  },
  getMangaFxSpec(projectId: number, shotId: number) {
    return http.get<never, MangaFxSpecView | null>(`${base(projectId)}/manga-fx/${shotId}`);
  },
  upsertMangaFxSpec(projectId: number, payload: {
    shotId: number;
    panelLayout?: "FULL" | "DUAL_DIAGONAL_CLASH" | "TRIPLE_STEP_ZOOM" | "INSET_REACTION_PIP";
    speedlineStyle?: "NONE" | "RADIAL_FOCUS" | "DIRECTIONAL_RUSH";
    impactFlashFrames?: ImpactFlashFrame[];
    cameraShakeCurve?: ShakeSegment[];
    onomatopoeiaItems?: OnomatopoeiaItem[];
    moodLutPreset?: "NONE" | "MEMORY_DESAT_COOL" | "AWAKEN_CRIMSON_CONTRAST" | "DREAM_SOFT_BLOOM";
    partnerMediaIds?: string[];
  }) {
    return http.post<never, MangaFxSpecView>(`${base(projectId)}/manga-fx`, payload);
  },
  renderMangaFx(projectId: number, payload: {
    shotId: number;
    sourceVideoMediaId?: string;
    width?: number;
    height?: number;
    fps?: number;
    applyToTimeline?: boolean;
  }) {
    return http.post<never, MangaFxSpecView>(`${base(projectId)}/manga-fx/render`, payload);
  },
  listVocalScores(projectId: number, episodeId?: number, shotId?: number) {
    const qs = new URLSearchParams();
    if (episodeId) {
      qs.set("episodeId", String(episodeId));
    }
    if (shotId) {
      qs.set("shotId", String(shotId));
    }
    const suffix = qs.toString() ? `?${qs.toString()}` : "";
    return http.get<never, VocalActingScoreView[]>(`${base(projectId)}/vocal/scores${suffix}`);
  },
  upsertVocalScore(projectId: number, payload: {
    episodeId: number;
    shotId: number;
    lineIndex?: number;
    speakerCharacterId?: number;
    dialogueText: string;
    emotionTag: string;
    arousalLevel?: number;
    paceMultiplier?: number;
    beatPausesMs?: number[];
    emphasisTokens?: string[];
    nonVerbalCue?: "NONE" | "COLD_LAUGH" | "GASP" | "HIT_GRUNT" | "SIGH";
    turnTakingMode?: "SEQUENTIAL" | "OVERLAP_INTERRUPT" | "TENSION_SILENCE";
    transitionOffsetMs?: number;
    sourceAudioMediaId?: string;
  }) {
    return http.post<never, VocalActingScoreView>(`${base(projectId)}/vocal/scores`, payload);
  },
  runProsodyGate(projectId: number, payload: {
    episodeId?: number;
    shotId?: number;
    lineIndex?: number;
  }) {
    return http.post<never, ProsodyGateReport>(`${base(projectId)}/vocal/prosody-gate`, payload);
  },
  listAcousticRigs(projectId: number, sceneId?: number) {
    const suffix = sceneId ? `?sceneId=${sceneId}` : "";
    return http.get<never, SceneAcousticRigView[]>(`${base(projectId)}/acoustics/rigs${suffix}`);
  },
  upsertAcousticRig(projectId: number, payload: {
    sceneId: number;
    spacePreset:
      | "DRY_STUDIO"
      | "SMALL_ROOM"
      | "GRAND_HALL"
      | "CAVE_ECHO"
      | "INNER_OS_ETHEREAL"
      | "TELEPATHY_BANDPASS"
      | "OUTDOOR_OPEN";
    reverbWetRatio?: number;
    highpassHz?: number;
    lowpassHz?: number;
    distanceAttenuationDb?: number;
  }) {
    return http.post<never, SceneAcousticRigView>(`${base(projectId)}/acoustics/rigs`, payload);
  },
  renderTableRead(projectId: number, payload: {
    episodeId: number;
    includePreviewVideo?: boolean;
    width?: number;
    height?: number;
  }) {
    return http.post<never, { renderJobId: number; status: string }>(`${base(projectId)}/table-read/render`, payload);
  },
  getTableRead(projectId: number, episodeId: number) {
    return http.get<never, TableReadSessionView | null>(`${base(projectId)}/table-read/${episodeId}`);
  },
  approveTableRead(projectId: number, payload: {
    episodeId: number;
    action: "GET" | "APPROVE";
    note?: string;
  }) {
    return http.post<never, TableReadSessionView>(`${base(projectId)}/table-read/approve`, payload);
  },
};
