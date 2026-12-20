// 运镜预设改编自 Toonflow-app 2112d7cd · cameraDocument.applyTakeMove，MIT 许可见预演包。
import type { Frame, LensKey, Motion, Scene, Vector, World } from "./truman"

export const movements = [
  ["push", "推近"], ["pull", "拉远"], ["truckLeft", "左移"], ["truckRight", "右移"],
  ["craneUp", "上升"], ["craneDown", "下降"], ["orbitLeft", "左环绕"], ["orbitRight", "右环绕"],
  ["panLeft", "左摇"], ["panRight", "右摇"], ["zoomIn", "变焦推近"],
] as const
type Movement = typeof movements[number][0]

export function cameraMove({ position, target, focalLength }: Frame, kind: Movement): Vector[] | LensKey[] {
  if (kind === "panLeft" || kind === "panRight" || kind === "zoomIn") {
    const first = { id: crypto.randomUUID(), at: 0, focal: focalLength, pan: 0, tilt: 0, roll: 0 }
    return [first, { ...first, id: crypto.randomUUID(), at: 1,
      focal: kind === "zoomIn" ? Math.min(200, Math.round(focalLength * 1.8)) : focalLength,
      pan: kind === "panLeft" ? -35 : kind === "panRight" ? 35 : 0 }]
  }
  const dx = target.x - position.x
  const dy = target.y - position.y
  const dz = target.z - position.z
  const d = Math.hypot(dx, dy, dz)
  const radius = Math.hypot(dx, dz)
  const slide = Math.min(6, Math.max(1, d * 0.3))
  const vertical = Math.min(4, Math.max(1, d * 0.25))
  const line = (x: number, y: number, z: number) => [
    { ...position }, { x: position.x + x, y: position.y + y, z: position.z + z },
  ]
  switch (kind) {
    case "push":
    case "pull": {
      const factor = Math.min(0.35, 6 / d) * (kind === "push" ? 1 : -1)
      return line(factor * dx, factor * dy, factor * dz)
    }
    case "craneUp": return line(0, vertical, 0)
    case "craneDown": return line(0, -Math.min(vertical, Math.max(0.3, position.y - 0.4)), 0)
  }
  if (!radius) {
    throw new Error("请先让机位与注视点在水平方向错开")
  }
  if (kind === "truckLeft" || kind === "truckRight") {
    const factor = (kind === "truckLeft" ? -slide : slide) / radius
    return line(-dz * factor, 0, dx * factor)
  }
  const start = Math.atan2(-dx, -dz)
  const step = (kind === "orbitLeft" ? -10 : 10) * Math.PI / 180
  return Array.from({ length: 5 }, (_, i) => ({
    x: target.x + Math.sin(start + i * step) * radius,
    y: position.y, z: target.z + Math.cos(start + i * step) * radius,
  }))
}

export function addMovement(scene: Scene, world: World, camera: number, shot: number, kind: Movement) {
  const take = scene.cameras![camera].shots![shot]
  const points = cameraMove(take.frame, kind)
  const keys = "at" in points[0]
  if (keys ? take.keys?.length : take.path) {
    throw new Error("请先还原已有的运镜预设")
  }
  if (!keys) {
    const path = points as Vector[]
    const end = path.at(-1)!
    const start = path[0]
    if (path.some(p => Math.max(Math.abs(p.x), Math.abs(p.y), Math.abs(p.z)) > 10000) ||
        Math.hypot(end.x - start.x, end.y - start.y, end.z - start.z) < 0.05) {
      throw new Error("运镜距离不足或超出场景范围，请调整机位")
    }
  }
  const name = "/cameras/" + camera + "/shots/" + shot + (keys ? "/keys" : "/path")
  return withMotion(world, { ...world.motion, [name]: points })
}

function withMotion(world: World, motion: Motion) {
  if (Object.keys(motion).length > 2048) {
    throw new Error("运动调整已满，请还原部分设置后再试")
  }
  const next = { ...world }
  if (Object.keys(motion).length) {
    next.motion = motion
  } else {
    delete next.motion
  }
  return next
}

