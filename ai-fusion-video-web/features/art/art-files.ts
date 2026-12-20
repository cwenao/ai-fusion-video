import { strToU8, zipSync, type Zippable } from "fflate"
import type { EditorApi } from "@/lib/api/production/editor"
import type { ArtDraft, Session } from "@/lib/editor/types"
import { layerImages } from "@/lib/editor/art-layers"
import { artManifest } from "./direction"

type Pixels = Uint8Array<ArrayBuffer>

function png(canvas: HTMLCanvasElement) {
  return new Promise<Blob>((resolve, reject) => {
    canvas.toBlob(blob => {
      if (blob) {
        resolve(blob)
      } else {
        reject(new Error("图片编码失败，请重新导出"))
      }
    }, "image/png")
  })
}

async function pixels(bytes: Pixels, draft: ArtDraft) {
  const { width, height } = draft
  const bitmap = await createImageBitmap(new Blob([bytes]))
  try {
    if (bitmap.width !== width || bitmap.height !== height) {
      throw new Error("图片宽高与工程不一致，请核对原图方向")
    }
    const canvas = document.createElement("canvas")
    canvas.width = width
    canvas.height = height
    const context = canvas.getContext("2d", { willReadFrequently: true })!
    context.drawImage(bitmap, 0, 0)
    return context
  } finally {
    bitmap.close()
  }
}

// 标注图仅供参考图引导。输出蒙版直接使用后端合成时的灰度覆盖率，擦除和笔画边缘与导出一致。
async function guide(source: Pixels, mask: Pixels, draft: ArtDraft) {
  const original = await pixels(source, draft)
  const ink = await pixels(mask, draft)
  const { width, height } = draft
  const selection = ink.getImageData(0, 0, width, height)
  const data = selection.data
  let drawn = false
  for (let i = 0; i < data.length; i += 4) {
    const alpha = data[i]
    if (alpha) {
      drawn = true
    }
    data[i] = 255
    data[i + 1] = 0
    data[i + 2] = 0
    data[i + 3] = Math.round(alpha * 0.62)
  }
  if (!drawn) {
    return null
  }
  ink.putImageData(selection, 0, 0)
  original.drawImage(ink.canvas, 0, 0)
  return new Uint8Array(await (await png(original.canvas)).arrayBuffer())
}

export async function artArchive(api: EditorApi, session: Session, draft: ArtDraft, signal: AbortSignal) {
  const { snapshot } = session
  const source = await api.mediaFile(snapshot.media[0], signal)
  const original = source[0] === 0x89 ? "source.png" : "source.jpg"
  const files: Zippable = {
    [original]: source,
    "layers.json": new Uint8Array(await api.documentBytes(session, snapshot)),
  }
  for (const [hash, image] of layerImages(draft)) {
    files["layers/" + hash + ".png"] = new Uint8Array(await image.blob.arrayBuffer())
  }
  if (draft.retouch) {
    const mask = await api.artImage(session, signal)
    const annotated = await guide(source, mask, draft)
    files["mask.png"] = mask
    if (annotated) {
      files["guide.png"] = annotated
    }
  }
  const plan = artManifest(snapshot, draft, original, !!files["guide.png"])
  files["plan.json"] = strToU8(JSON.stringify(plan, null, 2))
  signal.throwIfAborted()
  const packed = zipSync(files, { level: 0 })
  if (packed.length > 256 * 1024 * 1024) {
    throw new Error("分层包超过 256 MiB，请减少图层或缩小原件")
  }
  const blob = new Blob([packed.slice()], { type: "application/zip" })
  downloadArt(blob, `美术工程-${snapshot.subject.id}-v${snapshot.revision}.zip`)
  return plan
}

export function downloadArt(blob: Blob, name: string) {
  const link = document.createElement("a")
  link.download = name
  link.href = URL.createObjectURL(blob)
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 1000)
}

export async function comparison(api: EditorApi, session: Session, draft: ArtDraft, signal: AbortSignal,
  candidate: { id: string; candidateHash: string; mediaId?: string }, output: { mediaId: string; sha256: string }) {
  const source = await api.mediaFile(session.snapshot.media[0], signal)
  const rendered = await api.mediaFile(output, signal)
  const raw = candidate.mediaId ?
    await api.mediaFile({ mediaId: candidate.mediaId, sha256: candidate.candidateHash }, signal) :
    await api.artImage(session, signal, candidate)
  const mask = await api.artImage(session, signal)
  signal.throwIfAborted()
  const { width, height } = draft
  const original = await pixels(source, draft)
  const before = original.getImageData(0, 0, width, height)
  const after = (await pixels(raw, draft)).getImageData(0, 0, width, height).data
  const matte = (await pixels(mask, draft)).getImageData(0, 0, width, height).data
  for (let i = 0; i < before.data.length; i += 4) {
    const data = before.data
    const changed = !matte[i] && (data[i] !== after[i] || data[i + 1] !== after[i + 1] ||
      data[i + 2] !== after[i + 2] || data[i + 3] !== after[i + 3])
    if (changed) {
      data[i] = 255
      data[i + 1] = 45
      data[i + 2] = 65
      data[i + 3] = 255
    } else {
      data[i + 3] = Math.round(data[i + 3] * 0.4)
    }
  }
  original.putImageData(before, 0, 0)
  return [new Blob([source]), new Blob([raw], { type: "image/png" }), await png(original.canvas),
    new Blob([rendered], { type: "image/png" })]
}
