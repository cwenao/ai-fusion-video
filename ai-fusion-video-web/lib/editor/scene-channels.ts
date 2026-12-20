import type { Scene, Vector } from "./truman"
import type { SourceTrack } from "./performance-source"

export type Field = {
  name: string; label: string; value: number; min: number; max: number; defaultValue?: number
}
export type Route = { points: { x: number; z: number }[]; index: number }
export type Panel = { label: string; fields: Field[]; route?: Route }
export type Channel = { label: string; panels: Panel[] }

function field(name: string, label: string, value: number, min: number, max: number, defaultValue?: number): Field {
  return { name, label, value, min, max, defaultValue }
}

function triple(path: string, values: number[] | Vector, min = -10000, max = 10000) {
  return (["x", "y", "z"] as const).map((axis, i) => field(
    path + "/" + (Array.isArray(values) ? i : axis), axis.toUpperCase(),
    Array.isArray(values) ? values[i] : values[axis], min, max,
  ))
}

function route(label: string, path: string, values: Vector[] | number[][]): Channel {
  const points = values.map(value => Array.isArray(value) ? { x: value[0], z: value[2] } : value)
  return { label, panels: values.map((value, index) => ({
    label: "锚点 " + (index + 1), fields: triple(path + "/" + index, value), route: { points, index },
  })) }
}

export function lighting(scene: Scene): Channel[] {
  const light = scene.weather?.lighting
  if (!light) {
    return []
  }
  const azimuth = Math.atan2(5, 4) * 180 / Math.PI
  const elevation = Math.atan2(9, Math.hypot(4, 5)) * 180 / Math.PI
  const at = "/weather/lighting/"
  return [{ label: "场景灯光", panels: [{ label: "场景灯光", fields: [
    field(at + "sunIntensity", "主光强度", light.sunIntensity ?? 2.5, 0, 10, 2.5),
    field(at + "ambientIntensity", "补光强度", light.ambientIntensity ?? 1.6, 0, 3, 1.6),
    field(at + "sunAzimuth", "方位角（°）", light.sunAzimuth ?? azimuth, 0, 360, azimuth),
    field(at + "sunElevation", "高度角（°）", light.sunElevation ?? elevation, 0, 90, elevation),
  ] }] }]
}

export function cameraChannels(scene: Scene, camera: number, shot: number): Channel[] {
  const selected = scene.cameras![camera]
  const take = selected.shots?.[shot]
  const frame = take?.frame ?? selected.frame
  const at = "/cameras/" + camera + (take ? "/shots/" + shot : "")
  const f = at + "/frame"
  const channels: Channel[] = []
  if (take?.path) {
    channels.push(route("运镜轨迹", at + "/path", take.path))
  }
  if (take?.keys?.length) {
    channels.push({ label: "焦距与转向", panels: take.keys.map((key, index) => {
      const path = at + "/keys/" + index
      return { label: "关键帧 " + (index + 1) + " · " + (key.at * (take.end - take.start)).toFixed(2) + " 秒",
        fields: [
          field(path + "/at", "时间比例", key.at, 0, 1),
          field(path + "/focal", "焦距（mm）", key.focal, 12, 200),
          field(path + "/pan", "转向（°）", key.pan, -1440, 1440),
          field(path + "/tilt", "俯仰（°）", key.tilt, -1440, 1440),
          field(path + "/roll", "翻滚（°）", key.roll, -1440, 1440),
        ] }
    }) })
  }
  const panels: Panel[] = []
  if (!take?.path) {
    panels.push({ label: "机位坐标", fields: triple(f + "/position", frame.position) })
  }
  panels.push({ label: "注视点", fields: triple(f + "/target", frame.target) })
  if (take?.aimEnd) {
    panels.push({ label: "结束注视点", fields: triple(at + "/aimEnd", take.aimEnd) })
  }
  panels.push({ label: "取景参数", fields: [
    ...(take ? [field(f + "/focalLength", "起始焦距（mm）", frame.focalLength, 12, 200)] : []),
    field(f + "/roll", "横滚角（°）", frame.roll ?? 0, -180, 180, 0),
    ...(take ? [
      field(at + "/shake", "手持强度", take.shake ?? 0, 0, 1, 0),
      field(at + "/shakeRate", "手持节奏", take.shakeRate ?? 1, 0.25, 4, 1),
    ] : []),
  ] })
  channels.push({ label: "构图", panels })
  const track = (take ?? selected).track
  if (track) {
    const p = at + "/track"
    channels.push({ label: track.mode === "aim" ? "定点跟踪" : "跟随拍摄", panels: [
      { label: "云台", fields: [
        field(p + "/smooth", "平滑（秒）", track.smooth ?? 0.4, 0, 3, 0.4),
        field(p + "/deadzone", "死区（°）", track.deadzone ?? 0, 0, 30, 0),
        field(p + "/limit", "限位（°）", track.limit ?? 180, 5, 180, 180),
        field(p + "/stabilize", "防抖强度", track.stabilize ?? 0.5, 0, 1, 0.5),
      ] },
      ...(track.point ? [{ label: track.objectId ? "物体局部坐标" : "固定跟踪点", fields: triple(p + "/point", track.point) }] : []),
    ] })
  }
  return channels
}

