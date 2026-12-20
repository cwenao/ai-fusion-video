// Adapted from HBAI-Ltd/Toonflow-app, trumanMap/src/sceneViewport.ts (2112d7cd), MIT.
// Copyright (c) 2026 HBAI-Ltd. See ../Toonflow.LICENSE.
import { Box3, Group, MathUtils, Vector3 } from "three"
import type { CameraPose, Vector } from "./camera-take"

export type Tracking = {
  object?: number
  point?: Vector
  mode: "aim" | "follow"
  smooth?: number
  deadzone?: number
  limit?: number
  stabilize?: number
}
type Gimbal = {
  time: number
  key: string
  yaw: number
  pitch: number
  subject: Vector3
  center: Vector3
  velocity: Vector3
  offset: Vector3
  out: CameraPose
}
const trackingDefaults = { smooth: 0.4, deadzone: 0, limit: 180, stabilize: 0.5 }
const toVector = (point: Vector) => new Vector3().copy(point)
const toValue = ({ x, y, z }: Vector3) => ({ x, y, z })

// 当前机位的连续播放使用云台状态。手动跳转和切镜重新采样，不能沿用另一次播放的惯性。
export function followSubject(groups: Group[], tracks: (Tracking | undefined)[]) {
  const gimbals = new Map<number, Gimbal>()
  const heights = new Map<number, number>()
  // 在排演开始前取初态高度。否则首次点开不同镜头时，道具的缩放会改变所有后续取景。
  for (const track of tracks) {
    if (track?.object === undefined || track.point || heights.has(track.object)) {
      continue
    }
    const group = groups[track.object]
    group.updateWorldMatrix(true, true)
    const bounds = new Box3().setFromObject(group)
    heights.set(track.object, Math.max(0.2, bounds.max.y - group.getWorldPosition(new Vector3()).y))
  }
  function targetParts(track: Tracking) {
    if (track.object === undefined) {
      return { center: toVector(track.point!), offset: new Vector3() }
    }
    const group = groups[track.object]
    const center = group.getWorldPosition(new Vector3())
    if (track.point) {
      return { center, offset: group.localToWorld(toVector(track.point)).sub(center) }
    }
    return { center, offset: new Vector3(0, heights.get(track.object)! * 0.85, 0) }
  }
  let lastIndex = -1
  return function aim(
    index: number,
    shot: number,
    track: Tracking | undefined,
    base: CameraPose,
    time: number,
    running: boolean,
  ): CameraPose {
    if (!running || index !== lastIndex || !track) {
      gimbals.clear()
    }
    lastIndex = index
    if (!track) {
      return base
    }
    const parts = targetParts(track)
    const key = String(shot)
    const state = gimbals.get(index)
    const dt = state ? time - state.time : 0
    if (state && state.key === key && running && Math.abs(dt) < 1e-6) {
      return state.out
    }
    // 换镜头段、换跟踪对象时不重置：云台按平滑从上一个目标转到新目标（比如从水瓶摇到手），不会硬切。
    const continuous = !!state && running && dt > 0 && dt < 0.25
    const smooth = track.smooth ?? trackingDefaults.smooth
    const k = continuous && smooth > 0 ? 1 - Math.exp(-dt / smooth) : 1
    // 防抖：物体中心走自适应低通（One Euro：慢时抹得狠去掉抖动，快时放开减少拖后），
    // 跟踪点相对中心的偏移再单独低通——物体高速自转时偏移来回甩，平均下来贴近转轴，镜头不会被甩来甩去；慢慢转身照样跟上。
    const stabilize = MathUtils.clamp(track.stabilize ?? trackingDefaults.stabilize, 0, 1)
    let center = parts.center,
      offsetPoint = parts.offset,
      velocity = new Vector3()
    if (continuous && stabilize > 0) {
      const alpha = (cutoff: number) => 1 / (1 + 1 / (2 * Math.PI * cutoff * dt))
      velocity = state!.velocity
        .clone()
        .lerp(parts.center.clone().sub(state!.center).divideScalar(dt), alpha(1))
      const cutoff = MathUtils.lerp(8, 0.35, stabilize) + 0.8 * velocity.length()
      center = state!.center.clone().lerp(parts.center, alpha(cutoff))
      offsetPoint = state!.offset.clone().lerp(parts.offset, 1 - Math.exp(-dt / (stabilize * 0.5)))
    }
    const target = center.clone().add(offsetPoint)
    const subject = continuous ? state!.subject.clone().lerp(target, k) : target.clone()
    const offset = toVector(base.position).sub(toVector(base.target))
    const position = track.mode === "follow" ? subject.clone().add(offset) : toVector(base.position)
    const want = target.clone().sub(position)
    const distance = want.length()
    if (distance < 1e-4) {
      return base
    }
    want.divideScalar(distance)
    const baseDirection = toVector(base.target).sub(toVector(base.position)).normalize()
    const baseYaw = Math.atan2(baseDirection.x, -baseDirection.z),
      basePitch = Math.asin(MathUtils.clamp(baseDirection.y, -1, 1))
    const wrap = (angle: number) => Math.atan2(Math.sin(angle), Math.cos(angle))
    const limit = MathUtils.degToRad(track.limit ?? trackingDefaults.limit),
      pitchLimit = MathUtils.degToRad(88)
    let yaw = Math.atan2(want.x, -want.z),
      pitch = Math.asin(MathUtils.clamp(want.y, -1, 1))
    if (limit < Math.PI - 1e-3) {
      yaw = baseYaw + MathUtils.clamp(wrap(yaw - baseYaw), -limit, limit)
      pitch = MathUtils.clamp(pitch, basePitch - limit, basePitch + limit)
    }
    pitch = MathUtils.clamp(pitch, -pitchLimit, pitchLimit)
    if (continuous) {
      const errorYaw = wrap(yaw - state!.yaw),
        errorPitch = pitch - state!.pitch
      const error = Math.hypot(errorYaw * Math.cos(state!.pitch), errorPitch)
      const deadzone = MathUtils.degToRad(track.deadzone ?? trackingDefaults.deadzone)
      const reach = error > deadzone ? (error - deadzone) / error : 0
      let stepYaw = errorYaw * reach * k,
        stepPitch = errorPitch * reach * k
      const step = Math.hypot(stepYaw * Math.cos(state!.pitch), stepPitch),
        maxStep = MathUtils.degToRad(240) * dt
      if (step > maxStep) {
        stepYaw *= maxStep / step
        stepPitch *= maxStep / step
      }
      yaw = state!.yaw + stepYaw
      pitch = state!.pitch + stepPitch
    }
    const direction = new Vector3(
      Math.cos(pitch) * Math.sin(yaw),
      Math.sin(pitch),
      -Math.cos(pitch) * Math.cos(yaw),
    )
    // 跟踪接管朝向时只保留翻滚角，不再用关键点算出的上方向。
    const { up: _up, ...flat } = base
    const out: CameraPose = {
      ...flat,
      position: toValue(position),
      target: toValue(position.clone().addScaledVector(direction, distance)),
    }
    gimbals.set(index, { time, key, yaw, pitch, subject, center, velocity, offset: offsetPoint, out })
    return out
  }
}
