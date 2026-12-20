import { performanceSource, type SourceClip, type SourceTrack, type SourceTracking } from "./performance-source"

type Point = SourceTrack["points"][number]
type Range = { waitFor?: string; maxDelay?: number; contactKey?: string; start: number; end: number; sourceIn: number; rate: number }
type Move = Range & { kind: "move"; points: Point[]; duration: number }
type Pose = Range & Pick<Extract<SourceClip, { kind: "pose" }>, "kind" | "motion" | "action" | "animation"> & { target?: number }
type Transform = Range & Pick<Extract<SourceClip, { kind: "transform" }>, "kind" | "keyframes" | "pivot">
type Attach = Range & Pick<Extract<SourceClip, { kind: "attach" }>, "kind" | "position" | "rotation" | "bone"> & { target: number }
type Effect = Range & Pick<Extract<SourceClip, { kind: "effect" }>, "kind" | "effect" | "offset" | "intensity" | "strength" | "parts">
type Clip = Move | Pose | Transform | Attach | Effect
type Plan = { object: number; start: number; origin?: Point; clips: Clip[]; members: number[] }
export type Tracking = Omit<SourceTracking, "objectId"> & { object?: number }

function distance(a: Point, b: Point) {
  return Math.hypot(a[0] - b[0], a[1] - b[1], a[2] - b[2])
}

// 第 1 版既有逐点事件，也有逐段编排。与 Toonflow 的 getPerformanceClips 一样只在内存中展开旧轨道。
function points(track: SourceTrack, index: (id: string) => number, names: Map<string, Clip>,
  library?: Map<string, number>) {
  const clips: Clip[] = []
  const route = track.points
  const count = route.length >= 3 && distance(route[0], route.at(-1)!) <= 0.001 ? route.length - 1 : route.length
  const speed = track.speed ?? (track.mode === "road" ? 5.5 : track.parkour ? 5 : 1.35)
  let start = 0
  for (let i = 0; i < count; i++) {
    if (i > 0) {
      const path = [route[i - 1], route[i]]
      const seconds = track.segmentSeconds?.[i - 1] || distance(path[0], path[1]) / speed
      const jump = track.teleports?.includes(i - 1) || seconds <= 0.001 || distance(path[0], path[1]) <= 0.001
      const end = start + (jump ? 0 : seconds)
      const clip: Move = { kind: "move", points: path, start, end, duration: end - start, rate: 1, sourceIn: 0 }
      if (!jump) {
        names.set("move" + i, clip)
      }
      clips.push(clip)
      start = end
    }
    const event = track.events?.find(e => e.at === i)
    if (!event || event.seconds === 0) {
      continue
    }
    const sourceIn = event.sourceIn ?? 0
    const rate = event.rate ?? 1
    const sourceOut = event.sourceOut ?? (event.seconds !== undefined ?
      sourceIn + event.seconds * rate : event.animation ? library!.get(event.animation)! : event.motion?.keyframes.at(-1)?.time ?? 3)
    if (sourceOut <= sourceIn || event.animation && sourceOut > library!.get(event.animation)! + 0.001) {
      throw new Error("请核对演绎事件的入点和出点")
    }
    const end = start + (sourceOut - sourceIn) / rate
    const clip: Pose = { kind: "pose", start, end, sourceIn, rate, action: event.action, motion: event.motion, animation: event.animation,
      target: event.target ? index(event.target) : undefined }
    names.set(event.clipId ?? "event" + i, clip)
    clips.push(clip)
    start = end
  }
  return clips
}

function clipPlan(item: SourceClip, index: (id: string) => number): Clip {
  const { kind, start, rate, sourceIn, sourceOut } = item
  const range = { start, end: start + (sourceOut - sourceIn) / rate, sourceIn, rate }
  switch (kind) {
    case "move":
      return { ...range, kind, points: item.points, duration: item.sourceDuration }
    case "pose":
      return { ...range, kind, motion: item.motion, animation: item.animation, action: item.action, target: item.target ? index(item.target) : undefined }
    case "effect":
      return { ...range, kind, effect: item.effect, parts: item.parts, strength: item.strength, intensity: item.intensity, offset: item.offset }
    case "transform":
      return { ...range, kind, keyframes: item.keyframes, pivot: item.pivot }
    case "attach":
      return { ...range, kind, target: index(item.targetId), bone: item.bone, position: item.position, rotation: item.rotation }
  }
}

type Sequence = { plan: Plan; names: Map<string, Clip>; triggers: Map<Clip, NonNullable<SourceClip["trigger"]>> }

