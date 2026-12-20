import type { AnalysisPort, Index, Job } from "@/features/cuts/analysis"
import { accessMedia } from "@/lib/api/media"
import { http, resolveMediaUrl } from "@/lib/api/client"
import { rehearsal } from "@/lib/editor/rehearsal"
import { projection, type Scene, type World } from "@/lib/editor/truman"
import { verify } from "@/lib/editor/registry"
import { isVideo, type FramePurpose } from "@/lib/editor/frame"
import { attachImages, layerImages, type Bitmap } from "@/lib/editor/art-layers"
import type { Draft, Session, Snapshot } from "@/lib/editor/types"

const libraryDigest = "8c8bc71de507f232784f58e0c3cc652f4d2cf2c452229986771455ad58181f3d"

async function catalog(bytes: ArrayBuffer) {
  if (await sha(bytes) !== libraryDigest) {
    throw new Error("请选择已登记的 Toonflow 第 3 版人物动作库")
  }
  const data: { animations: { id: string; clip: { duration: number } }[] } = JSON.parse(new TextDecoder().decode(bytes))
  const durations = new Map(data.animations.map(row => [row.id, row.clip.duration]))
  for (const id of ["cc0PickUp", "cc0Interact"]) {
    durations.set(id + "Right", durations.get(id)!)
  }
  return durations
}

const chunk = 4 * 1024 * 1024
const key = () => crypto.randomUUID()

async function sha(bytes: ArrayBuffer) {
  const hash = await crypto.subtle.digest("SHA-256", bytes)
  return Array.from(new Uint8Array(hash), byte => byte.toString(16).padStart(2, "0")).join("")
}

export function projectClient(project: number) {
  let controller: AbortController
  return {
    api: editorApi(project, () => controller.signal),
    connect() {
      controller = new AbortController()
      return () => controller.abort()
    },
  }
}

