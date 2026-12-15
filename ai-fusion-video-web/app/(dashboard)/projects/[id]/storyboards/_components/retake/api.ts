import { http } from "@/lib/api/client";

export type Span = { start: number; end: number };
export type Source = { mediaId: string; version: number };
export type Scope = { projectId: string; sceneId: string; shotId: string };
export type FrameIndex = {
  frames: number;
  format: {
    width: number;
    height: number;
    pixels: string;
    aspect: string | null;
    range: string | null;
    space: string | null;
    primaries: string | null;
    transfer: string | null;
    rate: { numerator: number; denominator: number };
  };
  audio: { codec: string; timescale: number; start: number; duration: number } | null;
};
export type Info = {
  expectedVersion: number;
  base: Source;
  index: FrameIndex;
  history: { version: number; source?: Source }[];
  models: { id: string; name: string; defaultModel: boolean }[];
  draftIds: string[];
  planned: Span[];
};
export type Options = {
  references: string[];
  capability: {
    supportsFirstFrame: boolean;
    supportsLastFrame: boolean;
    supportsReferenceImages: boolean;
    maxReferenceImages: number | null;
    maxImageInputs: number | null;
  };
  model: string;
  defaultResolution?: string;
  defaultAspectRatio?: string;
  supportedResolutions?: string[];
  supportedAspectRatios?: string[];
  minDuration?: number;
  maxDuration?: number;
  supportedDurations?: number[];
  comfyuiWorkflowVersionId?: number;
  comfyuiWorkflowVersionNo?: number;
  supportSeed?: boolean;
};
export type Take = {
  target: Span;
  guides: number[];
  seconds: number;
  prompt: string;
  resolution: string | null;
  ratio: string | null;
  mode: string;
  seed: number | null;
  workflowVersionId: number | null;
  model: string;
  orderedImages?: string[];
  modelId: number;
  references: Source[];
  action: string;
  referenceIndices: number[];
  guideChoice: string;
  requestedSeed: number | null;
};
export type Quote = {
  takes: Take[];
  totalSeconds: number;
  noSaving: boolean;
  confirmation: string;
};
export type Candidate = {
  id: string;
  source: Source | null;
  state: string;
  taskId: string | null;
  index: FrameIndex | null;
  inFrame: number;
  target: Span;
  plan: Take | null;
  generationMillis: number;
  submittedSeconds: number;
};
export type Edit = { candidateId: string; inFrame: number; target: Span };
export type Draft = {
  draftId: string;
  draftVersion: number;
  base: Source;
  current: Source;
  expectedVersion: number;
  index: FrameIndex;
  work: Span;
  cuts: number[];
  candidates: Candidate[];
  edits: Edit[];
  previewId: string | null;
  appliedId: string | null;
  preview?: {
    id: string;
    status: string;
    cancelRequested: boolean;
    error: string | null;
    results: {
      frames: number;
      master: Source;
      preview: Source;
      audioPackets: number;
      composeMillis: number;
    };
  };
  generationMillis: number;
  submittedSeconds: number;
  composeMillis: number;
  adoptedFrames: number;
  conflict?: boolean;
};
export type Write = (operation: "BIND" | "MEASURE" | "GENERATE" | "PREVIEW" | "UNDO" | "MARK" | "CANCEL" | "APPLY",
  data: Record<string, unknown>) => Promise<Draft | undefined>;

export function call<T>(scope: Scope, operation: string, data: Record<string, unknown>, signal?: AbortSignal) {
  return http.post<never, T>(`/api/storyboard/retakes/${operation}`, { ...scope, ...data }, { timeout: 240_000, signal });
}

export function fps(index: FrameIndex) {
  return index.format.rate.numerator / index.format.rate.denominator;
}

export function displaySpan(span: Span) {
  return `[${span.start}, ${span.end})`;
}

export function sameTarget(a: Span, b: Span) {
  return a.start === b.start && a.end === b.end;
}

export function sameEdits(a: Edit[], b: Edit[]) {
  return a.length === b.length && a.every((item, i) => item.candidateId === b[i].candidateId
    && item.inFrame === b[i].inFrame && sameTarget(item.target, b[i].target));
}

export function draftKey(draft: Draft) {
  return { draftId: draft.draftId, draftVersion: draft.draftVersion };
}

export function baseKey(value: Info | Draft) {
  return { baseId: value.base.mediaId, baseVersion: value.base.version, expectedVersion: value.expectedVersion };
}

export function errorText(e: unknown) {
  return e instanceof Error ? e.message : "修订未完成，请重试";
}