// Toonflow 的独立物体片段以触发源的首次开始时刻为基准。提前展开到统一时钟，跳播也能还原连续播放的排期。
function resolveTriggers(tracks: SourceTrack[], sequences: Map<string, Sequence>, omitted: Set<string>) {
  const sources = new Map(tracks.map(track => [track.id, track]))
  const active = new Set<string>()
  const resolved = new Set<string>()
  function visit(id: string) {
    const sequence = sequences.get(id)
    if (!sequence || resolved.has(id)) {
      return
    }
    if (active.has(id)) {
      throw new Error("请解除轨道之间的循环触发")
    }
    active.add(id)
    const { plan, names, triggers } = sequence
    const skipped = new Set<Clip>()
    for (const [clip, trigger] of triggers) {
      const { trackId, clipId } = trigger
      visit(trackId)
      const source = sequences.get(trackId)
      const event = source?.names.get(clipId)
      if (!source || !event) {
        const track = sources.get(trackId)
        const original = track?.clips?.find(item => item.id === clipId)
        if (!track || (!original && (source || track.clips))) {
          throw new Error("请核对道具触发源的轨道和片段")
        }
        omitted.add("触发源未参与预演的片段")
        skipped.add(clip)
        continue
      }
      if (event.kind === "attach" && event.bone) {
        event.contactKey = JSON.stringify([trackId, clipId])
        clip.waitFor = event.contactKey
        clip.maxDelay = (event.maxDelay ?? 0) + event.end - event.start
      } else if (event.waitFor) {
        clip.waitFor = event.waitFor
        clip.maxDelay = event.maxDelay
      }
      const offset = source.plan.start + event.start - plan.start
      clip.start += offset
      clip.end += offset
    }
    if (triggers.size) {
      for (const [name, clip] of names) {
        if (skipped.has(clip)) {
          names.delete(name)
        }
      }
      plan.clips = plan.clips.filter(clip => !skipped.has(clip)).sort((a, b) => a.start - b.start)
      // 触发片段不受本轨定时约束，可能早于同一道具的普通片段。
      const shift = Math.min(0, plan.clips[0]?.start ?? 0)
      plan.start += shift
      for (const clip of plan.clips) {
        clip.start -= shift
        clip.end -= shift
      }
    }
    active.delete(id)
    resolved.add(id)
  }
  for (const id of sequences.keys()) {
    visit(id)
  }
}

// 附着的道具最后采样，目标可以是另一件已经附着的道具。
function orderAttachments(plans: Plan[]) {
  const byObject = new Map(plans.map(plan => [plan.object, plan]))
  const ordered = new Set<Plan>()
  const active = new Set<Plan>()
  function visit(plan: Plan) {
    if (ordered.has(plan)) {
      return
    }
    if (active.has(plan)) {
      throw new Error("请解除道具之间的循环附着")
    }
    active.add(plan)
    for (const clip of plan.clips) {
      if (clip.kind === "attach") {
        const target = byObject.get(clip.target)
        if (target) {
          visit(target)
        }
      }
    }
    active.delete(plan)
    ordered.add(plan)
  }
  plans.forEach(visit)
  return Array.from(ordered)
}

