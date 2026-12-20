// Adapted from HBAI-Ltd/Toonflow-app, trumanMap/src/cameraDocument.ts (2112d7cd), MIT.
// Copyright (c) 2026 HBAI-Ltd. See ../Toonflow.LICENSE.
export type Vector = { x: number; y: number; z: number }
export type CameraFraming = { position: Vector; target: Vector; focalLength: number; roll?: number }
export type CameraPose = CameraFraming & { up?: Vector }
type ShotKeyValues = { focal: number; pan: number; tilt: number; roll: number }
export type CameraTake = {
  frame: CameraFraming
  path?: Vector[]
  easing?: "linear" | "smooth"
  aimEnd?: Vector
  keys?: (ShotKeyValues & { at: number })[]
}
const focalLimits = { min: 12, max: 200 }

function separation(a: Vector, b: Vector) {
  return Math.hypot(a.x - b.x, a.y - b.y, a.z - b.z)
}

function clampUnit(value: number) {
  return Math.min(1, Math.max(0, value))
}
function clampCoordinate(value: number) {
  return Math.min(10000, Math.max(-10000, value))
}
function clampVector(value: Vector): Vector {
  return { x: clampCoordinate(value.x), y: clampCoordinate(value.y), z: clampCoordinate(value.z) }
}
function clampFocal(value: number) {
  return Math.min(focalLimits.max, Math.max(focalLimits.min, value))
}
function length(value: Vector) {
  return Math.hypot(value.x, value.y, value.z)
}
function scaled(value: Vector, amount: number): Vector {
  return { x: value.x * amount, y: value.y * amount, z: value.z * amount }
}
function added(a: Vector, b: Vector): Vector {
  return { x: a.x + b.x, y: a.y + b.y, z: a.z + b.z }
}
function difference(a: Vector, b: Vector): Vector {
  return { x: a.x - b.x, y: a.y - b.y, z: a.z - b.z }
}
function mixed(a: Vector, b: Vector, amount: number): Vector {
  return { x: a.x + (b.x - a.x) * amount, y: a.y + (b.y - a.y) * amount, z: a.z + (b.z - a.z) * amount }
}
function normalized(value: Vector): Vector {
  const size = length(value)
  return size > 0.000001 ? scaled(value, 1 / size) : { x: 0, y: 0, z: -1 }
}
function cross(a: Vector, b: Vector): Vector {
  return { x: a.y * b.z - a.z * b.y, y: a.z * b.x - a.x * b.z, z: a.x * b.y - a.y * b.x }
}

/** 画面的前、右、上方向和机位到注视点的距离。 */
function getCameraBasis(framing: CameraFraming) {
  const offset = difference(framing.target, framing.position)
  const forward = normalized(offset)
  const side = cross(forward, { x: 0, y: 1, z: 0 })
  const right = length(side) > 0.000001 ? normalized(side) : { x: 1, y: 0, z: 0 }
  return { forward, right, up: cross(right, forward), distance: Math.max(0.000001, length(offset)) }
}

const pathCache = new WeakMap<readonly Vector[], number[]>()
function pathLengths(points: readonly Vector[]) {
  let lengths = pathCache.get(points)
  if (!lengths) {
    lengths = [0]
    for (let index = 1; index < points.length; index++) {
      lengths.push(lengths[index - 1]! + separation(points[index - 1]!, points[index]!))
    }
    pathCache.set(points, lengths)
  }
  return lengths
}
// 轨迹存的是锚点，机位走的是穿过各锚点的平滑曲线（向心Catmull-Rom，不会打圈）；锚点i正好在曲线第i*curveSteps个点上。
// 很密的旧轨迹（几十上百个点）本身已经够顺，原样使用。
const curveSteps = 12
const curveCache = new WeakMap<readonly Vector[], readonly Vector[]>()
function curveSegment(p0: Vector, p1: Vector, p2: Vector, p3: Vector, t: number): Vector {
  const knot = (a: Vector, b: Vector) => Math.max(1e-4, Math.sqrt(separation(a, b)))
  const t1 = knot(p0, p1),
    t2 = t1 + knot(p1, p2),
    t3 = t2 + knot(p2, p3)
  const u = t1 + (t2 - t1) * t
  const blend = (a: Vector, b: Vector, from: number, to: number) => mixed(a, b, (u - from) / (to - from))
  const a1 = blend(p0, p1, 0, t1),
    a2 = blend(p1, p2, t1, t2),
    a3 = blend(p2, p3, t2, t3)
  return blend(blend(a1, a2, 0, t2), blend(a2, a3, t1, t3), t1, t2)
}
function getPathCurve(points: readonly Vector[]): readonly Vector[] {
  if (points.length < 2 || points.length > 48) {
    return points
  }
  let curve = curveCache.get(points)
  if (curve) {
    return curve
  }
  const result: Vector[] = []
  for (let index = 0; index < points.length - 1; index++) {
    const p1 = points[index]!,
      p2 = points[index + 1]!
    const p0 = points[index - 1] ?? difference(scaled(p1, 2), p2),
      p3 = points[index + 2] ?? difference(scaled(p2, 2), p1)
    for (let step = 0; step < curveSteps; step++) {
      result.push(step ? clampVector(curveSegment(p0, p1, p2, p3, step / curveSteps)) : { ...p1 })
    }
  }
  result.push({ ...points[points.length - 1]! })
  curve = result
  curveCache.set(points, curve)
  return curve
}

