export type Id = string
export interface Ref { kind: 'scriptScene'|'storyboardScene'|'shot'|'assetItem'|'take'|'selection'|'timeline'|'canvas'|'concept'; id: Id; version: number }
export type Capability = 'document.read'|'object.read'|'draft.save'|'media.preview'|'artifact.stage'|'analysis.request'|'proposal.create'|'ai.suggest'|'scene.source'
export type EditorKind = 'previs'|'cutmap'|'art'|'audio'|'sequence'|'writing'
export type Entry = 'script'|'project'|'asset'|'scene'|'shot'|'review'|'canvas'
export interface Descriptor {
  editorId: string
  editorVersion: string
  readOnlyVersions?: string[]
  protocol: 1
  runtime: 'native'|'isolated'
  bundleKey: string
  bundleSha256: string
  schema: { kind: EditorKind; read: number[]; write: number }
  entries: Entry[]
  subjects: Ref['kind'][]
  capabilities: Capability[]
  effects: ProposalKind[]
  features: ('webgl2'|'worker'|'wasm'|'audio')[]
}
export interface Source { mediaId: Id; version: number; sha256: string }
export interface Snapshot {
  projectId: Id
  documentId: Id
  revision: number
  schemaVersion: number
  subject: Ref
  baseRefs: Ref[]
  media: Source[]
  contentDigest: string
  payloadId: Id
}
export interface Focus { shotId?:Id; frame?:number; cameraId?:Id; timeMs?:number }
export interface OpenContext {
  descriptor: Descriptor
  sessionId: Id
  epoch: number
  expiresAt: string
  snapshot: Snapshot
  mode:'read'|'edit'
  grants: Capability[]
  focus: Focus
  timing:'locked'|'explore'|'free'
}
export type ProposalKind = 'previs.change'|'asset.variant'|'cut.suggest'|'sequence.arrange'|'audio.mix'|'script.revise'|'writing.change'
export interface Revision {
  expectedRevision: number
  operationId: Id
  baseObjectVersions: Ref[]
  draftObjectId: Id
  contentDigest: string
}
export interface Proposal {
  documentId: Id
  revision: number
  kind: ProposalKind
  expectedTargets: Ref[]
  changeObjectId: Id
  changeDigest: string
}
export interface Receipt { id:Id; revision:number; state:string }
export interface Artifact { objectId: Id; sha256: string; bytes:number; state:'STAGING'|'READY' }
export type AnalysisKind = 'detect.cuts'|'extract.peaks'|'render.preview'|'normalize.working'|'mask.predict'
export type StageKind='document'|'change'|'attachment'
export interface BridgeCalls {
  'document.read': { in:{revision:number}; out:Snapshot }
  'object.read': { in:{objectId:Id; from:number; length:number}; out:{content:ArrayBuffer; total:number; sha256:string} }
  'draft.save': { in:Revision; out:Receipt }
  'media.preview': { in:{source:Source; from:number; length:number}; out:{content:ArrayBuffer; mime:string; total:number} }
  'artifact.stage': { in:{purpose:StageKind; uploadKey:Id; partIndex:number; partCount:number; totalBytes:number; mime:string; content:ArrayBuffer; sha256:string; partSha256:string}; out:Artifact }
  'analysis.request': { in:{revision:number; kind:AnalysisKind; source:Source}; out:Receipt }
  'proposal.create': { in:Proposal; out:Receipt }
  'ai.suggest': { in:{revision:number; task:string; selection:Focus}; out:Receipt }
}
export type Request<K extends keyof BridgeCalls=keyof BridgeCalls> = {
  [P in K]:{protocol:1; instanceId:Id; seq:number; requestId:Id; method:P; params:BridgeCalls[P]['in']}
}[K]
export type Response<K extends keyof BridgeCalls> = { protocol:1;instanceId:Id; seq:number;requestId:Id } & (
  {ok:true; result:BridgeCalls[K]['out']} |
  {ok:false; code:string; message:string; currentRevision?:number})
export interface EditorPort {
  // scene.source 属于主站下载权限。隔离编辑器不能通过端口申请原件。
  call<K extends keyof BridgeCalls>(method:K, params:BridgeCalls[K]['in'], requestId:Id, signal?: AbortSignal):Promise<BridgeCalls[K]['out']>
  subscribe(fn:(event:EditorEvent)=>void):()=>void
  readObject(objectId:Id, maxBytes:number, signal?:AbortSignal):Promise<ArrayBuffer>
}
export interface EditorEvent {
  eventId:Id
  kind:'document.changed'|'target.changed'|'review.changed'|'job.changed'|'capability.revoked'|'resync'
  subjectId:Id
  version:number
}
export interface EditorInstance {
  focus(target:Focus):void
  flush(reason:'navigate'|'close'|'save'|'suspend'):Promise<'clean'|'saved'|'blocked'>
  suspend():Promise<void>
  dispose():void
}
export interface EditorAdapter {
  mount(root:HTMLElement, ctx:Readonly<OpenContext>, port:EditorPort, signal:AbortSignal):Promise<EditorInstance>
}
