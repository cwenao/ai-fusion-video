import type { Appearance, ReferencePort } from "./reference-clips"
import type { Index } from "@/features/cuts/analysis"
import type { EditorApi } from "@/lib/api/production/editor"

export type Ref = { id: string; version: number }
export type PrevisLink = {
  revisionId: string
  documentId: string
  revision: number
  contentDigest: string
  subject: Ref & { kind: "storyboardScene" }
}
export type Source = { mediaId: string; mediaVersion: number; sha256: string }
export type Media = { appearances: Appearance[]; name: string; source: Source; kind: string; bytes: number; durationMs?: number }
export type Scene = {
  scene: Ref
  episode: Ref
  scriptRevisionId: string
  actions: string[]
  shots: { shot: Ref; startMs: number; endMs: number }[]
}
export type Decision = { actorId: string; at: string; decision: "ACCEPT" | "APPROVE" | "RETURN"; reason: string }
type Entry<T> = {
  id: string
  sequence: number
  revision: number
  state: string
  digest: string
  body: T
  decision?: Decision
}
export type Region = { order: number; inFrame: number; outFrame: number; shotIds: string[] }
export type Mapping = Entry<{ regionIds: string[]; cuts: { regions: Region[]; source: Source } }>
export type Segment = { takeId: string; cutMap: Ref; regionId: string; start: number; end: number; retryOf?: Ref }
export type PositionKey = { frame: number; x: number; y: number }
export type PixelRepair = { mode: "MOSAIC" | "PATCH"; width: number; height: number; keys: PositionKey[]; reference?: number }
export type Replacement = Pick<Segment, "regionId" | "start" | "end"> & {
  source: Source
  sourceStart: number
  deflickerFrames?: number
  pixel?: PixelRepair
  candidate?: Ref
}
export type Take = {
  takeId: string
  revision: number
  state: string
  stale: boolean
  reason?: string
  publicTaskId?: string
  previs?: PrevisLink
  recovery?: { action: "RECHECK" | "RETRY_INGEST" | "RECEIVE_LATE"; jobRevision: string }
  canRetryAnalysis?: boolean
  repair?: { cutMap: Ref; edits: Replacement[]; original: Source }
  reviewExpected?: boolean
  source: Source
  sourceFrames: number
  fpsNum: number
  fpsDen: number
  maps: Mapping[]
  index: Index
}
export type SegmentCandidate = Omit<Take, "maps" | "index" | "repair"> & { segment: Segment }
type Part = { cutMap: Ref; regionId: string; partOrder: number }
export type Still = {
  background: Source
  overlay?: Source
  frames: number
  opacity: number
  move?: { direction: string; zoomPercent: number }
}
export type Dip = { fromRegion: string; toRegion: string; frames: number }
export type FrameAnchor = { partOrder: number; frame: number }
export type Choice = Entry<{ shot: Ref; parts: Part[]; audioPolicy: string; still?: Still }> & {
  feedback?: { reason: string; anchor?: FrameAnchor }
}
export type Speed = "HALF" | "DOUBLE"
type Clip = { speed?: Speed; order: number; selection: Ref; partOrder: number; regionId: string }
export type AudioTrack = {
  media: Source
  rate: number
  srcInSample: number
  srcOutSample: number
  timelineStartSample: number
  envelope?: {
    volumePercent: number
    fadeInSamples: number
    fadeOutSamples: number
    points?: { offset: number; volumePercent: number }[]
  }
}
export type SyncPoint = { sourceMs: number; targetMs: number }
type Manifest = {
  captions?: { count: number; lastMs: number; digest: string }
  input: { videoSequence: Clip[]; subtitleSync?: SyncPoint[]; audioTracks: AudioTrack[]; subtitles: Source[]; dips?: Dip[] }
  fades?: { cutFrame: number; frames: number }[]
  approvals: Ref[]
  spans: { speed?: Speed; start: number; end: number; keepAudio: boolean; source: Source; still?: Still }[]
}
export type Step = {
  stageVersion: number
  selection: Ref
  edition: number
  cycle: number
  returns: number
  issueId?: string
  reviewerId?: string
  assigneeId?: string
  actorId: string
  at: string
  assignedToMe: boolean
  reviewByMe: boolean
  action: string
  reason: string
}
export type Desk = {
  stages: Record<string, Step>
  scene: Scene
  takes: Take[]
  hasMore: boolean
  selections: Choice[]
  planHasMore: boolean
  plans: (Entry<{ ports: ReferencePort[]; previs?: PrevisLink; request: { prompt: string; segment?: Segment } }> & { mine: boolean })[]
  sequence: { total: number; missing: number; adjustable: string[]; clips: Clip[]; shots: Record<string, string[]> }
  timelines: Entry<Manifest>[]
  exports: (Entry<{ listing?: { rate: number; events: { media: Source }[] }; request: { format: string; timeline: Ref; manifestDigest: string } }> & { output?: Source })[]
}
export type Capability = {
  workflow: { modelId: string; workflowId: string; workflowVersionId: string; capabilityDigest: string }
  label: string
  imageMax: number
  videoMax: number
  videoCaps: { slot: number; frameCap: number; rate: number }[]
  audioMax: number
  totalMax: number
  minSeconds: number
  maxSeconds: number
  renderOptions: { resolution: string; aspectRatio: string }[]
}
export type Props = {
  api: EditorApi
  data: Desk
  media: Media[]
  busy: boolean
  edit: boolean
  manager: boolean
  send: <T>(path: string, input: unknown, done?: (result: T) => void) => Promise<void>
}

export const activeStates = new Set([
  "QUEUED", "RUNNING", "UNKNOWN_SUBMISSION", "CANCEL_REQUESTED", "NEEDS_REVIEW", "INGESTING", "TRANSFERRING",
])

const status: Record<string, string> = {
  NO_SOFT_EDGE: "无半透明边缘", PUBLISHED: "已发布",
  TRANSFERRING: "转存中", INGEST_FAILED: "转存失败", LATE_RESULT: "取消后回片",
  RETRIED: "已另行重试", QUEUED: "排队中", RUNNING: "生成中", UNKNOWN_SUBMISSION: "等待核对回执", NEEDS_REVIEW: "待核对",
  ANALYSIS_FAILED: "分析失败", INGESTING: "分析中", READY: "已就绪", FAILED: "处理失败", CANCELLED: "已取消", CANCEL_REQUESTED: "正在取消",
  DRAFT: "草稿", PENDING: "待审", APPROVED: "已通过", LOCKED: "已锁定", RETURNED: "已退回",
  REOPENED: "已重开", SUPERSEDED: "历史版", SIGNED: "已签署", ACCEPTED: "已签收",
  EXPIRED: "已过期", REVOKED: "已撤销", PREVIEW: "已预检", AUTHORIZED: "已授权", CONSUMED: "已提交",
}
export const stateName = (state: string) => status[state]
export const kindName: Record<string, string> = { VIDEO: "视频", IMAGE: "图", AUDIO: "音频", TEXT: "文本" }
export const sourceName = (source: Source) => "media://" + source.mediaId
export const choiceRef = (row: Entry<unknown>) => ({ id: row.id, version: row.revision })
export const panel = "flex min-w-0 flex-col gap-4 rounded-xl border border-border/30 bg-card p-4"