const parts: Record<string, string> = {
  hips: "髋部", spine: "脊柱", chest: "胸部", neck: "颈部", head: "头部", headTip: "头顶",
  Clavicle: "锁骨", UpperArm: "上臂", ForeArm: "前臂", Hand: "手", Fingers: "手指",
  Thigh: "大腿", Shin: "小腿", Foot: "脚", Toe: "脚趾",
}
function boneName(name: string) {
  if (name.startsWith("left")) {
    return "左" + parts[name.slice(4)]
  }
  return name.startsWith("right") ? "右" + parts[name.slice(5)] : parts[name]
}

export function performerChannels(track: SourceTrack, index: number): Channel[] {
  const prefix = "/life/tracks/" + index
  const channels: Channel[] = []
  if (!track.clips && !track.controller) {
    channels.push(route("走位", prefix + "/points", track.points))
  }
  const items = track.clips ?? track.events ?? []
  for (const [i, item] of items.entries()) {
    const path = prefix + (track.clips ? "/clips/" : "/events/") + i
    const label = ("kind" in item ? "片段 " : "事件 ") + (i + 1)
    if ("enabled" in item && item.enabled === false) {
      continue
    }
    if ("kind" in item && item.kind === "move") {
      channels.push(route(label + " · 走位", path + "/points", item.points))
    } else if ("kind" in item && item.kind === "transform") {
      const panels: Panel[] = []
      item.keyframes.forEach((frame, n) => {
        const at = path + "/keyframes/" + n
        const time = frame.time + " 秒 · "
        if (frame.position) {
          panels.push({ label: time + "位移", fields: triple(at + "/position", frame.position) })
        }
        if (frame.rotation) {
          panels.push({ label: time + "旋转（°）", fields: triple(at + "/rotation", frame.rotation) })
        }
        if (frame.scale) {
          panels.push({ label: time + "缩放", fields: triple(at + "/scale", frame.scale, Number.MIN_VALUE, 1000) })
        }
      })
      channels.push({ label: label + " · 道具变换", panels })
    } else if ("motion" in item && item.motion) {
      item.motion.keyframes.forEach((frame, n) => {
        const at = path + "/motion/keyframes/" + n
        const panels: Panel[] = []
        if (frame.hipsOffset) {
          const fields = triple(at + "/hipsOffset", frame.hipsOffset, -1, 1)
          fields[1].min = -0.75
          panels.push({ label: "髋部偏移", fields })
        }
        for (const [name, angles] of Object.entries(frame.rotations ?? {})) {
          panels.push({ label: boneName(name) + "（°）", fields: triple(at + "/rotations/" + name, angles, -180, 180) })
        }
        channels.push({ label: label + " · 姿态 " + frame.time + " 秒", panels })
      })
    }
  }
  return channels
}
