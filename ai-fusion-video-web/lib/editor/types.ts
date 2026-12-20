import type { LayerFile, RasterLayer } from "./art-layers"
import type catalog from "./catalog.json"

export type Descriptor = (typeof catalog)[number]
export type Ref = { kind: "storyboardScene" | "shot" | "assetItem" | "asset" | "scriptScene"; id: string; version: number }
export type Staging = {
  view: number
  extras: number
  motion?: "TURN" | "WAVE" | "WALK"
  light?: "WARM" | "COOL"
}
export type Position = { x: number; z: number; yaw: number; staging?: Staging }
export type Shot = {
  shot: Ref
  action: string
  startMs: number
  endMs: number
  cameraId: string
  screenDirection: "neutral" | "left" | "right"
}
export type Mark = { timeMs: number; note: string }
export type CutDraft = { schema: 1; marks: Mark[] }
export type Previs = {
  truman?: import("./truman").World
  sourceWindows?: import("./dialogue").SourceWindow[]
  coverage?: import("./dialogue").Coverage
  schema: 1
  shots: Shot[]
  positions: Record<string, Position>
}
export type Rect = { x: number; y: number; w: number; h: number }
export type Stroke = { size: number; erase: boolean; points: [number, number][] }
type Paint = { kind: "light" | "fill"; color: string }
type LayerBase = Rect & { mask?: Stroke[]; visible: boolean; opacity: number }
export type Layer = LayerBase & (Paint | RasterLayer)
export type LayerChange = Partial<LayerBase & { color: string }>
export type ArtAngle = { azimuth: number; elevation: number }
export type ArtLight = ArtAngle & { brightness: number; color: string }
export type ArtLook = {
  crop: Rect
  camera: ArtAngle & { distance: number; lens: 24 | 50 }
  key: ArtLight
  rim?: ArtLight
}
export type Retouch = { mask: Stroke[]; prompt: string }
export type ArtDraft = {
  schema: 1; width: number; height: number; layers: Layer[]; crop: Rect
  looks?: ArtLook[]
  retouch?: Retouch
}
export type WritingNote = { comment?: string; alternative?: string }
export type DialogueWindow = {
  episodeId: string
  episodeVersion: number
  sceneId: string
  shotId: string
  version: number
  startMs: number
  endMs: number
}
export type WritingDraft = {
  windows?: Record<string, DialogueWindow>
  notes?: Record<string, WritingNote>
  schema: 1
  original: { description: string; lines: { label: string; text: string }[] }
  description: string
  lines: string[]
  reason: string
}
export type Draft = Previs | CutDraft | ArtDraft | WritingDraft
export type Timing = "free" | "locked"

export interface Snapshot {
  projectId: string
  documentId: string
  revision: number
  subject: Ref
  baseRefs: Ref[]
  media: { mediaId: string; version: number; sha256: string }[]
  layerFiles?: LayerFile[]
  payloadId: string
  contentDigest: string
  schemaVersion: number
}

export interface Session {
  descriptor: Descriptor
  sessionId: string
  epoch: number
  snapshot: Snapshot
  mode: "read" | "edit"
  grants: string[]
  timing: Timing
  privateDraft: boolean
  focus: { shotId?: string; timeMs?: number }
}

export interface DocumentInfo {
  documentId: string
  editorId: string
  editorVersion: string
  subject: Ref
  headRevision: number
  updatedAt: string
  branch: boolean
  authorId: string
  privateDraft: boolean
  timing: Timing
}

export interface Proposal {
  timing: Timing
  kind: "previs.change" | "writing.change"
  proposalId: string
  documentId: string
  revision: number
  changeDigest: string
  targets: Ref[]
  stateVersion: number
  authorId: string
  status: "SUBMITTED" | "APPROVED" | "WITHDRAWN" | "RETURNED" | "APPLIED" | "STALE"
  reason?: string
}

export interface Installation {
  mode: "LEGACY" | "FROZEN" | "STUDIO" | "SHADOW_READ"
  canEdit: boolean
  canManage: boolean
  epoch: number
  releases: Record<string, string>
}
