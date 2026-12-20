// 根据 Toonflow-app 2112d7cd 的 performanceClips、skeletalMotion 和 worldObjectAnimation 适配。
// Copyright (c) 2026 HBAI-Ltd. MIT, see ../Toonflow.LICENSE.
import { capsuleMotion } from "./capsule-person"
import {
  AnimationClip, AnimationMixer, Box3, Euler, Group, MathUtils, Matrix4, Mesh, Quaternion,
  QuaternionKeyframeTrack, Vector3, VectorKeyframeTrack, LoopOnce, type AnimationAction,
} from "three"

type Point = [number, number, number]
type Keys = {
  loop?: boolean
  keyframes: { time: number; hipsOffset?: Point; rotations?: Record<string, Point> }[]
}
type Action = "wait" | "work" | "interact" | "rest" | "observe" | "graze"
type Clip = { contactKey?: string; waitFor?: string; start: number; end: number; rate: number; sourceIn: number } & (
  | { kind: "effect"; effect: "fire" | "smoke" | "explosion"; offset?: Point; intensity?: number; parts?: string[]; strength?: number }
  | { kind: "move"; points: Point[]; duration: number }
  | { kind: "pose"; animation?: string; target?: number; motion?: Keys; action?: Action }
  | { kind: "transform"; keyframes: { time: number; position?: Point; scale?: Point; rotation?: Point }[]; pivot?: Point }
  | { kind: "attach"; bone?: string; target: number; position?: Point; rotation?: Point }
)
export type Plan = { object: number; members: number[]; start: number; origin?: Point; clips: Clip[] }
const actions = { wait: "Idle", work: "Work", interact: "Interact", rest: "Rest", observe: "Alert", graze: "Graze" }
const rad = MathUtils.degToRad
const rotation = ([x, y, z]: Point) => new Quaternion().setFromEuler(new Euler(rad(x), rad(y), rad(z)))
const sourceTime = (clip: Clip, clock: number) => clip.sourceIn + (Math.min(clock, clip.end) - clip.start) * clip.rate

function skeletonClip(keys: Keys, overlay: boolean) {
  const frames = keys.keyframes
  const times = frames.map(f => f.time)
  const names = new Set(frames.flatMap(f => Object.keys(f.rotations ?? {})))
  const rotations = Array.from(names, name => {
    let value = new Quaternion()
    const values = frames.flatMap(frame => {
      const angles = frame.rotations?.[name]
      if (angles) {
        value = rotation(angles)
      }
      return value.toArray()
    })
    return new QuaternionKeyframeTrack(name + ".quaternion", times, values)
  })
  const hips = new Vector3()
  const positions = frames.flatMap(frame => {
    if (frame.hipsOffset) {
      hips.fromArray(frame.hipsOffset)
    }
    return [hips.x, hips.y + 0.9, hips.z]
  })
  const tracks = [...rotations]
  if (!overlay || frames.some(frame => frame.hipsOffset)) {
    return new AnimationClip("Pose", times.at(-1), [...tracks, new VectorKeyframeTrack("hips.position", times, positions)])
  }
  return new AnimationClip("Pose", times.at(-1), tracks)
}