function sampleCameraPath(anchors: readonly Vector[], progress: number): Vector {
  const points = getPathCurve(anchors)
  const lengths = pathLengths(points)
  const total = lengths[lengths.length - 1]!
  if (total <= 0.000001) {
    return { ...points[0]! }
  }
  const goal = total * clampUnit(progress)
  let index = 1
  while (index < lengths.length - 1 && lengths[index]! < goal) {
    index++
  }
  const span = lengths[index]! - lengths[index - 1]!
  return mixed(points[index - 1]!, points[index]!, span > 0 ? (goal - lengths[index - 1]!) / span : 0)
}

/** 一段取景在进度progress（0–1）时的画面，不含跟踪。 */
export function sampleCameraTake(take: CameraTake, progress: number): CameraPose {
  const t = clampUnit(progress)
  const amount = take.easing === "linear" ? t : t * t * (3 - 2 * t)
  const { frame } = take
  const position = take.path ? sampleCameraPath(take.path, amount) : { ...frame.position }
  let target = take.aimEnd ? mixed(frame.target, take.aimEnd, amount) : { ...frame.target }
  if (separation(position, target) <= 0.000001) {
    target = added(position, getCameraBasis(frame).forward)
  }
  const focalLength = frame.focalLength
  const roll = frame.roll ?? 0
  if (!take.keys?.length) {
    return { position, target, focalLength, ...(Math.abs(roll) > 0.0001 ? { roll } : {}) }
  }
  // 镜头关键点按时间（不是缓动后的位置）过渡焦段与朝向。
  const lens = getShotKeyValues(take, t)
  return {
    ...orientCamera(position, target, roll, lens.pan, lens.tilt, lens.roll),
    focalLength: clampFocal(lens.focal),
  }
}

function wrapDegrees(value: number) {
  const wrapped = ((((value + 180) % 360) + 360) % 360) - 180
  return Math.abs(wrapped) < 0.0001 ? 0 : Math.round(wrapped * 100) / 100
}
/**
 * 从机位看向注视点的原朝向出发，再转向pan、俯仰tilt、翻滚roll（度）。用“画面上方向”up表示结果，
 * 俯仰越过±90°（翻跟头）、翻滚转整圈都连续，不会在头顶突然翻转。
 */
function orientCamera(
  position: Vector,
  target: Vector,
  baseRoll: number,
  pan: number,
  tilt: number,
  roll: number,
) {
  const offset = difference(target, position)
  const distance = Math.max(0.000001, length(offset))
  const forward0 = scaled(offset, 1 / distance)
  const yaw = Math.atan2(forward0.x, -forward0.z) + (pan * Math.PI) / 180
  const pitch = Math.asin(Math.min(1, Math.max(-1, forward0.y))) + (tilt * Math.PI) / 180
  const forward = {
    x: Math.cos(pitch) * Math.sin(yaw),
    y: Math.sin(pitch),
    z: -Math.cos(pitch) * Math.cos(yaw),
  }
  const right = { x: Math.cos(yaw), y: 0, z: Math.sin(yaw) }
  const up0 = cross(right, forward)
  const angle = ((baseRoll + roll) * Math.PI) / 180
  const up = normalized(added(scaled(up0, Math.cos(angle)), scaled(cross(forward, up0), Math.sin(angle))))
  const total = wrapDegrees(baseRoll + roll)
  return {
    position: { ...position },
    target: clampVector(added(position, scaled(forward, distance))),
    ...(total ? { roll: total } : {}),
    up,
  }
}
/**
 * 曲线穿过每个关键点：中间的关键点按前后走势定斜率（单调三次插值，不会冲过头），首尾斜率为0缓入缓出；
 * 只有两个关键点时就是普通的缓入缓出。速度在关键点处连续，推拉、转向不会每到一个点顿一下。
 */