export function editorApi(projectId: number, getSignal: () => AbortSignal) {
  if (!Number.isSafeInteger(projectId) || projectId < 1) {
    throw new Error("项目编号无效")
  }
  const url = `/api/production/v1/projects/${projectId}`
  const headers = (session?: Session) => session ? {
    "X-Editor-Session": session.sessionId, "X-Editor-Epoch": String(session.epoch),
  } : {}
  const get = async <T>(path: string, session?: Session): Promise<T> =>
    (await http.get<T>(url + path, { signal: getSignal(), headers: headers(session) })).data
  const post = async <T>(path: string, data: unknown, session?: Session, operationId: string = key()): Promise<T> =>
    (await http.post<T>(url + path, data, { signal: getSignal(), headers: { ...headers(session), "Idempotency-Key": operationId } })).data

  async function documentBytes(session: Session, snapshot: Snapshot) {
    const descriptor = verify(session.descriptor)
    if (String(projectId) !== snapshot.projectId || session.snapshot.documentId !== snapshot.documentId ||
        !descriptor.schema.read.includes(snapshot.schemaVersion)) {
      throw new Error("工程版本不匹配")
    }
    return objectBytes(session, snapshot.payloadId, snapshot.contentDigest)
  }

  async function objectBytes(session: Session, objectId: string, expected: string) {
    let offset = 0
    let total = 0
    const parts: ArrayBuffer[] = []
    do {
      const response = await http.get<ArrayBuffer>(url + "/editor-objects/" + objectId + "/content", {
        signal: getSignal(), responseType: "arraybuffer",
        headers: { ...headers(session), Range: `bytes=${offset}-${offset + chunk - 1}` },
      })
      const range = /^bytes (\d+)-(\d+)\/(\d+)$/.exec(response.headers["content-range"])
      if (!range || response.status !== 206 || Number(range[1]) !== offset || !response.data.byteLength ||
          Number(range[2]) + 1 !== offset + response.data.byteLength || Number(range[3]) > 2 * chunk) {
        throw new Error("工程分片不完整，请重试")
      }
      offset += response.data.byteLength
      total = Number(range[3])
      parts.push(response.data)
    } while (offset < total)
    const data = await new Blob(parts).arrayBuffer()
    if (data.byteLength !== total || await sha(data) !== expected) {
      throw new Error("工程摘要不匹配，请重新打开")
    }
    return data
  }

  async function content(session: Session, snapshot: Snapshot) {
    const descriptor = session.descriptor
    const data = await documentBytes(session, snapshot)
    const draft: Draft = JSON.parse(new TextDecoder().decode(data))
    if (draft.schema !== 1 || ("shots" in draft) !== (descriptor.editorId === "fusion.previs") ||
      ("lines" in draft) !== (descriptor.editorId === "fusion.writing") ||
      ("layers" in draft) !== (descriptor.editorId === "fusion.art") ||
      ("marks" in draft) !== (descriptor.editorId === "fusion.cuts")) {
      throw new Error("工程类型不匹配")
    }
    if ("layers" in draft) {
      const files = new Map<string, Bitmap>()
      for (const file of snapshot.layerFiles ?? []) {
        const bytes = await objectBytes(session, file.objectId, file.sha256)
        files.set(file.sha256, { blob: new Blob([bytes], { type: "image/png" }), width: file.width, height: file.height })
      }
      attachImages(draft, files)
    }
    return draft
  }

  async function stage(session: Session, purpose: string, value: unknown, operation: string) {
    const bytes = value instanceof Blob ? new Uint8Array(await value.arrayBuffer()) :
      new TextEncoder().encode(JSON.stringify(value))
    const sha256 = await sha(bytes.buffer)
    const partCount = Math.ceil(bytes.length / chunk)
    const upload = await post<{ objectId: string }>("/editor-objects", {
      mime: value instanceof Blob ? value.type : "application/json", purpose, totalBytes: bytes.length, partCount, sha256,
    }, session, operation + ".stage")
    const path = "/editor-objects/" + upload.objectId
    for (let index = 0; index < partCount; index++) {
      const part = bytes.slice(index * chunk, (index + 1) * chunk)
      await http.put(url + path + "/parts/" + index, part.buffer, { signal: getSignal(), headers: {
        ...headers(session), "Content-Type": "application/octet-stream", "X-Part-SHA256": await sha(part.buffer),
        "Idempotency-Key": operation + ".part." + index,
      } })
    }
    return post<{ objectId: string; sha256: string }>(path + "/seal", { partCount, sha256 }, session, operation + ".seal")
  }

  async function uploadWorld(session: Session, file: File, models: Map<string, File>, poses?: File): Promise<World> {
    async function send(file: File, mime: string) {
      const { objectId, sha256 } = await stage(session, "truman", file.slice(0, file.size, mime), key())
      return { objectId, sha256 }
    }
    const durations = poses && await catalog(await poses.arrayBuffer())
    rehearsal(JSON.parse(await file.text()), durations)
    const library = poses && await send(poses, "application/vnd.fusion.poses+json")
    const scene = await send(file, "application/json")
    const attached = []
    for (const [path, model] of models) {
      attached.push({ path, ...await send(model, "model/gltf-binary") })
    }
    return { scene, models: attached, edits: [], ...(library && { library }) }
  }

  function worldBytes(session: Session, path: string, signal: AbortSignal) {
    const { documentId, revision } = session.snapshot
    return http.get<ArrayBuffer>(url + `/documents/${documentId}/revisions/${revision}/truman${path}`, {
      responseType: "arraybuffer", headers: headers(session), signal: AbortSignal.any([getSignal(), signal]),
    }).then(response => response.data)
  }

  async function worldScene(session: Session, world: World, signal: AbortSignal) {
    async function load(index: number, expected: string) {
      const data = await worldBytes(session, "/" + index, signal)
      if (await sha(data) !== expected) {
        throw new Error("场景或模型摘要不符，请核对文件")
      }
      return data
    }
    const source = await load(0, world.scene.sha256)
    const scene: Scene = JSON.parse(new TextDecoder().decode(source))
    const library = world.library && await load(17, world.library.sha256)
    const durations = library && await catalog(library)
    const data = rehearsal(scene, durations)
    const files = []
    for (const [i, model] of world.models.entries()) {
      files.push(await load(i + 1, model.sha256))
    }
    return { scene, durations, view: projection(scene, files, world, data, library) }
  }

  async function exportWorld(session: Session, original: boolean, signal: AbortSignal) {
    const bytes = await worldBytes(session, "-export?original=" + original, signal)
    return new Blob([bytes], { type: "application/zip" })
  }

  async function mediaFile(source: { mediaId: string; sha256: string }, signal: AbortSignal) {
    const access = await accessMedia(source.mediaId, true, signal)
    const url = resolveMediaUrl(access.url)
    if (!url || access.resourceId !== source.mediaId || !access.download) {
      throw new Error("请重新获取素材下载权限")
    }
    const response = await fetch(url, { signal: AbortSignal.any([signal, getSignal()]), redirect: "error" })
    if (!response.ok) {
      throw new Error("素材读取失败，请重新打开工程")
    }
    const bytes = await response.arrayBuffer()
    if (await sha(bytes) !== source.sha256) {
      throw new Error("素材与工程版本不一致，请核对原件")
    }
    return new Uint8Array(bytes)
  }

  async function artImage(session: Session, signal: AbortSignal, candidate?: { id: string; candidateHash: string }) {
    const { documentId, revision } = session.snapshot
    const path = candidate ? `/art/${candidate.id}/candidate` : `/documents/${documentId}/revisions/${revision}/art-mask`
    const response = await http.get<ArrayBuffer>(url + path, {
      responseType: "arraybuffer", signal: AbortSignal.any([signal, getSignal()]), headers: headers(session),
    })
    if (candidate && await sha(response.data) !== candidate.candidateHash) {
      throw new Error("候选图与重绘记录不一致，请重新打开工程")
    }
    return new Uint8Array(response.data)
  }

  async function artPatch(session: Session, file: File, operation: string) {
    const { documentId, revision, contentDigest } = session.snapshot
    const input = await stage(session, "art-patch", file, operation)
    return post(`/documents/${documentId}/art-patches`, {
      revision, digest: contentDigest, objectId: input.objectId, sha256: input.sha256, mode: "reference",
    }, session, operation)
  }

  async function storeFrame(session: Session, shotId: string, purpose: FramePurpose, image: Blob) {
    const operation = key()
    const { documentId, revision, contentDigest } = session.snapshot
    const file = await stage(session, "attachment", image, operation)
    return post<{ id: string }>(`/documents/${documentId}/previs-frames`, {
      revision, digest: contentDigest, shotId, purpose, objectId: file.objectId, sha256: file.sha256,
    }, session, operation)
  }

  async function frameFile(session: Session, id: string, digest: string, purpose: FramePurpose, cancel?: AbortSignal) {
    const signal = cancel ? AbortSignal.any([getSignal(), cancel]) : getSignal()
    const path = `/documents/${session.snapshot.documentId}/previs-frames/${id}`
    const response = await http.get<ArrayBuffer>(url + path, {
      responseType: "arraybuffer", signal, headers: headers(session),
    })
    if (await sha(response.data) !== digest) {
      throw new Error("视图摘要不匹配，请重新导出")
    }
    return new Blob([response.data], { type: isVideo(purpose) ? "video/mp4" : "image/png" })
  }

  async function save(session: Session, draft: Draft, operationId: string, archiveBody?: Blob) {
    const { snapshot } = session
    if ("layers" in draft) {
      let index = 0
      for (const [digest, image] of layerImages(draft)) {
        if (!snapshot.layerFiles?.some(file => file.sha256 === digest)) {
          const uploaded = await stage(session, "art-layer", image.blob, operationId + ".layer." + index++)
          if (uploaded.sha256 !== digest) {
            throw new Error("图层原件与草稿不一致，请重新选择图片")
          }
        }
      }
    }
    const file = await stage(session, "document", archiveBody ?? draft, operationId)
    return post<Snapshot>("/documents/" + snapshot.documentId + "/revisions", {
      operationId, expectedRevision: snapshot.revision, baseObjectVersions: snapshot.baseRefs,
      draftObjectId: file.objectId, contentDigest: file.sha256,
    }, session, operationId)
  }

  async function submit(session: Session, draft: Draft) {
    if (!("shots" in draft) && !("lines" in draft)) {
      throw new Error("请选择预演或剧本工程")
    }
    const { snapshot } = session
    const operation = key()
    const kind = "lines" in draft ? "writing.change" : "previs.change"
    const file = await stage(session, "change", "lines" in draft ? {
      schema: 1, kind, scene: snapshot.subject, writingObjectId: snapshot.payloadId, contentDigest: snapshot.contentDigest,
    } : {
      schema: 1, kind, scene: snapshot.subject, timing: session.timing,
      previsObjectId: snapshot.payloadId, shots: draft.shots,
    }, operation)
    return post("/editor-proposals", {
      documentId: snapshot.documentId, revision: snapshot.revision, kind,
      expectedTargets: snapshot.baseRefs, changeObjectId: file.objectId, changeDigest: file.sha256,
    }, session, operation)
  }

  function sessionAction(session: Session, action: "CLOSE" | "RENEW") {
    return post("/editor-sessions/" + session.sessionId + "/actions", { epoch: session.epoch, action })
  }
  function analysis(session: Session): AnalysisPort {
    const { revision, media, documentId } = session.snapshot
    const source = media[0]
    return {
      start: () => post<Job>("/editor-jobs/analysis", { revision, source, kind: "detect.cuts" }, session),
      cancel: job => post<Job>("/editor-jobs/" + job.id + "/cancel", {
        expectedRevision: job.revision, reason: "停止检测",
      }),
      lookup: async () => {
        const page = await get<{ items: Job[] }>("/editor-jobs?documentId=" + documentId)
        return page.items.find(job => job.inputRevision === revision &&
          ["SUCCEEDED", "RUNNING", "QUEUED"].includes(job.state)) ??
          page.items.find(job => job.inputRevision === revision)
      },
      read: async job => {
        if (job.inputRevision !== revision || !job.resultObjectId) {
          throw new Error("分析结果与工程版本不符")
        }
        const response = await http.get<ArrayBuffer>(url + "/editor-objects/" + job.resultObjectId + "/content", {
          signal: getSignal(), responseType: "arraybuffer", headers: { ...headers(session), Range: "bytes=0-4194303" },
        })
        if (response.status !== 206 || response.headers.etag !== '"' + await sha(response.data) + '"') {
          throw new Error("分析结果摘要无效")
        }
        const index: Index = JSON.parse(new TextDecoder().decode(response.data))
        if (index.source.mediaId !== source.mediaId || index.source.sha256 !== source.sha256 ||
            index.source.version !== source.version) {
          throw new Error("原片已变化，请重新核对")
        }
        return index
      },
    }
  }
  return { get, post, content, save, submit, sessionAction, analysis, storeFrame, frameFile,
    uploadWorld, worldScene, exportWorld, documentBytes, artImage, mediaFile, artPatch }
}
export type EditorApi = ReturnType<typeof editorApi>