function child(node: unknown, key: string): unknown {
  if (node && typeof node === "object" && Object.hasOwn(node, key)) {
    return (node as Record<string, unknown>)[key]
  }
}

export function originalValue(scene: Scene, path: string) {
  return path.substring(1).split("/").reduce<unknown>(child, scene)
}

// 仅沿修改的分支复制。模型、素材与未涉及的动作轨道共享原引用，历史修订保持不可变。
function replace<T>(source: T, path: string[], value: unknown): T {
  const [key, ...rest] = path
  if (!source || typeof source !== "object" || !/^[0-9a-zA-Z]+$/.test(key) || key in Object.prototype) {
    throw new Error("场景运动字段无效，请核对原件")
  }
  const result = Array.isArray(source) ? source.slice() : { ...source }
  const item = rest.length ? replace(child(source, key), rest, value) : value
  Object.defineProperty(result, key, { value: item, enumerable: true, configurable: true, writable: true })
  return result as T
}

export function directedScene(source: Scene, motion?: Motion) {
  let scene = source
  for (const [name, value] of Object.entries(motion ?? {})) {
    scene = replace(scene, name.substring(1).split("/"), value)
  }
  return scene
}

export function changeMotion(source: Scene, world: World, changes: Record<string, number | undefined>) {
  const motion = { ...world.motion }
  // 旧路线用重复的末点标记闭合。移动首尾任一点时一起更新，撤销时也一起撤回。
  const pending = { ...changes }
  for (const [name, value] of Object.entries(changes)) {
    const anchor = /^\/life\/tracks\/(\d+)\/points\/(\d+)\/([012])$/.exec(name)
    if (anchor) {
      const [, track, index, axis] = anchor
      const points = source.life!.tracks![Number(track)].points
      const end = points.length - 1
      if (end >= 2 && (index === "0" || Number(index) === end) &&
          points[0].every((n, i) => n === points[end][i])) {
        const other = index === "0" ? end : 0
        pending["/life/tracks/" + track + "/points/" + other + "/" + axis] = value
      }
    }
  }
  for (const [name, value] of Object.entries(pending)) {
    const path = name.split("/")
    const root = path.slice(0, -2).join("/")
    const generated = motion[root]
    if (Array.isArray(generated) && value !== undefined) {
      motion[root] = replace(generated, path.slice(-2), value)
    } else if (value === undefined || value === originalValue(source, name)) {
      delete motion[name]
    } else {
      motion[name] = value
    }
  }
  return withMotion(world, motion)
}

export function validateWalk(source: Scene, scene: Scene, index: number) {
  function loop(value: Scene) {
    const points = value.life!.tracks![index].points
    const end = points.at(-1)!
    return points.length >= 3 && Math.hypot(...points[0].map((n, i) => n - end[i])) <= 0.001
  }
  if (!source.life!.tracks![index].clips && loop(source) !== loop(scene)) {
    throw new Error("走位调整不能改变路线的闭合状态")
  }
}

export function validateCamera(scene: Scene, camera: number, shot: number, motion?: Motion) {
  const item = scene.cameras![camera]
  const take = item.shots?.[shot]
  const { position, target } = take?.frame ?? item.frame
  if (Math.hypot(position.x - target.x, position.y - target.y, position.z - target.z) <= 0.000001) {
    throw new Error("机位不能与注视点重合")
  }
  const times = take?.keys?.map(key => key.at) ?? []
  const path = "/cameras/" + camera + "/shots/" + shot + "/keys"
  if (motion?.[path] && times.some((at, i) => i > 0 && at < times[i - 1])) {
    throw new Error("新增关键帧的时间应依次递增")
  }
  if (new Set(times).size !== times.length) {
    throw new Error("同一镜头的关键帧时间不能重合")
  }
}