function throughKeys(times: readonly number[], values: readonly number[], t: number) {
  const count = values.length
  if (count === 1 || t <= times[0]!) {
    return values[0]!
  }
  if (t >= times[count - 1]!) {
    return values[count - 1]!
  }
  let index = 1
  while (index < count - 1 && t > times[index]!) {
    index++
  }
  const span = (at: number) => Math.max(0.000001, times[at + 1]! - times[at]!)
  const slope = (at: number) => (values[at + 1]! - values[at]!) / span(at)
  const tangent = (at: number) => {
    if (at <= 0 || at >= count - 1) {
      return 0
    }
    const before = slope(at - 1),
      after = slope(at)
    if (before * after <= 0) {
      return 0
    }
    const w1 = 2 * span(at) + span(at - 1),
      w2 = span(at) + 2 * span(at - 1)
    return (w1 + w2) / (w1 / before + w2 / after)
  }
  const h = span(index - 1),
    x = (t - times[index - 1]!) / h,
    x2 = x * x,
    x3 = x2 * x
  return (
    (2 * x3 - 3 * x2 + 1) * values[index - 1]! +
    (x3 - 2 * x2 + x) * h * tangent(index - 1) +
    (-2 * x3 + 3 * x2) * values[index]! +
    (x3 - x2) * h * tangent(index)
  )
}
/** 这段镜头第progress（0–1时间进度）时刻的焦段、转向、俯仰、翻滚：曲线平滑穿过各关键点，焦段按倍率过渡，看起来匀速推拉。 */
function getShotKeyValues(take: Pick<CameraTake, "frame" | "keys">, progress: number): ShotKeyValues {
  const t = clampUnit(progress)
  const keys = [...(take.keys ?? [])].sort((a, b) => a.at - b.at)
  const start = { at: 0, focal: take.frame.focalLength, pan: 0, tilt: 0, roll: 0 }
  const frames = keys.length && keys[0]!.at <= 0.0001 ? keys : [start, ...keys]
  const times = frames.map((key) => key.at)
  const channel = (pick: (key: (typeof frames)[number]) => number) => throughKeys(times, frames.map(pick), t)
  return {
    focal: Math.exp(channel((key) => Math.log(Math.max(1, key.focal)))),
    pan: channel((key) => key.pan),
    tilt: channel((key) => key.tilt),
    roll: channel((key) => key.roll),
  }
}

function copyFraming(framing: CameraFraming): CameraFraming {
  return {
    position: { ...framing.position },
    target: { ...framing.target },
    focalLength: framing.focalLength,
    ...(framing.roll ? { roll: framing.roll } : {}),
  }
}
function withFraming(
  framing: CameraFraming,
  position: Vector,
  target: Vector,
  focalLength = framing.focalLength,
): CameraFraming {
  return { ...copyFraming(framing), position, target, focalLength }
}

