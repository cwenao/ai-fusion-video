import type { ArtDraft, Layer, Rect } from "./types"

// 图片随内存草稿和撤销记录保存。JSON 只写摘要，不包含二进制、临时地址或对象编号。
export class ArtFileError extends Error {}
export const raster = Symbol("art-layer")
export type Bitmap = { blob: Blob; width: number; height: number }
export type Caption = { text: string; color: string; size: number }
export type RasterLayer = { sha256: string; [raster]: Bitmap } & (
  { kind: "image" | "background" } | { kind: "text"; caption: Caption }
)
export type LayerFile = { objectId: string; sha256: string; bytes: number; width: number; height: number }

export function layerImages(draft: ArtDraft) {
  const files = new Map<string, Bitmap>()
  for (const layer of draft.layers) {
    if ("sha256" in layer) {
      files.set(layer.sha256, layer[raster])
    }
  }
  return files
}

export function attachImages(draft: ArtDraft, files: Map<string, Bitmap>) {
  for (const layer of draft.layers) {
    if ("sha256" in layer) {
      const image = files.get(layer.sha256)
      if (!image) {
        throw new ArtFileError("缺少图层原件，请核对版本")
      }
      layer[raster] = image
    }
  }
}

export function checkCapacity(files: Map<string, Bitmap>) {
  let bytes = 0
  let pixels = 0
  for (const { blob, width, height } of files.values()) {
    bytes += blob.size
    pixels += width * height
  }
  if (files.size > 8 || bytes > 32 * 1024 * 1024 || pixels > 33554432) {
    throw new ArtFileError("最多保存 8 份图层原件，合计不超过 32 MiB 和 3355 万像素")
  }
}

// 承接 Toonflow videoOverlay.ts 的中心和边距规则，按裁区原点平移并统一为整数像素。
export const anchors = ["左上", "上中", "右上", "左中", "居中", "右中", "左下", "下中", "右下"]
export function alignLayer(frame: Rect, layer: Pick<Rect, "w" | "h">, index: number) {
  function offset(space: number, edge: number) {
    const pad = Math.min(16, space / 2)
    return Math.round(edge === 0 ? pad : edge === 1 ? space / 2 : space - pad)
  }
  return {
    x: frame.x + offset(frame.w - layer.w, index % 3),
    y: frame.y + offset(frame.h - layer.h, Math.floor(index / 3)),
  }
}

export function fitLayer(frame: Rect, width: number, height: number, stretch: boolean) {
  const scale = Math.min(frame.w / width, frame.h / height, stretch ? Infinity : 1)
  const size = { w: Math.max(1, Math.round(width * scale)), h: Math.max(1, Math.round(height * scale)) }
  return { ...size, ...alignLayer(frame, size, 4) }
}

// 背景在原图之下，其他图层在原图之上。排序只交换同侧的两个图层。
export function neighbor(layers: Layer[], index: number, delta: number) {
  const background = layers[index].kind === "background"
  for (let i = index + delta; i >= 0 && i < layers.length; i += delta) {
    if ((layers[i].kind === "background") === background) {
      return i
    }
  }
  return -1
}

export async function imageDigest(bytes: Uint8Array) {
  // 图层文件和导入包均从普通 ArrayBuffer 读取，不复制整张原图。
  const result = await crypto.subtle.digest("SHA-256", bytes as Uint8Array<ArrayBuffer>)
  return Array.from(new Uint8Array(result), n => n.toString(16).padStart(2, "0")).join("")
}

export function bitmap(bytes: Uint8Array<ArrayBuffer>): Bitmap {
  const data = new DataView(bytes.buffer, bytes.byteOffset, bytes.length)
  if (bytes.length < 33 || bytes.length > 8 * 1024 * 1024 || data.getBigUint64(0) !== BigInt("0x89504e470d0a1a0a") ||
      data.getUint32(12) !== 0x49484452) {
    throw new ArtFileError("请选择 8 MiB 以内的 PNG 图层")
  }
  const width = data.getUint32(16)
  const height = data.getUint32(20)
  if (!width || width > 4096 || !height || height > 4096) {
    throw new ArtFileError("图层边长应为 1 至 4096 像素")
  }
  for (let offset = 8; offset + 12 <= bytes.length; offset += data.getUint32(offset) + 12) {
    const type = data.getUint32(offset + 4)
    if (type === 0x6163544c || type === 0x65584966) {
      throw new ArtFileError("请使用不含动画和方向信息的静态 PNG 图层")
    }
  }
  return { blob: new Blob([bytes], { type: "image/png" }), width, height }
}
