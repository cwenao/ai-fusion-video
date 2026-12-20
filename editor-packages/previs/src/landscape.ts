// Toonflow-app 2112d7cd · terrainModel.ts / terrainSurfaces.ts。MIT，见 ../Toonflow.LICENSE。
import { terrainTexture, forest, type Paint } from "./surface-paint"
import { BufferGeometry, Color, DoubleSide, Float32BufferAttribute, Group, Mesh, MeshStandardMaterial } from "three"

export type Landscape = {
  size: number
  segments: number
  heights: number[]
  surfaces: number[]
  surfacePaint?: Paint
  surfaceColors?: Record<string, string>
  surfaceBlend?: { surfaces: number[]; weights: number[] }
  waterLevels?: (number | null)[]
  waterColors?: Record<string, string>
}

const colors = [
  "#98ad7c", "#8d9084", "#718d86", "#687f51", "#d6b777", "#b5a28b", "#dcebf0", "#a9aba7",
  "#625043", "#a48561", "#b9714d", "#dcc89b", "#aaa59a", "#858a88", "#45494b", "#9aa39f",
  "#aa7258", "#eff2ed", "#657953", "#b8ad76", "#4c4034", "#967149", "#8e9791", "#465440",
  "#d7d4bd", "#b39473", "#8c8e89", "#9c7954", "#c7cbc7", "#b5b3a8", "#655e5a", "#b5966e",
  "#e0ded0", "#a99476", "#4a4a45", "#93908a", "#8b8f70", "#a6b4b4", "#f2f4f8", "#cbd7df",
  "#adbccb", "#46d9ed", "#8cafff", "#7a8991", "#343c48", "#98f0c0", "#9d76a8", "#6f7c87",
  "#345b9c", "#dce0d6", "#96745c", "#ff642f", "#48415f", "#bc78ff", "#76b899", "#4ebcb7",
  "#66c8ff", "#686b72", "#b7a3bc",
]

// 顶点沿 +X、+Z 排列，每格沿右上至左下的对角线剖分。高度查询与着色共用同一三角面。
export function elevation(field: Landscape, x: number, z: number) {
  const { size, segments, heights } = field
  if (Math.abs(x) > size / 2 || Math.abs(z) > size / 2) {
    return
  }
  const gx = (x / size + 0.5) * segments
  const gz = (z / size + 0.5) * segments
  const column = Math.min(segments - 1, Math.floor(gx))
  const row = Math.min(segments - 1, Math.floor(gz))
  const u = gx - column
  const v = gz - row
  const a = row * (segments + 1) + column
  const b = a + segments + 1
  return u + v <= 1 ?
    heights[a] * (1 - u - v) + heights[a + 1] * u + heights[b] * v :
    heights[b + 1] * (u + v - 1) + heights[b] * (1 - u) + heights[a + 1] * (1 - v)
}

export function landscape(field: Landscape) {
  const { size, segments, heights, surfaces, surfaceBlend, waterLevels } = field
  const root = new Group()
  const palette = colors.map((color, index) => new Color(field.surfaceColors?.[index] ?? color))
  const positions: number[] = []
  const tones: number[] = []
  const water: number[] = []
  const waterTones: number[] = []
  const solid: number[] = []
  const liquid: number[] = []
  const wet: boolean[] = []
  const stride = segments + 1
  for (const [i, height] of heights.entries()) {
    const x = (i % stride / segments - 0.5) * size
    const z = (Math.floor(i / stride) / segments - 0.5) * size
    positions.push(x, height, z)
    const color = palette[surfaces[i]].clone()
    if (surfaceBlend) {
      color.lerp(palette[surfaceBlend.surfaces[i]], surfaceBlend.weights[i])
    }
    tones.push(color.r, color.g, color.b)
    // 第 1 版早期场景没有独立水位表，水体材质位于零面以下时以海平面为水位。
    const level = waterLevels ? waterLevels[i] : 0
    const submerged = surfaces[i] === 2 && level !== null && level > height + 0.01
    wet.push(submerged)
    water.push(x, submerged && level !== null ? level : height, z)
    const tint = new Color(field.waterColors?.[i] ?? "#60abbc")
    waterTones.push(tint.r, tint.g, tint.b)
  }
  function triangle(a: number, b: number, c: number) {
    solid.push(a, b, c)
    if (wet[a] || wet[b] || wet[c]) {
      liquid.push(a, b, c)
    }
  }
  for (let row = 0; row < segments; row++) {
    for (let column = 0; column < segments; column++) {
      const a = row * stride + column
      const b = a + stride
      triangle(a, b, a + 1)
      triangle(b, b + 1, a + 1)
    }
  }
  function layer(vertices: number[], rgb: number[], faces: number[], water: boolean) {
    const buffer = new BufferGeometry()
    buffer.setAttribute("position", new Float32BufferAttribute(vertices, 3))
    const paint = !water && field.surfacePaint
    if (paint) {
      const edge = paint.segments + 1
      const uv = heights.flatMap((_, i) => [
        ((i % stride) / segments * paint.segments + 0.5) / edge,
        (Math.floor(i / stride) / segments * paint.segments + 0.5) / edge,
      ])
      buffer.setAttribute("uv", new Float32BufferAttribute(uv, 2))
    } else {
      buffer.setAttribute("color", new Float32BufferAttribute(rgb, 3))
    }
    buffer.setIndex(faces)
    buffer.computeVertexNormals()
    const material = new MeshStandardMaterial({
      map: paint ? terrainTexture(paint, palette, segments, rgb) : null,
      vertexColors: !paint, roughness: water ? 0.22 : 0.92, metalness: water ? 0.12 : 0,
      transparent: water, opacity: water ? 0.86 : 1, side: DoubleSide,
    })
    root.add(new Mesh(buffer, material))
  }
  layer(positions, tones, solid, false)
  if (liquid.length) {
    layer(water, waterTones, liquid, true)
  }
  forest(root, field, elevation)
  return root
}
