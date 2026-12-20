// Toonflow-app 2112d7cd · trumanMap 的演绎、镜头跟踪与骨骼协议。MIT 许可见预演包。
// 这些字段在早期修订中仅作原件存储。此处只投影预演会读取的值，绝不重写原件。
import { z } from "zod"

const id = z.string().trim().min(1).max(160)
const range = (min: number, max: number) => z.number().min(min).max(max)
const triple = (n: z.ZodNumber) => z.tuple([n, n, n])
const coordinate = range(-10000, 10000)
const point = triple(coordinate)
const time = range(0, 86400)
const angle = range(-180, 180)
const features = ["Clavicle", "UpperArm", "ForeArm", "Hand", "Fingers", "Thigh", "Shin", "Foot", "Toe"]
const bones = new Set(["hips", "spine", "chest", "neck", "head", "headTip",
  ...features.flatMap(part => ["left" + part, "right" + part])])

function ordered(frames: { time: number }[]) {
  return frames.every((frame, i) => i === 0 ? frame.time === 0 : frame.time > frames[i - 1].time)
}

const motion = z.object({
  loop: z.boolean().optional(),
  keyframes: z.array(z.object({
    time: range(0, 300),
    hipsOffset: z.tuple([range(-1, 1), range(-0.75, 1), range(-1, 1)]).optional(),
    rotations: z.record(z.string().refine(key => bones.has(key)), triple(angle)).optional(),
  }).refine(frame => frame.hipsOffset || Object.keys(frame.rotations ?? {}).length > 0))
    .min(2).max(32).refine(ordered),
})
const action = {
  motion: motion.optional(),
  target: id.optional(),
  action: z.enum(["wait", "observe", "rest", "graze", "work", "interact"]).optional(),
  animation: id.optional(),
}
const rate = range(0.1, 8)
const basic = {
  id, start: time, sourceIn: time, sourceOut: time, sourceDuration: range(0.001, 86400), rate,
  enabled: z.boolean().optional(),
  trigger: z.object({ trackId: id, clipId: id }).optional(),
}
const clip = z.discriminatedUnion("kind", [
  z.object({ ...basic, kind: z.literal("move"), points: z.array(point).min(2).max(64) }),
  z.object({ ...basic, kind: z.literal("pose"), ...action }),
  z.object({ ...basic, kind: z.literal("transform"), pivot: point.optional(),
    keyframes: z.array(z.object({
      time, position: point.optional(), rotation: point.optional(), scale: triple(z.number().positive().max(1000)).optional(),
    }).refine(frame => frame.position || frame.rotation || frame.scale)).min(2).max(64).refine(ordered),
  }),
  z.object({ ...basic, kind: z.literal("attach"), targetId: id, bone: id.optional(),
    position: point.optional(), rotation: point.optional() }),
  z.object({
    ...basic, kind: z.literal("effect"), effect: z.enum(["fire", "smoke", "explosion"]),
    intensity: range(0.1, 3).optional(), offset: point.optional(), strength: range(0.1, 30).optional(),
    parts: z.array(id).min(1).max(32).refine(list => new Set(list).size === list.length).optional(),
  }),
]).refine(c => c.sourceIn < c.sourceOut && c.sourceOut <= c.sourceDuration &&
  (c.kind !== "effect" || c.effect === "explosion" || !c.parts && c.strength === undefined) &&
  (c.kind !== "transform" || c.keyframes.at(-1)!.time <= c.sourceDuration))
const track = z.object({
  id, objectId: id, enabled: z.boolean().optional(), scenarioId: id.optional(),
  startAt: z.int().min(0).max(86399).optional(),
  controller: z.literal("object").optional(),
  mode: z.enum(["ground", "air", "water", "road", "path"]).optional(),
  parkour: z.boolean().optional(), speed: range(0.1, 30).optional(),
  points: z.array(point).min(1).max(64),
  teleports: z.array(z.int().min(0).max(63)).max(64).optional(),
  segmentSeconds: z.array(time).max(64).optional(),
  events: z.array(z.object({
    at: z.int().min(0).max(63), clipId: id.optional(), seconds: range(0, 300).optional(),
    sourceIn: time.optional(), sourceOut: time.optional(), rate: rate.optional(), ...action,
  })).max(64).optional(),
  clips: z.array(clip).max(128).optional(),
}).refine(t => (t.segmentSeconds?.length ?? 0) <= t.points.length &&
  !t.teleports?.some(i => i >= t.points.length - 1) && !t.events?.some(e => e.at >= t.points.length) &&
  new Set(t.events?.map(e => e.at)).size === (t.events?.length ?? 0) &&
  new Set(t.clips?.map(c => c.id)).size === (t.clips?.length ?? 0) &&
  !t.clips?.some(c => c.enabled !== false && c.trigger && !t.controller) &&
  !t.clips?.some(c => t.controller ? c.kind === "move" : c.kind !== "move" && c.kind !== "pose"))