function performer(actor: Group) {
  const capsule = actor.name === "person" ? capsuleMotion(actor) : undefined
  const mixer = new AnimationMixer(actor)
  const clips = new Map(actor.animations.map(clip => [clip.name, clip]))
  const custom = new WeakMap<Keys, { override: AnimationClip; base?: AnimationClip }>()
  let active: AnimationAction[] = []
  function reset() {
    for (const action of active) {
      action.stop()
    }
    active = []
    capsule?.reset()
  }
  function animate(name: string, clock: number, keys?: Keys, animation?: string,
    gait?: { distance: number; speed: number }) {
    const library = animation ? clips.get(animation)! : undefined
    const parts: { clip: AnimationClip; loop: boolean }[] = []
    if (keys) {
      let pose = custom.get(keys)
      if (!pose) {
        const override = skeletonClip(keys, !!library)
        const channels = new Set(override.tracks.map(track => track.name))
        // 按通道覆盖，未编辑的髋位与关节仍取原动作，两个时钟各自按源时长截取。
        const base = library && new AnimationClip(library.name, library.duration,
          library.tracks.filter(track => !channels.has(track.name)))
        pose = { override, base }
        custom.set(keys, pose)
      }
      if (pose.base) {
        parts.push({ clip: pose.base, loop: false })
      }
      parts.push({ clip: pose.override, loop: keys.loop === true })
    } else {
      parts.push({ clip: animation ? library! : clips.get(name)!, loop: !animation })
    }
    const actions = parts.map(({ clip }) => mixer.clipAction(capsule ? capsule.select(clip) : clip))
    if (active.length !== actions.length || active.some((action, i) => action !== actions[i])) {
      reset()
      active = actions
      for (const action of active) {
        action.setLoop(LoopOnce, 1)
        action.clampWhenFinished = true
        action.play()
        action.paused = true
      }
    }
    parts.forEach(({ clip, loop }, i) => {
      active[i].time = loop ? clock % clip.duration : Math.min(clock, clip.duration)
    })
    mixer.update(0)
    capsule?.sample(parts.map(part => part.clip), gait)
  }
  return {
    animate, reset,
    dispose() {
      reset()
      mixer.uncacheRoot(actor)
    },
  }
}

// 锚点之间按距离走动。剪入、剪出以及变速均使用动作源时间，不能把裁过的路径再走一遍。
function pathSampler(clip: Extract<Clip, { kind: "move" }>) {
  const points = clip.points.map(point => new Vector3(...point))
  const lengths = [0]
  for (let i = 1; i < points.length; i++) {
    lengths.push(lengths[i - 1] + points[i].distanceTo(points[i - 1]))
  }
  const total = lengths.at(-1)!
  return (group: Group, clock: number) => {
    const distance = total * (clip.duration ? Math.min(1, sourceTime(clip, clock) / clip.duration) : 1)
    let i = 1
    while (i < points.length - 1 && lengths[i] <= distance) {
      i++
    }
    const length = lengths[i] - lengths[i - 1]
    group.position.lerpVectors(points[i - 1], points[i], length ? (distance - lengths[i - 1]) / length : 1)
    const dx = points[i].x - points[i - 1].x
    const dz = points[i].z - points[i - 1].z
    if (dx || dz) {
      group.rotation.y = Math.atan2(dx, dz)
    }
    return { speed: clock < clip.end ? total * clip.rate / clip.duration : 0, distance }
  }
}

function transformSampler(clip: Extract<Clip, { kind: "transform" }>) {
  let position = new Vector3()
  let scale = new Vector3(1, 1, 1)
  let quaternion = new Quaternion()
  const frames = clip.keyframes.map(frame => {
    if (frame.position) {
      position = new Vector3(...frame.position)
    }
    if (frame.rotation) {
      quaternion = rotation(frame.rotation)
    }
    if (frame.scale) {
      scale = new Vector3(...frame.scale)
    }
    return { time: frame.time, position, scale, quaternion }
  })
  const around = new Matrix4().makeTranslation(new Vector3(...(clip.pivot ?? [0, 0, 0])))
  const undo = around.clone().invert()
  return (group: Group, time: number) => {
    let i = 1
    while (i < frames.length - 1 && frames[i].time < time) {
      i++
    }
    const a = frames[i - 1]
    const b = frames[i]
    const alpha = MathUtils.clamp((time - a.time) / (b.time - a.time), 0, 1)
    const delta = new Matrix4().compose(
      a.position.clone().lerp(b.position, alpha),
      a.quaternion.clone().slerp(b.quaternion, alpha),
      a.scale.clone().lerp(b.scale, alpha),
    )
    group.updateMatrix()
    group.matrix.multiply(around).multiply(delta).multiply(undo).decompose(group.position, group.quaternion, group.scale)
  }
}

type Attachment = Extract<Clip, { kind: "attach" }>