// 手持感：几组频率互不成倍数的正弦叠成平滑的随机晃动（位置、转向、俯仰、横滚各一路），由时间和镜头段决定，
// 同一时刻永远是同一个晃法，拖播放头、反复预演都一样。跟踪、云台之后再叠加，像人扛着稳定器拍。
function seedOf(text: string) {
  let hash = 2166136261
  for (let index = 0; index < text.length; index++) {
    hash = Math.imul(hash ^ text.charCodeAt(index), 16777619)
  }
  return (hash >>> 0) / 4294967296
}
function applyHandheld(pose: CameraPose, shot: Shot, time: number): CameraPose {
  const amount = shot.shake ?? 0
  if (amount <= 0) {
    return pose
  }
  const seed = seedOf(shot.id) * 100,
    t = time * (shot.shakeRate ?? 1)
  const noise = (channel: number) => {
    const phase = seed + channel * 7.31
    return (
      0.55 * Math.sin(2 * Math.PI * 0.37 * t + phase) +
      0.3 * Math.sin(2 * Math.PI * 0.91 * t + phase * 1.7) +
      0.15 * Math.sin(2 * Math.PI * 2.3 * t + phase * 2.9)
    )
  }
  if (pose.up) {
    // 有up（关键点控制的朝向，可能倒着拍）：在镜头自己的坐标里加一点位移、转向、俯仰和翻滚。
    const offsetVector = difference(pose.target, pose.position),
      distance = length(offsetVector)
    const forward = normalized(offsetVector),
      up = normalized(pose.up),
      right = normalized(cross(forward, up))
    const shift = added(
      added(scaled(right, noise(0) * 0.05 * amount), scaled(up, noise(1) * 0.04 * amount)),
      scaled(forward, noise(2) * 0.03 * amount),
    )
    const position = clampVector(added(pose.position, shift))
    const turned = normalized(
      added(
        added(forward, scaled(right, Math.tan((noise(3) * 1.6 * amount * Math.PI) / 180))),
        scaled(up, Math.tan((noise(4) * 1.2 * amount * Math.PI) / 180)),
      ),
    )
    const upright = normalized(
      difference(up, scaled(turned, up.x * turned.x + up.y * turned.y + up.z * turned.z)),
    )
    const angle = (noise(5) * 2.2 * amount * Math.PI) / 180
    return {
      ...pose,
      position,
      target: clampVector(added(position, scaled(turned, distance))),
      up: normalized(
        added(scaled(upright, Math.cos(angle)), scaled(cross(turned, upright), Math.sin(angle))),
      ),
    }
  }
  const { right, up, forward } = getCameraBasis(pose)
  const offset = added(
    added(scaled(right, noise(0) * 0.05 * amount), scaled(up, noise(1) * 0.04 * amount)),
    scaled(forward, noise(2) * 0.03 * amount),
  )
  const moved = withFraming(
    pose,
    clampVector(added(pose.position, offset)),
    clampVector(added(pose.target, offset)),
  )
  const looked = lookCamera(
    moved,
    (noise(3) * 1.6 * amount * Math.PI) / 180,
    (noise(4) * 1.2 * amount * Math.PI) / 180,
  )
  return rollCamera(looked, noise(5) * 2.2 * amount)
}

function lookCamera(framing: CameraFraming, yaw: number, pitch: number): CameraFraming {
  const { forward, distance } = getCameraBasis(framing)
  const limit = (88 * Math.PI) / 180
  const nextPitch = Math.min(limit, Math.max(-limit, Math.asin(Math.min(1, Math.max(-1, forward.y))) + pitch))
  const nextYaw = Math.atan2(forward.x, -forward.z) + yaw
  const direction = {
    x: Math.cos(nextPitch) * Math.sin(nextYaw),
    y: Math.sin(nextPitch),
    z: -Math.cos(nextPitch) * Math.cos(nextYaw),
  }
  return withFraming(
    framing,
    { ...framing.position },
    clampVector(added(framing.position, scaled(direction, distance))),
  )
}

/** 云台横滚（荷兰角）：degrees向右倾为正。 */
function rollCamera(framing: CameraFraming, degrees: number): CameraFraming {
  const value = (((((framing.roll ?? 0) + degrees + 180) % 360) + 360) % 360) - 180
  const { roll: _roll, ...rest } = copyFraming(framing)
  return Math.abs(value) > 0.05 ? { ...rest, roll: Math.round(value * 100) / 100 } : rest
}
export type Shot = CameraTake & { id: string; start: number; end: number; shake?: number; shakeRate?: number }
export function sampleShot(shot: Shot, progress: number, aim?: (pose: CameraPose) => CameraPose) {
  const t = clampUnit(progress)
  const pose = sampleCameraTake(shot, t)
  return applyHandheld(aim ? aim(pose) : pose, shot, shot.start + (shot.end - shot.start) * t)
}
