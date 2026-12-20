import { cameraSheet } from "./staging"
import type { FramePurpose } from "./frame"
import type { Previs, Snapshot, Timing } from "./types"

export type AttachmentIndex = {
  documentId: string; revision: number; digest: string
  items: { id: string; purpose: FramePurpose; shotId: string; sha256: string }[]
}
function timecode(frame: number) {
  const seconds = Math.floor(frame / 24)
  return [Math.floor(seconds / 3600), Math.floor(seconds / 60) % 60, seconds % 60, frame % 24]
    .map(n => String(n).padStart(2, "0")).join(":")
}

export function preparePackage(snapshot: Snapshot, timing: Timing, draft: Previs, index: AttachmentIndex,
  purpose: FramePurpose, first: number, last: number, edl: boolean) {
  const { documentId, revision, contentDigest } = snapshot
  if (documentId !== index.documentId || revision !== index.revision || contentDigest !== index.digest) {
    throw new Error("预演版本已变化，请重新选择")
  }
  if (!Number.isInteger(first) || !Number.isInteger(last) || first < 0 || last >= draft.shots.length || last < first) {
    throw new Error("请选择连续的镜头范围")
  }
  const video = ["MOTION", "SCENE_MOTION", "REVIEW", "SCENE_REVIEW"].includes(purpose)
  if (edl && (!video || last - first >= 999)) {
    throw new Error("剪辑表需要 1 至 999 个连续的视频片段")
  }
  const byShot = new Map<string, AttachmentIndex["items"][number]>()
  for (const item of index.items) {
    if (item.purpose === purpose) {
      if (byShot.has(item.shotId)) {
        throw new Error("同一镜头有多份同类附件，请核对版本")
      }
      byShot.set(item.shotId, item)
    }
  }
  const sheet = cameraSheet(draft, documentId, revision, contentDigest)
  const lines = ["TITLE: FUSION PREVIS " + purpose + " V" + revision, "FCM: NON-DROP FRAME", ""]
  const events = sheet.shots.slice(first, last + 1).map((shot, i) => {
    const id = shot.shot.id
    const frame = byShot.get(id)
    const order = first + i + 1
    if (!frame) {
      throw new Error("请先为第 " + order + " 镜导出所选类型的附件")
    }
    const reel = "P" + String(order).padStart(7, "0")
    const file = reel + (video ? ".mp4" : ".png")
    if (edl) {
      const start = shot.startMs * 24 / 1000
      const end = shot.endMs * 24 / 1000
      if (!Number.isInteger(start) || !Number.isInteger(end) || end >= 23 * 3600 * 24) {
        throw new Error("第 " + order + " 镜无法按 24 帧时码精确表示，请取消剪辑表或调整镜头范围")
      }
      const times = [0, end - start, 86400 + start, 86400 + end].map(timecode)
      lines.push(String(i + 1).padStart(3, "0") + "  " + reel + " V     C        " + times.join(" "),
        "* FROM CLIP NAME: " + file, "* SHA256: " + frame.sha256, "")
    }
    return { ...shot, order, file, frameId: frame.id, sha256: frame.sha256 }
  })
  lines.push("* PREVIS ONLY: 24 FPS", "* DOCUMENT SHA256: " + contentDigest, "")
  return {
    manifest: { ...sheet, purpose, timing, shots: events, range: [first + 1, last + 1] },
    edl: edl ? lines.join("\r\n") : undefined,
  }
}
