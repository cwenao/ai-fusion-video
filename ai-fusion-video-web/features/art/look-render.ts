import type { ArtLight, ArtLook } from "@/lib/editor/types"
import { position } from "./direction"

type Triple = [number, number, number]
type Solid = { center: Triple; radius: Triple; color: Triple }
const plaster: Triple = [0.67, 0.65, 0.61]
const charcoal: Triple = [0.05, 0.055, 0.07]
const solids: Solid[] = [
  { center: [0, -0.74, 0], radius: [0.76, 0.33, 0.34], color: plaster },
  { center: [0, -0.41, -0.03], radius: [0.18, 0.39, 0.17], color: plaster },
  { center: [0, 0.21, -0.035], radius: [0.34, 0.41, 0.36], color: plaster },
  { center: [0, 0.03, 0.09], radius: [0.275, 0.35, 0.261], color: plaster },
  { center: [0, 0.055, 0.343], radius: [0.053, 0.102, 0.064], color: plaster },
]
for (const side of [-1, 1]) {
  solids.push(
    { center: [side * 0.334, 0.085, -0.015], radius: [0.056, 0.113, 0.067], color: plaster },
    { center: [side * 0.133, 0.15, 0.297], radius: [0.051, 0.023, 0.025], color: charcoal },
  )
}

function unit([x, y, z]: number[]): Triple {
  const length = Math.hypot(x, y, z)
  return [x / length, y / length, z / length]
}

function dot(a: Triple, b: Triple) {
  return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}

// 将射线变换到单位球坐标系。保留原参数 t，用同一条射线比较不同部位的深度。
function intersect(origin: Triple, direction: Triple, { center, radius }: Solid) {
  let a = 0
  let b = 0
  let c = -1
  for (let i = 0; i < 3; i++) {
    const p = (origin[i] - center[i]) / radius[i]
    const v = direction[i] / radius[i]
    a += v * v
    b += v * p
    c += p * p
  }
  const delta = b * b - a * c
  if (delta <= 0) {
    return Infinity
  }
  const t = (-b - Math.sqrt(delta)) / a
  return t > 0.00001 ? t : Infinity
}

function light(lamp: ArtLight) {
  const color = [1, 3, 5].map(i =>
    (Number.parseInt(lamp.color.slice(i, i + 2), 16) / 255) ** 2.2 * lamp.brightness / 100)
  return { direction: unit(position(lamp)), color }
}

export function lookPixels(look: ArtLook, edge: number) {
  const { camera, crop } = look
  const ratio = edge / Math.max(crop.w, crop.h)
  const width = Math.max(1, Math.round(ratio * crop.w))
  const height = Math.max(1, Math.round(ratio * crop.h))
  const pixels = new Uint8ClampedArray(width * height * 4)
  const [x, y, z] = position(camera, camera.distance / 10)
  const origin: Triple = [x, y, z]
  const forward = unit([-x, -y, -z])
  const right = unit([z, 0, -x])
  const up = unit([y * right[2], Math.hypot(x, z), -y * right[0]])
  const lamps = [light(look.key)]
  if (look.rim) {
    lamps.push(light(look.rim))
  }
  // 等效 36 mm 长边，原图裁区决定短边。光照在线性空间叠加，以 2.2 伽马输出预览。
  const pixel = 36 / edge / camera.lens
  for (let row = 0; row < height; row++) {
    const v = (height / 2 - row - 0.5) * pixel
    for (let column = 0; column < width; column++) {
      const u = (column + 0.5 - width / 2) * pixel
      const ray: Triple = [
        forward[0] + u * right[0] + v * up[0],
        forward[1] + u * right[1] + v * up[1],
        forward[2] + u * right[2] + v * up[2],
      ]
      let selected: Solid | undefined
      let nearest = Infinity
      for (const solid of solids) {
        const distance = intersect(origin, ray, solid)
        if (distance < nearest) {
          nearest = distance
          selected = solid
        }
      }
      const offset = 4 * (row * width + column)
      pixels[offset + 3] = 255
      if (!selected) {
        const shade = 47 + 32 * row / height
        pixels[offset] = shade
        pixels[offset + 1] = shade + 4
        pixels[offset + 2] = shade + 10
        continue
      }
      const point: Triple = [x + nearest * ray[0], y + nearest * ray[1], z + nearest * ray[2]]
      const body = selected
      const normal = unit(point.map((n, i) => (n - body.center[i]) / body.radius[i] ** 2))
      const ambient = 0.065 + 0.035 * normal[1]
      const energy = [ambient, ambient, ambient]
      for (const lamp of lamps) {
        const diffuse = dot(normal, lamp.direction)
        if (diffuse <= 0 || solids.some(part => part !== body && intersect(point, lamp.direction, part) < Infinity)) {
          continue
        }
        for (let i = 0; i < 3; i++) {
          energy[i] += 1.65 * diffuse * lamp.color[i]
        }
      }
      for (let i = 0; i < 3; i++) {
        pixels[offset + i] = 255 * (energy[i] * body.color[i]) ** (1 / 2.2)
      }
    }
  }
  return { pixels, width, height }
}
