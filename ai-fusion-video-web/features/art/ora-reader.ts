import { ArtFileError, bitmap, checkCapacity, imageDigest, raster, type Bitmap } from "@/lib/editor/art-layers"
import type { Layer } from "@/lib/editor/types"

type Entry = { data: Uint8Array<ArrayBuffer>; size: number; crc: number; method: number }
const mib = 1024 * 1024
const utf8 = new TextDecoder("utf-8", { fatal: true })
const crcTable = Uint32Array.from({ length: 256 }, (_, i) => {
  let n = i
  for (let bit = 0; bit < 8; bit++) {
    n = (n >>> 1) ^ ((n & 1) ? 0xedb88320 : 0)
  }
  return n
})

function check(condition: unknown): asserts condition {
  if (!condition) {
    throw new ArtFileError("分层文件损坏或格式不支持，请重新导出 OpenRaster 文件")
  }
}

// 只在内存内读取指定条目。限定真实输出字节数，不根据不受信任的压缩头直接解压整个文件。
async function extract(entry: Entry, limit: number) {
  check(entry.size > 0 && entry.size <= limit)
  let data = entry.data
  if (entry.method === 8) {
    const stream = new Blob([data]).stream().pipeThrough(new DecompressionStream("deflate-raw"))
    const output = new Uint8Array(entry.size)
    let offset = 0
    const reader = stream.getReader()
    try {
      for (;;) {
        const { done, value } = await reader.read()
        if (done) {
          break
        }
        check(offset + value.length <= entry.size)
        output.set(value, offset)
        offset += value.length
      }
    } finally {
      await reader.cancel()
    }
    check(offset === entry.size)
    data = output
  }
  check(data.length === entry.size)
  let crc = 0xffffffff
  for (const byte of data) {
    crc = (crc >>> 8) ^ crcTable[(crc ^ byte) & 255]
  }
  check(((crc ^ 0xffffffff) >>> 0) === entry.crc)
  return data
}

function entries(buffer: ArrayBuffer) {
  const file = new DataView(buffer)
  const u32 = (offset: number) => file.getUint32(offset, true)
  const u16 = (offset: number) => file.getUint16(offset, true)
  const text = (offset: number, size: number) => utf8.decode(new Uint8Array(buffer, offset, size))
  const footer = buffer.byteLength - 22
  const count = u16(footer + 10)
  const start = u32(footer + 16)
  check(u32(footer) === 0x06054b50 && u32(footer + 4) === 0 && u16(footer + 8) === count &&
    count >= 3 && count <= 128 && u16(footer + 20) === 0 && start + u32(footer + 12) === footer)
  const files = new Map<string, Entry>()
  const ranges: { from: number; to: number }[] = []
  let at = start
  for (let i = 0; i < count; i++) {
    const local = u32(at + 42)
    const method = u16(at + 10)
    const length = u16(at + 28)
    const compressed = u32(at + 20)
    const name = text(at + 46, length)
    check(u32(at) === 0x02014b50 && u32(local) === 0x04034b50 && (u16(at + 8) & 1) === 0 &&
      (method === 0 || method === 8) && method === u16(local + 8) && u16(local + 26) === length &&
      name === text(local + 30, length) && !files.has(name) && u16(at + 34) === 0)
    const flags = u16(at + 8)
    check(flags === u16(local + 6) && (flags & ~0x080e) === 0)
    if (!(flags & 8)) {
      check(u32(local + 14) === u32(at + 16) && u32(local + 18) === compressed && u32(local + 22) === u32(at + 24))
    }
    const offset = local + 30 + length + u16(local + 28)
    check(offset + compressed <= start)
    check(!ranges.some(span => local < span.to && offset + compressed > span.from))
    ranges.push({ from: local, to: offset + compressed })
    if (name === "mimetype") {
      check(method === 0 && local === 0)
    }
    files.set(name, {
      method, data: new Uint8Array(buffer, offset, compressed), size: u32(at + 24), crc: u32(at + 16),
    })
    at += 46 + length + u16(at + 30) + u16(at + 32)
  }
  check(at === footer)
  return files
}

function mode(element: Element) {
  const value = element.getAttribute("composite-op")
  const visibility = element.getAttribute("visibility") ?? "visible"
  const opacity = element.getAttribute("opacity") ?? "1"
  if (value !== null && value !== "svg:src-over" || !["visible", "hidden"].includes(visibility) ||
      !/^(0(\.\d+)?|1(\.0+)?)$/.test(opacity)) {
    throw new ArtFileError("请使用正常混合模式并检查图层的不透明度")
  }
  return { visible: visibility === "visible", opacity: Math.round(Number(opacity) * 100) }
}

async function decode(file: File, width: number, height: number, background: boolean) {
  const files = entries(await file.arrayBuffer())
  const type = files.get("mimetype")
  const stack = files.get("stack.xml")
  check(type && stack && utf8.decode(await extract(type, 32)) === "image/openraster")
  const xml = utf8.decode(await extract(stack, 128 * 1024))
  check(!/<!|<\?(?!xml\s)/i.test(xml))
  const image = new DOMParser().parseFromString(xml, "application/xml").documentElement
  check(image.tagName === "image" && image.childElementCount === 1)
  if (Number(image.getAttribute("w")) !== width || Number(image.getAttribute("h")) !== height) {
    throw new ArtFileError("画幅不一致，请使用 " + width + " × " + height + " 像素的分层文件")
  }
  const root = image.children[0]
  const group = mode(root)
  if (root.tagName !== "stack" || !group.visible || group.opacity !== 100 || Number(root.getAttribute("x")) !== 0 ||
      Number(root.getAttribute("y")) !== 0 || !root.children.length || root.children.length > 32) {
    throw new ArtFileError("请使用包含 1 至 32 个普通图层的平面图层栈")
  }
  const layers: Layer[] = []
  const images = new Map<string, Bitmap>()
  let total = 0
  for (const element of Array.from(root.children).reverse()) {
    const path = element.getAttribute("src")
    if (element.tagName !== "layer" || element.childElementCount || !path || !/^data\/[\w.-]+\.png$/i.test(path)) {
      throw new ArtFileError("请先栅格化分组、蒙版和矢量图层")
    }
    const entry = files.get(path)
    check(entry)
    total += entry.size
    check(total <= 32 * mib)
    const bytes = await extract(entry, 8 * mib)
    const sha256 = await imageDigest(bytes)
    const original = bitmap(bytes)
    const x = Number(element.getAttribute("x"))
    const y = Number(element.getAttribute("y"))
    const w = original.width
    const h = original.height
    if (![x, y].every(Number.isInteger) || x < 0 || y < 0 || x + w > width || y + h > height) {
      throw new ArtFileError("图层超出原图，请先裁到画布以内")
    }
    images.set(sha256, original)
    checkCapacity(images)
    const decoded = await createImageBitmap(original.blob)
    decoded.close()
    layers.push({ x, y, w, h, kind: background ? "background" : "image", ...mode(element), sha256, [raster]: original })
  }
  return layers
}

export async function readOra(file: File, width: number, height: number, background: boolean) {
  if (file.size < 22 || file.size > 128 * mib) {
    throw new ArtFileError("请选择 128 MiB 以内的 OpenRaster 文件")
  }
  try {
    return await decode(file, width, height, background)
  } catch (error) {
    if (error instanceof ArtFileError) {
      throw error
    }
    throw new ArtFileError("无法读取图层，请核对压缩格式和 PNG 文件")
  }
}
