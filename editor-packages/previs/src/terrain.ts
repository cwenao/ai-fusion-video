import { elevation, type Landscape } from "./landscape"
import { Box3, Group, Raycaster, Vector3 } from "three"

type Point = [number, number, number]
type Obstacle = { index: number; bounds: Box3 }
type Route = { points: Point[]; jumps: number[] }
type Failure = { issue: "EMPTY" | "SURFACE" | "STEEP" | "UNEVEN" | "BOUNDS" | "BLOCKED"; segment: number; obstacle?: number }
type Suggestion = { points: Point[]; detours: number[] }

// 将表演对象的水平旋转包络加到障碍物上。用线段和长方体求交，短薄障碍也参与检查。
function crossed(a: Point, b: Point, { min, max }: Box3) {
  let enter = 0
  let leave = 1
  for (let i = 0; i < 3; i++) {
    const lower = min.getComponent(i) + 0.001
    const upper = max.getComponent(i) - 0.001
    const delta = b[i] - a[i]
    if (!delta) {
      if (a[i] < lower || a[i] > upper) {
        return false
      }
    } else {
      const near = (lower - a[i]) / delta
      const far = (upper - a[i]) / delta
      enter = Math.max(enter, Math.min(near, far))
      leave = Math.min(leave, Math.max(near, far))
      if (enter > leave) {
        return false
      }
    }
  }
  return true
}

function boundsOf(group: Group) {
  group.updateWorldMatrix(true, true)
  return new Box3().setFromObject(group, true)
}

export function groundRoute(groups: Group[], index: number, floor: number, route: Route,
  moving: Set<number>, terrain?: Landscape): Failure | Suggestion {
  const subject = groups[index]
  const body = boundsOf(subject)
  const field = floor === groups.length ? terrain : undefined
  const ground = groups[floor]
  const surface = field ? undefined : boundsOf(ground)
  if (body.isEmpty() || surface?.isEmpty()) {
    return { issue: "EMPTY", segment: 0 }
  }
  const low = body.min.clone().sub(subject.position)
  const high = body.max.clone().sub(subject.position)
  const radius = Math.hypot(Math.max(-low.x, high.x), Math.max(-low.z, high.z))
  const obstacles: Obstacle[] = []
  groups.forEach((group, i) => {
    if (!group.visible || i === index || i === floor || moving.has(i)) {
      return
    }
    const bounds = boundsOf(group)
    if (!bounds.isEmpty()) {
      bounds.min.sub(new Vector3(radius, high.y, radius))
      bounds.max.add(new Vector3(radius, -low.y, radius))
      obstacles.push({ index: i, bounds })
    }
  })
  const cast = new Raycaster(new Vector3(), new Vector3(0, -1, 0))
  // 指定支撑面只认从上方可见的最高交点。高度取物体底部，不能假定模型原点就是脚底。
  function project(x: number, z: number): Point | undefined {
    if (field) {
      const y = elevation(field, x, z)
      return y === undefined ? undefined : [x, Math.round((y - low.y) * 1000) / 1000, z]
    }
    cast.ray.origin.set(x, surface!.max.y + 1, z)
    const hit = cast.intersectObject(ground, true).find(hit => {
      let node = hit.object
      while (node !== ground && node.visible && node.parent) {
        node = node.parent
      }
      return node === ground
    })
    if (hit) {
      return [x, Math.round((hit.point.y - low.y) * 1000) / 1000, z]
    }
  }

  const points: Point[] = []
  for (const [segment, [x, , z]] of route.points.entries()) {
    const point = project(x, z)
    if (!point) {
      return { issue: "SURFACE", segment }
    }
    if (Math.abs(point[1]) > 10000) {
      return { issue: "BOUNDS", segment }
    }
    points.push(point)
  }

  function blocked(a: Point, b: Point) {
    return obstacles.find(item => crossed(a, b, item.bounds))
  }
  const jumps = new Set(route.jumps)
  const detours: number[] = []
  // 保留端点、瞬移边界与锚点数量。按最短两段距离选择绕开包围盒的角点，不增加时间线事件。
  for (let i = 0; i < points.length; i++) {
    const next = points[i + 1]
    const a = points[i]
    const hit = blocked(a, next && !jumps.has(i) ? next : a)
    if (!hit) {
      continue
    }
    const failure: Failure = { issue: "BLOCKED", segment: i, obstacle: hit.index }
    const c = points[i + 2]
    if (!c || jumps.has(i) || jumps.has(i + 1) || blocked(a, a) || blocked(c, c)) {
      return failure
    }
    const { min, max } = hit.bounds
    const choices: { point: Point; length: number }[] = []
    const around = (start: number, end: number) => [
      Math.floor((start - 0.05) * 1000) / 1000, Math.ceil((end + 0.05) * 1000) / 1000,
      Math.round((start + end) * 500) / 1000, start - (end - start), end + (end - start),
    ]
    for (const x of around(min.x, max.x)) {
      for (const z of around(min.z, max.z)) {
        if (x >= min.x && x <= max.x && z >= min.z && z <= max.z) {
          continue
        }
        const point = project(x, z)
        if (point && point.every(n => Math.abs(n) <= 10000) && !blocked(a, point) && !blocked(point, c)) {
          choices.push({ point, length: Math.hypot(a[0] - x, a[2] - z) + Math.hypot(c[0] - x, c[2] - z) })
        }
      }
    }
    if (!choices.length) {
      return failure
    }
    points[i + 1] = choices.sort((a, b) => a.length - b.length)[0].point
    detours.push(i + 1)
  }
  for (let i = 0; i < points.length - 1; i++) {
    if (jumps.has(i)) {
      continue
    }
    const [x, y, z] = points[i]
    const [x2, y2, z2] = points[i + 1]
    if (Math.abs(y2 - y) > Math.hypot(x2 - x, z2 - z) + 0.001) {
      return { issue: "STEEP", segment: i }
    }
    for (const t of [0.25, 0.5, 0.75]) {
      const sample = project(x + (x2 - x) * t, z + (z2 - z) * t)
      if (!sample || Math.abs(sample[1] - (y + (y2 - y) * t)) > 0.05) {
        return { issue: "UNEVEN", segment: i }
      }
    }
  }
  return { points, detours }
}
