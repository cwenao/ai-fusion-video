// 基于 Toonflow-app 2112d7cd · shotCoverage.findAxisCrossings。按切入时的两人实际站位判侧。
import type { Cue } from "./program"
import type { Scene, Vector, World } from "./truman"
import { changeMotion, directedScene, validateCamera } from "./scene-motion"

export type AxisSample = [number, number, number, number, number, number]
export type Crossing = { cue: Cue; dx: number; dz: number }

export function checkCrossings(cuts: Cue[], samples: AxisSample[]) {
  const crossings: Crossing[] = []
  let side = 0
  let measured = 0
  for (const [i, [ax, az, bx, bz, x, z]] of samples.entries()) {
    const length = Math.hypot(bx - ax, bz - az)
    if (length < 0.2) {
      continue
    }
    const nx = (az - bz) / length
    const nz = (bx - ax) / length
    const distance = nx * (x - ax) + nz * (z - az)
    if (Math.abs(distance) < 0.3) {
      continue
    }
    if (side * distance < 0) {
      crossings.push({ cue: cuts[i], dx: -2 * nx * distance, dz: -2 * nz * distance })
    }
    side = Math.sign(distance)
    measured++
  }
  return { measured, crossings }
}

// 将切入机位平移至对称位置，整段轨迹等量平移，保留注视点、转向与焦距关键帧。
export function shiftTake(source: Scene, world: World, scene: Scene, { cue: { camera, shot }, dx, dz }: Crossing) {
  const take = scene.cameras![camera].shots![shot]
  const path = "/cameras/" + camera + "/shots/" + shot
  const changes: Record<string, number> = {}
  function translate(name: string, p: Vector) {
    const x = p.x + dx
    const z = p.z + dz
    if (Math.max(Math.abs(x), Math.abs(z)) > 10000) {
      throw new Error("平移超出场景范围，请手动调整机位")
    }
    if (dx) {
      changes[path + name + "/x"] = x
    }
    if (dz) {
      changes[path + name + "/z"] = z
    }
  }
  translate("/frame/position", take.frame.position)
  take.path?.forEach((p, i) => translate("/path/" + i, p))
  const next = changeMotion(source, world, changes)
  validateCamera(directedScene(source, next.motion), camera, shot)
  return next
}