// 用网格本地包围盒检查手骨与道具的距离，旋转后的细长道具不能用世界轴外包框判定。
function reachable(prop: Group, hand: Vector3) {
  let touched = false
  prop.updateWorldMatrix(true, true)
  prop.traverseVisible(node => {
    if (touched || !(node instanceof Mesh)) {
      return
    }
    if (!node.geometry.boundingBox) {
      node.geometry.computeBoundingBox()
    }
    const bounds: Box3 = node.geometry.boundingBox
    const point = hand.clone().applyMatrix4(node.matrixWorld.clone().invert())
    const nearest = bounds.clampPoint(point, new Vector3()).applyMatrix4(node.matrixWorld)
    touched = nearest.distanceTo(hand) <= 0.35
  })
  return touched
}

export function direct(groups: Group[], source: Plan[], actors: Map<number, Group>) {
  // 运行时排期独立于宿主计划。换站位时重新核对，每个条件片段从触发源的首次实际接触起计。
  const plans = source.map(plan => ({ ...plan, clips: plan.clips.map(clip => ({ ...clip })) }))
  const conditions = plans.flatMap(plan => plan.clips.filter(clip => clip.waitFor).map(clip =>
    ({ plan, clip, start: clip.start, end: clip.end })))
  const defaults = groups.map(group => ({ rotation: group.rotation.clone(), scale: group.scale.clone() }))
  const players = new Map<number, ReturnType<typeof performer>>()
  const paths = new Map<Clip, ReturnType<typeof pathSampler>>()
  const transforms = new Map<Clip, ReturnType<typeof transformSampler>>()
  for (const plan of plans) {
    for (const index of [plan.object, ...plan.members]) {
      const actor = actors.get(index)
      if (actor) {
        players.set(index, performer(actor))
      }
    }
    for (const clip of plan.clips) {
      if (clip.kind === "move") {
        paths.set(clip, pathSampler(clip))
      } else if (clip.kind === "transform") {
        transforms.set(clip, transformSampler(clip))
      }
    }
  }
  const pickups = plans.flatMap(plan => plan.clips.flatMap(clip =>
    clip.kind === "attach" && clip.bone ? [{ clip, prop: plan.object, plan }] : []))
  const contacts = new Map<Attachment, number>()
  let origins: Vector3[] = []
  let missed: number[] = []
  function poseAt(time?: number, probe?: Attachment) {
    const poses = new Map<number, {
      name: string; clock: number; keys?: Keys; target?: number; animation?: string
      gait?: { distance: number; speed: number }
    }>()
    const attachments: { group: Group; clip: Attachment }[] = []
    // 位置由宿主修订和编辑值还原，旋转与缩放也必须从初态采样。
    for (const [i, group] of groups.entries()) {
      group.rotation.copy(defaults[i].rotation)
      group.scale.copy(defaults[i].scale)
    }
    for (const plan of plans) {
      if (time === undefined || time < plan.start) {
        continue
      }
      const clock = time - plan.start
      const group = groups[plan.object]
      const base = group.position.clone()
      if (plan.origin) {
        group.position.fromArray(plan.origin)
      }
      let movement: Exclude<Clip, { kind: "pose" | "effect" }> | undefined
      let pose: Extract<Clip, { kind: "pose" }> | undefined
      for (const clip of plan.clips) {
        if (clip.start > clock) {
          break
        }
        if (clip.kind === "effect") {
          continue
        }
        if (clip.kind !== "pose") {
          movement = clip
        } else if (clock < clip.end) {
          pose = clip
        }
      }
      let speed = 0
      let gait: { distance: number; speed: number } | undefined
      if (movement?.kind === "move") {
        const step = paths.get(movement)!(group, clock)
        speed = step.speed
        if (speed > 0.02) {
          gait = step
        }
      } else if (movement?.kind === "transform") {
        transforms.get(movement)!(group, sourceTime(movement, clock))
      } else if (movement?.kind === "attach") {
        attachments.push({ group, clip: movement })
      }
      const action = pose ?
        { name: actions[pose.action ?? "wait"], clock: sourceTime(pose, clock), keys: pose.motion, target: pose.target, animation: pose.animation } :
        { name: speed > 2.6 ? "Run" : speed > 0.02 ? "Walk" : "Idle", clock, gait }
      poses.set(plan.object, action)
      for (const member of plan.members) {
        const offset = groups[member].position.sub(base)
        const turn = group.rotation.y - defaults[plan.object].rotation.y
        offset.applyAxisAngle(new Vector3(0, 1, 0), turn).add(group.position)
        groups[member].rotation.y += turn
        poses.set(member, action)
      }
    }
    for (const [index, action] of poses) {
      if (action.target !== undefined) {
        const offset = groups[action.target].position.clone().sub(groups[index].position)
        groups[index].rotation.y = Math.atan2(offset.x, offset.z)
      }
    }
    for (const [index, player] of players) {
      const action = poses.get(index)
      if (action) {
        player.animate(action.name, action.clock, action.keys, action.animation, action.gait)
      } else {
        player.reset()
      }
    }
    for (const { group, clip } of attachments) {
      const target = clip.bone ? actors.get(clip.target)!.getObjectByName(clip.bone)! : groups[clip.target]
      let alpha = 1
      if (clip.bone) {
        if (probe === clip && reachable(group, target.getWorldPosition(new Vector3()))) {
          contacts.set(clip, time!)
        }
        const at = contacts.get(clip)
        if (at === undefined || time! < at) {
          continue
        }
        alpha = MathUtils.smoothstep((time! - at) * clip.rate, 0, 0.16)
      }
      const position = new Vector3(...(clip.position ?? [0, 0, 0]))
      const orientation = target.getWorldQuaternion(new Quaternion()).multiply(rotation(clip.rotation ?? [0, 0, 0]))
      group.position.lerp(target.localToWorld(position), alpha)
      group.quaternion.slerp(orientation, alpha)
    }
  }
  function sample(time?: number) {
    // 先按绝对时间找首次接触。直接拖到片尾、倒放、逐帧导出与正向播放共用同一份证据。
    if (time !== undefined && pickups.length && groups.some((group, i) => !origins[i]?.equals(group.position))) {
      origins = groups.map(group => group.position.clone())
      contacts.clear()
      const reset = () => groups.forEach((group, i) => group.position.copy(origins[i]))
      const schedule: { clip: Attachment; at: number; zero: number }[] = []
      function schedulePickup(plan: Plan, clip: Attachment) {
        const length = clip.end - clip.start
        const zero = plan.start + clip.start
        for (let i = 0; i <= Math.ceil(24 * length); i++) {
          schedule.push({ clip, zero, at: zero + Math.min(length, i / 24) })
        }
      }
      for (const { clip } of conditions) {
        clip.start = clip.end = Infinity
      }
      for (const plan of plans) {
        plan.clips.sort((a, b) => a.start - b.start)
      }
      for (const { plan, clip } of pickups) {
        if (!clip.waitFor) {
          schedulePickup(plan, clip)
        }
      }
      schedule.sort((a, b) => b.at - a.at)
      while (schedule.length) {
        const { clip, at, zero } = schedule.pop()!
        if (contacts.has(clip)) {
          continue
        }
        reset()
        poseAt(at, clip)
        if (!clip.contactKey || !contacts.has(clip)) {
          continue
        }
        const delay = at - zero + (clip.waitFor ? clip.start - conditions.find(c => c.clip === clip)!.start : 0)
        for (const next of conditions) {
          if (next.clip.waitFor !== clip.contactKey) {
            continue
          }
          next.clip.start = next.start + delay
          next.clip.end = next.end + delay
          next.plan.clips.sort((a, b) => a.start - b.start)
          if (next.clip.kind === "attach" && next.clip.bone) {
            schedulePickup(next.plan, next.clip)
            schedule.sort((a, b) => b.at - a.at)
          }
        }
      }
      missed = Array.from(new Set(pickups.filter(p => Number.isFinite(p.clip.start) && !contacts.has(p.clip)).map(p => p.prop)))
      reset()
    }
    poseAt(time)
    return time === undefined ? [] : missed
  }
  return {
    sample,
    plans,
    dispose() {
      players.forEach(player => player.dispose())
    },
  }
}