const tracking = z.object({
  objectId: id.optional(),
  point: z.object({ x: coordinate, y: coordinate, z: coordinate }).optional(),
  mode: z.enum(["aim", "follow"]), smooth: range(0, 3).optional(), deadzone: range(0, 30).optional(),
  limit: range(5, 180).optional(), stabilize: range(0, 1).optional(),
}).refine(t => t.objectId || t.point)

const hour = range(0, 24)
const surfaces = z.array(z.int().min(0).max(58)).max(66049)
const color = z.string().regex(/^#[0-9a-fA-F]{6}$/)
const terrain = z.object({
  size: range(20, 1024),
  segments: z.int().min(1).max(256),
  heights: z.array(coordinate).max(66049),
  surfaces,
  surfacePaint: z.object({
    segments: z.union([z.literal(256), z.literal(512), z.literal(1024)]),
    data: z.string().min(24).max(Math.ceil((1025 ** 2 * 4 + 65536) / 3) * 4),
    styles: z.array(z.object({ surface: z.int().min(0).max(58), color })).min(1).max(256).optional(),
  }).optional(),
  surfaceBlend: z.object({ surfaces, weights: z.array(range(0, 1)).max(66049) }).optional(),
  surfaceColors: z.record(z.string().regex(/^(?:[0-9]|[1-4][0-9]|5[0-8])$/), color).optional(),
  waterLevels: z.array(coordinate.nullable()).max(66049).optional(),
  waterColors: z.record(z.string().regex(/^(?:0|[1-9][0-9]{0,4})$/), color).optional(),
}).refine(value => {
  const count = (value.segments + 1) ** 2
  return [value.heights, value.surfaces, value.surfaceBlend?.surfaces, value.surfaceBlend?.weights, value.waterLevels]
    .every(items => !items || items.length === count) &&
    Object.keys(value.waterColors ?? {}).every(key => Number(key) < count)
})

export type Landscape = z.infer<typeof terrain>
export const performanceSource = z.object({
  terrain: terrain.optional(),
  objects: z.array(z.object({
    id, visible: z.boolean(), asset: z.object({ shape: z.string().optional() }),
  })).max(500).refine(items => new Set(items.map(item => item.id)).size === items.length),
  time: z.object({ hour }).optional(),
  weather: z.object({
    hour: hour.optional(), timeOfDay: z.enum(["day", "sunset", "night"]).optional(),
    condition: z.enum(["clear", "cloudy", "rain", "snow", "fog"]).optional(),
    intensity: range(0, 1).optional(), wind: range(0, 1).optional(), windDirection: range(-360, 360).optional(),
    auroraColor: color.optional(), auroraDirection: range(0, 360).optional(),
    layers: z.record(z.string().max(32), range(0, 1)).optional(),
  }).optional(),
  life: z.object({
    enabled: z.boolean(),
    tracks: z.array(track).max(240).optional(),
    scenarios: z.array(z.object({ id, enabled: z.boolean() })).max(12).optional(),
  }).optional(),
  objectGroups: z.array(z.object({ objectIds: z.array(id).max(500) })).max(500).optional(),
  cameras: z.array(z.object({
    enabled: z.boolean().optional(), track: tracking.optional(),
    shots: z.array(z.object({ front: z.int().min(0).max(1000000).optional(), track: tracking.optional() })).max(64).optional(),
  })).max(24).optional(),
})

export type SourceTrack = z.infer<typeof track>
export type SourceClip = z.infer<typeof clip>
export type SourceTracking = z.infer<typeof tracking>
