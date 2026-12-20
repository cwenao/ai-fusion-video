import { bitmap, imageDigest, checkCapacity, type Bitmap } from "@/lib/editor/art-layers"
import { unzipSync } from "fflate"
import type { Snapshot } from "@/lib/editor/types"

const mib = 1024 * 1024
const limits = new Map([
  ["plan.json", mib], ["layers.json", 8 * mib], ["source.png", 100 * mib], ["source.jpg", 100 * mib],
  ["mask.png", 72 * mib], ["guide.png", 72 * mib],
])

// 仅接受分层包导出器生成的无压缩、无注释 ZIP。辅助图不参与导入，不展开任意压缩数据。
function unpack(data: Uint8Array<ArrayBuffer>) {
  const footer = new DataView(data.buffer, data.length - 22)
  const count = footer.getUint16(10, true)
  const offset = footer.getUint32(16, true)
  if (footer.getUint32(0, true) !== 0x06054b50 || footer.getUint32(4, true) !== 0 ||
    footer.getUint16(8, true) !== count || count < 3 || count > 13 || footer.getUint16(20, true) !== 0 ||
    offset + footer.getUint32(12, true) !== data.length - 22) {
    throw new Error("分层包目录无效")
  }
  const names = new Set<string>()
  const layers = new Set<string>()
  let total = 0
  const files = unzipSync(data, {
    filter({ name, compression, size, originalSize }) {
      total += size
      const image = /^layers\/([a-f0-9]{64})\.png$/.exec(name)
      if (image) {
        layers.add(image[1])
      }
      const limit = image ? 8 * mib : limits.get(name)
      if (!limit || names.has(name) || compression !== 0 || size !== originalSize ||
        size < 1 || size > limit || total > offset) {
        throw new Error("分层包内容无效")
      }
      names.add(name)
      return name !== "mask.png" && name !== "guide.png"
    },
  })
  if (!names.has("plan.json") || !names.has("layers.json") || names.has("source.png") === names.has("source.jpg")) {
    throw new Error("缺少工程文件或原图")
  }
  const original = names.has("source.png") ? "source.png" : "source.jpg"
  const utf8 = new TextDecoder("utf-8", { fatal: true })
  const plan = JSON.parse(utf8.decode(files["plan.json"]))
  const draft = JSON.parse(utf8.decode(files["layers.json"]))
  if (draft?.schema !== 1 || !Array.isArray(draft.layers)) {
    throw new Error("美术工程正文无效")
  }
  if (!plan || plan.original !== original || !Number.isSafeInteger(plan.revision) || plan.revision < 0 ||
      typeof plan.contentDigest !== "string") {
    throw new Error("无法识别分层包版本")
  }
  const expected = new Set<string>()
  for (const layer of draft.layers) {
    if (["background", "image", "text"].includes(layer.kind)) {
      expected.add(layer.sha256)
    }
  }
  if (layers.size !== expected.size || layers.size > 8 || (plan.layerFiles?.length ?? 0) !== layers.size) {
    throw new Error("图层原件数量与清单不一致")
  }
  const images = new Map<string, Bitmap>()
  for (const sha of expected) {
    const ref = plan.layerFiles[images.size]
    const path = "layers/" + sha + ".png"
    if (!layers.has(sha) || ref.sha256 !== sha || ref.file !== path) {
      throw new Error("图层原件与清单不一致")
    }
    const image = bitmap(files[path].slice())
    if (ref.width !== image.width || ref.height !== image.height) {
      throw new Error("图层尺寸不一致")
    }
    images.set(sha, image)
  }
  checkCapacity(images)
  return { source: files[original], bytes: files["layers.json"], plan, images }
}

export async function readArtArchive(file: Blob, snapshot: Snapshot) {
  if (file.size < 22 || file.size > 256 * mib) {
    throw new Error("请选择 256 MiB 以内的美术分层包")
  }
  let archive
  try {
    archive = unpack(new Uint8Array(await file.arrayBuffer()))
  } catch {
    throw new Error("分层包不完整或格式不符，请使用直接下载的 ZIP 文件")
  }
  const { source, bytes, plan, images } = archive
  const current = snapshot.media[0]
  if (plan.subject?.kind !== snapshot.subject.kind || plan.subject?.id !== snapshot.subject.id ||
      plan.source?.mediaId !== current.mediaId || plan.source?.version !== current.version ||
      plan.source?.sha256 !== current.sha256) {
    throw new Error("造型或原图版本不一致，请从对应资产打开个人分支")
  }
  if (await imageDigest(source) !== current.sha256 || await imageDigest(bytes) !== plan.contentDigest) {
    throw new Error("原图或工程已损坏，请重新下载分层包")
  }
  for (const [hash, file] of images) {
    if (await imageDigest(new Uint8Array(await file.blob.arrayBuffer())) !== hash) {
      throw new Error("图层原件已损坏，请重新下载分层包")
    }
  }
  if (snapshot.contentDigest === plan.contentDigest) {
    throw new Error("当前分支已是相同内容，无需导入")
  }
  // 只提交原始正文，由现有封存校验检查结构、画幅、蒙版和链接。外部清单不能指定写入对象。
  return { images, body: new Blob([bytes.slice()], { type: "application/json" }), revision: plan.revision as number }
}