export function rehearsal(scene: unknown, library?: Map<string, number>) {
  const result = performanceSource.safeParse(scene)
  if (!result.success) {
    if (result.error.issues.some(issue => issue.path[0] === "terrain")) {
      throw new Error("请核对地形网格的尺寸、顶点和材质数据")
    }
    throw new Error("请核对场景物体、演绎轨迹、动作关键帧和机位跟踪参数")
  }
  const { life, time, weather, cameras, objectGroups, objects } = result.data
  const lookup = new Map(objects.map((item, i) => [item.id, i]))
  function index(id: string) {
    const object = lookup.get(id)
    if (object === undefined) {
      throw new Error("请核对演绎或跟踪引用的场景物体")
    }
    return object
  }
  function tracking(value?: SourceTracking): Tracking | undefined {
    if (!value) {
      return
    }
    const { objectId, ...rest } = value
    return { ...rest, object: objectId ? index(objectId) : undefined }
  }
  const directors = cameras?.map(camera => ({
    enabled: camera.enabled !== false,
    track: tracking(camera.track),
    shots: camera.shots?.map(shot => ({ front: shot.front ?? 0, track: tracking(shot.track) })) ?? [],
  })) ?? []
  const sequences = new Map<string, Sequence>()
  const omitted = new Set<string>()
  if (weather?.layers && Object.entries(weather.layers).some(([key, amount]) =>
    amount > 0 && !["rain", "snow", "fog", "hail", "clouds", "haze", "blizzard", "dust", "sandstorm", "aurora", "rainbow", "thunder", "meteors"].includes(key))) {
    omitted.add("特殊天象")
  }
  let effects = 0
  const tracks = life?.enabled ? life.tracks ?? [] : []
  if (new Set(tracks.map(t => t.objectId)).size !== tracks.length || new Set(tracks.map(t => t.id)).size !== tracks.length) {
    throw new Error("请删除重复的演绎轨道")
  }
  const hour = time?.hour ?? weather?.hour ?? (weather?.timeOfDay === "sunset" ? 18 : weather?.timeOfDay === "night" ? 0 : 12)
  const groupOf = new Map(objectGroups?.flatMap(group => group.objectIds.map(id => [id, group] as const)))
  const independent = new Set(tracks.filter(t => t.controller === "object").map(t => t.objectId))
  const claimed = new Set<number>()
  let poses = 0
  let samples = 0
  for (const track of tracks) {
    const object = index(track.objectId)
    if (track.enabled === false || !objects[object].visible || claimed.has(object) ||
        track.scenarioId && !life?.scenarios?.some(item => item.id === track.scenarioId && item.enabled)) {
      continue
    }
    const explicit = track.clips?.filter(clip => clip.enabled !== false)
    const contacts = explicit?.filter(c => c.kind === "attach" && c.bone) ?? []
    if (contacts.some(c => c.kind === "attach" && (
        objects[index(c.targetId)].asset.shape !== "riggedPerson" || !objects[index(c.targetId)].visible ||
        !["leftHand", "rightHand", "leftFingers", "rightFingers"].includes(c.bone!)))) {
      omitted.add("非内置手骨拾取轨道")
      continue
    }
    for (const contact of contacts) {
      samples += 1 + Math.ceil(24 * (contact.sourceOut - contact.sourceIn) / contact.rate)
    }
    if (samples > 720) {
      throw new Error("拾取动作采样过长，请缩短接触片段或拆分场景")
    }
    const actions = explicit ? explicit.filter(c => c.kind === "pose") : track.events ?? []
    if (actions.some(action => action.animation && !library?.has(action.animation))) {
      omitted.add("外部动作库轨道")
      continue
    }
    if (explicit?.some(clip => clip.kind === "pose" && clip.animation &&
        Math.abs(clip.sourceDuration - library!.get(clip.animation)!) > 0.001)) {
      throw new Error("动作源时长与人物动作库不一致")
    }
    effects += explicit?.filter(c => c.kind === "effect").length ?? 0
    if (effects > 64) {
      throw new Error("同场最多预演 64 个粒子片段，请拆分演绎轨道")
    }
    const names = new Map<string, Clip>()
    const triggers: Sequence["triggers"] = new Map()
    const clips = explicit ? explicit.map(item => {
      const clip = clipPlan(item, index)
      names.set(item.id, clip)
      if (item.trigger) {
        triggers.set(clip, item.trigger)
      }
      return clip
    }).sort((a, b) => a.start - b.start) : track.controller ? [] : points(track, index, names, library)
    const members = track.controller ? [] : (groupOf.get(track.objectId)?.objectIds ?? [])
      .filter(id => id !== track.objectId && !independent.has(id)).map(index)
    const frames = clips.reduce((count, c) => count + (c.kind === "pose" ? c.motion?.keyframes.length ?? 0 : 0), 0)
    poses += frames
    if (frames > 256 || poses > 4096) {
      throw new Error("动作关键帧过多，请拆分演绎轨道")
    }
    const shapes = [object, ...members].map(i => objects[i].asset.shape)
    const animated = shapes.some(shape => shape === "riggedPerson" || shape === "person")
    if (actions.some(action => action.animation) && !animated) {
      omitted.add("静态物体的动作库轨道")
      continue
    }
    if (frames && !animated) {
      omitted.add("静态物体的自定义姿态")
    }
    if (shapes.includes("person") && (frames || actions.some(action => action.animation))) {
      omitted.add("胶囊人不具备的手臂、小腿和脚部关节")
    }
    claimed.add(object)
    members.forEach(i => claimed.add(i))
    const start = track.startAt === undefined ? 0 : (track.startAt - hour * 3600 + 86400) % 86400
    const plan = { object, members, clips, start, origin: track.controller ? undefined : track.points[0] }
    sequences.set(track.id, { plan, names, triggers })
  }
  const plans = Array.from(sequences.values(), item => item.plan)
  const earliest = Math.min(...plans.map(plan => plan.start))
  let duration = 0
  for (const plan of plans) {
    plan.start -= earliest
  }
  resolveTriggers(tracks, sequences, omitted)
  for (const plan of plans) {
    for (const clip of plan.clips) {
      duration = Math.max(duration, plan.start + clip.end + (clip.maxDelay ?? 0))
    }
  }
  // 旧版天气仅含单个 condition，新版可叠加多个独立强度的图层。
  const amount = (key: string) => (weather?.intensity ?? 0) *
    (weather?.layers ? weather.layers[key] ?? 0 : Number(key === weather?.condition))
  const climate = {
    rain: amount("rain"), snow: Math.max(amount("snow"), amount("blizzard")), hail: amount("hail"),
    mist: Math.max(amount("fog"), amount("haze"), amount("blizzard"), amount("dust"), amount("sandstorm")),
    cover: Math.max(amount("clouds"), amount("rain"), amount("snow")),
    wind: weather?.wind ?? 0, angle: weather?.windDirection ?? 45,
    aurora: amount("aurora"), hue: weather?.auroraColor, bearing: weather?.auroraDirection,
    rainbow: amount("rainbow"), thunder: amount("thunder"), meteors: amount("meteors"),
    sand: Math.max(amount("dust"), amount("sandstorm")),
  }
  return { climate, terrain: result.data.terrain, plans: orderAttachments(plans), directors, duration, omitted: Array.from(omitted) }
}

export type Rehearsal = ReturnType<typeof rehearsal>
