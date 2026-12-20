// Toonflow-app 2112d7cd · terrainPaint.ts 的单段 gzip 与双材质笔刷格式，MIT。
import { Gunzip } from "three/examples/jsm/libs/fflate.module.js"
import {
  ConeGeometry, CylinderGeometry, DataTexture, InstancedMesh, LinearFilter, LinearMipmapLinearFilter,
  Matrix4, MeshStandardMaterial, type Color, type Group,
} from "three"
import type { Landscape } from "./landscape"

export type Paint = { segments: number; data: string; styles?: { surface: number; color: string }[] }
const crcTable = Uint32Array.from({ length: 256 }, (_, value) => {
  for (let i = 0; i < 8; i++) {
    value = value & 1 ? 0xedb88320 ^ (value >>> 1) : value >>> 1
  }
  return value
})

function decode({ data, segments }: Paint) {
  const packed = Uint8Array.from(atob(data), c => c.charCodeAt(0))
  const trailer = new DataView(packed.buffer, packed.length - 8)
  const length = (segments + 1) ** 2 * 4
  if (packed[0] !== 31 || packed[1] !== 139 || packed[2] !== 8 || packed[3] !== 0 ||
      trailer.getUint32(4, true) !== length || packed.length > length + 65536) {
    throw new Error("地表笔刷格式或尺寸不符")
  }
  const pixels = new Uint8Array(length)
  let offset = 0
  const gzip = new Gunzip(chunk => {
    if (offset + chunk.length > length) {
      throw new Error("地表笔刷超出画幅")
    }
    pixels.set(chunk, offset)
    offset += chunk.length
  })
  gzip.onmember = () => {
    throw new Error("地表笔刷包含多段压缩数据")
  }
  for (let i = 0; i < packed.length; i += 512) {
    gzip.push(packed.subarray(i, i + 512), i + 512 >= packed.length)
  }
  let crc = 0xffffffff
  for (const value of pixels) {
    crc = crcTable[(crc ^ value) & 255] ^ (crc >>> 8)
  }
  if (offset !== length || ((crc ^ 0xffffffff) >>> 0) !== trailer.getUint32(0, true)) {
    throw new Error("地表笔刷内容不完整")
  }
  return pixels
}

// 按地形的三角剖分插值底色，再按原笔刷分辨率混合，避免小笔触丢在两个网格顶点之间。
export function terrainTexture(paint: Paint, colors: Color[], segments: number, base: number[]) {
  const pixels = decode(paint)
  const styles = (paint.styles?.map(item => colors[item.surface].clone().set(item.color)) ?? colors)
    .map(color => color.toArray())
  const stride = segments + 1
  const edge = paint.segments + 1
  for (let i = 0; i < pixels.length; i += 4) {
    const first = styles[pixels[i]]
    const last = styles[pixels[i + 1]]
    if (!first || !last) {
      throw new Error("地表笔刷材质不存在")
    }
    const alpha = pixels[i + 3] / 255
    const weight = pixels[i + 2] / 255
    const x = (i / 4 % edge) * segments / paint.segments
    const z = Math.floor(i / 4 / edge) * segments / paint.segments
    const col = Math.min(segments - 1, Math.floor(x))
    const row = Math.min(segments - 1, Math.floor(z))
    const u = x - col
    const v = z - row
    const start = 3 * (row * stride + col)
    for (let k = 0; k < 3; k++) {
      const a = start + k
      const b = a + stride * 3
      const ground = u + v <= 1 ? (1 - u - v) * base[a] + u * base[a + 3] + v * base[b] :
        (u + v - 1) * base[b + 3] + (1 - u) * base[b] + (1 - v) * base[a + 3]
      pixels[i + k] = Math.round(255 * (ground * (1 - alpha) + (first[k] * (1 - weight) + last[k] * weight) * alpha))
    }
    pixels[i + 3] = 255
  }
  const map = new DataTexture(pixels, edge, edge)
  map.generateMipmaps = true
  map.minFilter = LinearMipmapLinearFilter
  map.magFilter = LinearFilter
  map.needsUpdate = true
  return map
}

// 植被按固定格点抖动布置，跳播、重开与导出共用相同树位。
export function forest(root: Group, field: Landscape, height: (field: Landscape, x: number, z: number) => number | undefined) {
  const { surfaces, size, segments } = field
  if (!surfaces.includes(3)) {
    return
  }
  const grid = Math.min(64, Math.ceil(size / 3))
  const trees = []
  for (let i = 0; i < grid ** 2; i++) {
    const u = (i % grid + 0.5 + Math.sin(517 * i) * 0.35) / grid
    const v = (Math.floor(i / grid) + 0.5 + Math.cos(73 * i) * 0.35) / grid
    const vertex = Math.round(v * segments) * (segments + 1) + Math.round(u * segments)
    if (surfaces[vertex] === 3) {
      const x = (u - 0.5) * size
      const z = (v - 0.5) * size
      trees.push({ x, y: height(field, x, z)!, z, scale: 0.85 + 0.3 * Math.sin(59 * i) })
    }
  }
  if (!trees.length) {
    return
  }
  for (const [geometry, color, rise] of [
    [new CylinderGeometry(0.09, 0.17, 1.5, 6), "#64442f", 0.68],
    [new ConeGeometry(0.96, 2.9, 8), "#3f6940", 2.25],
  ] as const) {
    const layer = new InstancedMesh(geometry, new MeshStandardMaterial({ color }), trees.length)
    trees.forEach(({ x, y, z, scale }, i) => {
      layer.setMatrixAt(i, new Matrix4().makeScale(scale, scale, scale).setPosition(x, y + scale * rise, z))
    })
    root.add(layer)
  }
}
