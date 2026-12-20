// Adapted from Toonflow-app 2112d7cd, trumanMap/src/shotCoverage.ts. See editor-packages/previs/Toonflow.LICENSE.
import type { Previs, Timing } from "./types"

export type DialogueCamera = 0 | 1 | 2 | 3 | 4 | 5 | 6
export type DialogueCut = {
  id: string
  kind: "window" | "open" | "close" | "line" | "reaction" | "rhythm"
  startMs: number
  endMs: number
  camera: DialogueCamera
  line?: number
  window?: number
}
export type Coverage = {
  mode: Timing
  names: string[]
  windows: string[]
  cuts: DialogueCut[]
}
export type SourceWindow = { endMs: number; dialogue: string }
type Line = { window: number; raw: string; text: string; camera: DialogueCamera }

export const beatNames = {
  window: "锁时", open: "开场", close: "收尾", line: "对白或动作", reaction: "反应", rhythm: "节奏",
}

const narrator = /^(旁白|画外音|字幕|解说|OS|VO|V\.O\.|O\.S\.)$/i
const off = /(O\.?S\.?|V\.?O\.?|画外音|内心独白|独白)[）)]?\s*$/i
const labelled = /^(?:【([^】]+)】|([^：:]+)[：:])\s*(.+)$/
const action = /^[（(【[].*[）)】\]]$/u
const links = /https?:\/\/|file:|data:|blob:|media:\/\//i

function roleName(label: string) {
  return label.replace(/[（(].*$/, "").replace(off, "").trim()
}

export function dialogueRows(windows: string[]) {
  return windows.flatMap((text, window) => text.split(/\r?\n/).map(raw => ({ raw: raw.trim(), window }))
    .filter(row => row.raw))
}

export function speakerNames(windows: string[]): string[] {
  const names = new Set<string>()
  for (const { raw } of dialogueRows(windows)) {
    const match = raw.match(labelled)
    if (match && !action.test(raw)) {
      const label = (match[1] ?? match[2]).trim()
      if (!narrator.test(label)) {
        names.add(roleName(label))
      }
    }
  }
  const cast = Array.from(names)
  if (cast.length >= 2) {
    return cast
  }
  return [cast[0] ?? "甲", cast[0] === "乙" ? "甲" : "乙"]
}

export function invalidName(name: string) {
  return !name || name.trim() !== name || name.length > 20 || /[：:【】\r\n]/.test(name) ||
    links.test(name) || narrator.test(name) || roleName(name) !== name
}

// 按原镜读取显式角色，不能把未登记角色或多人无标注对白猜成轮流发言。
export function parseWindows(names: Coverage["names"], windows: string[]) {
  const rows = dialogueRows(windows)
  const lines: Line[] = []
  const error = (message: string, index?: number) => ({ message, index, lines })
  if (names.length < 2 || names.length > 6) {
    return error("每场可排 2–6 位角色，请核对角色和对白")
  }
  if (names.some(invalidName) || new Set(names).size !== names.length) {
    return error("请填写不同的角色名，每个最多 20 字，表演提示写在对白中")
  }
  const bad = windows.findIndex(text => text.length > 4000 || links.test(text) || /\r(?!\n)/.test(text))
  if (bad !== -1) {
    return error("请移除第 " + (bad + 1) + " 镜的链接或异常换行，每镜最多 4000 字", bad)
  }
  if (rows.length > 60) {
    return error("对白排镜最多支持 60 行对白和动作，请分场排演", rows[60].window)
  }
  const explicit = rows.some(({ raw }) => !action.test(raw) && labelled.test(raw))
  let previous: DialogueCamera = names.length === 2 ? 2 : 0
  for (const { raw, window } of rows) {
    const match = raw.match(labelled)
    let camera: DialogueCamera = 0
    let text = raw
    if (!action.test(raw)) {
      if (match) {
        const label = (match[1] ?? match[2]).trim()
        if (!narrator.test(label)) {
          const role = names.indexOf(roleName(label))
          if (role < 0) {
            return error("第 " + (window + 1) + " 镜的角色与上方姓名不符，请核对", window)
          }
          const listener = names.length === 2 ? 2 - role : previous !== role + 1 ? previous : 0
          camera = (off.test(label) ? listener : role + 1) as DialogueCamera
          text = match[3].trim()
        } else {
          text = label + "：" + match[3].trim()
        }
      } else if (/^[【]|[：:]$/.test(raw)) {
        return error("请补全第 " + (window + 1) + " 镜的角色和对白", window)
      } else if (names.length > 2) {
        return error("请为第 " + (window + 1) + " 镜的对白标注角色，动作用括号标出", window)
      } else if (!explicit) {
        camera = previous === 1 ? 2 : 1
      }
    }
    if (camera) {
      previous = camera
    }
    lines.push({ raw, text, camera, window })
  }
  return error("")
}

export function estimateMs(text: string) {
  return Math.max(1500, Math.min(12000, 800 + Array.from(text.replace(/\s/g, "")).length * 250))
}

function rhythm(total: number, count: number) {
  if (count > 2) {
    // 多人无对白时先建立空间，时长足够才分配单人机位。每个切点落在 10 毫秒网格。
    const singles = total >= (count + 2) * 650
    const size = Math.max(Math.ceil(total / 4000), singles ? count + 2 : 1)
    return Array.from({ length: size }, (_, i) => ({
      camera: (singles && i && i < size - 1 ? (i - 1) % count + 1 : 0) as DialogueCamera,
      endMs: i === size - 1 ? total : Math.round((i + 1) * total / size / 10) * 10,
    }))
  }
  const cuts: { camera: DialogueCamera; endMs: number }[] = []
  if (total < 15000) {
    let end = 0
    for (const [camera, percent] of [[0, 30], [1, 25], [2, 25], [0, 20]] as const) {
      end = cuts.length === 3 ? total : Math.round((end + total * percent / 100) / 10) * 10
      cuts.push({ camera, endMs: end })
    }
    return cuts
  }
  const pattern = [0, 1, 2, 1, 2] as const
  let time = 0
  while (time < total) {
    const camera = pattern[cuts.length % pattern.length]
    const end = time + (camera ? 3000 : 4000)
    time = total - end < 2000 ? total : end
    cuts.push({ camera, endMs: time })
  }
  const last = cuts.at(-1)!
  if (last.camera && total - cuts.at(-2)!.endMs >= 4000) {
    last.endMs -= 2500
    cuts.push({ camera: 0, endMs: total })
  } else {
    last.camera = 0
  }
  return cuts
}

export function planDialogue(draft: Previs, mode: Timing, names: Coverage["names"], windows: string[]): Coverage {
  const { lines, message } = parseWindows(names, windows)
  if (message) {
    throw new Error(message)
  }
  const cuts: DialogueCut[] = []
  const total = draft.shots.at(-1)!.endMs
  if (mode === "locked") {
    for (const [i, shot] of draft.shots.entries()) {
      const { startMs, endMs } = shot
      if (endMs !== draft.sourceWindows![i].endMs) {
        throw new Error("镜头时长已调整，请从原锁时工程排演")
      }
      const speakers = new Set(lines.filter(line => line.window === i).map(line => line.camera))
      const silent = !lines.length && i > 0 && i < draft.shots.length - 1
      const camera = speakers.size === 1 ? [...speakers][0] : silent ? ((i - 1) % names.length + 1) as DialogueCamera : 0
      cuts.push({ id: shot.shot.id, kind: "window", startMs, endMs, camera })
    }
  } else if (lines.length) {
    let time = 0
    function append(kind: DialogueCut["kind"], camera: DialogueCamera, duration: number, line?: number) {
      cuts.push({ id: crypto.randomUUID(), kind, camera, startMs: time, endMs: time + duration,
        ...(line !== undefined && { line, window: lines[line].window }) })
      time += duration
    }
    append("open", 0, 2500)
    let beats = 0
    for (const [i, line] of lines.entries()) {
      append("line", line.camera, estimateMs(line.text), i)
      const next = lines[i + 1]
      if (next && line.camera && next.camera && next.camera !== line.camera &&
          /[？?！!…]["”’」』]?$/.test(line.text.trim()) && beats < Math.ceil(lines.length / 3)) {
        append("reaction", next.camera, 1200)
        beats++
      }
    }
    append("close", 0, 2000)
  } else {
    if (total < 1250 || total > 400000) {
      throw new Error("无对白的自由排镜支持 1.25 至 400 秒，请核对场长")
    }
    let start = 0
    for (const { camera, endMs } of rhythm(total, names.length)) {
      if (endMs - start < 250) {
        throw new Error("分段不足 0.25 秒，请增加时长")
      }
      cuts.push({ id: crypto.randomUUID(), kind: "rhythm", camera, startMs: start, endMs })
      start = endMs
    }
  }
  return { names, windows, mode, cuts }
}

// 固定两位 1.8 米白模相对而立。以两人连线的 +Z 侧为镜头侧，沿用 Toonflow 双人取景。
export const pairFrames = [
  { position: { x: 0, y: 1.83, z: 3.5 }, target: { x: 0, y: 1.53, z: 0 }, focalLength: 30 },
  { position: { x: 1.8, y: 1.58, z: 0.55 }, target: { x: -0.9, y: 1.53, z: 0 }, focalLength: 45 },
  { position: { x: -1.8, y: 1.58, z: 0.55 }, target: { x: 0.9, y: 1.53, z: 0 }, focalLength: 45 },
]

export function dialogueSet(count: number) {
  if (count === 2) {
    const actors = [{ x: -0.9, z: 0, yaw: 90 }, { x: 0.9, z: 0, yaw: -90 }]
    return { actors, cameras: pairFrames }
  }
  // 以中心线对称的浅弧站位保留人物左右顺序。全部特写位于同一侧，朝被摄角色内偏取景。
  const actors = Array.from({ length: count }, (_, i) => {
    const x = (i - (count - 1) / 2) * 1.4
    return { x, z: x * x * 0.065, yaw: -Math.atan(x / 2.2) * 180 / Math.PI }
  })
  const wide = {
    position: { x: 0, y: 1.65, z: (count * 1.4 + 1) * 30 / 36 + actors[0].z },
    target: { x: 0, y: 1, z: 0 }, focalLength: 30,
  }
  const singles = actors.map(({ x, z, yaw }) => {
    const angle = yaw * Math.PI / 270
    return {
      position: { x: x + Math.sin(angle) * 2.35, y: 1.55, z: z + Math.cos(angle) * 2.35 },
      target: { x, y: 1.41, z }, focalLength: 50,
    }
  })
  return { actors, cameras: [wide, ...singles] }
}

export function cameraNames(names: Coverage["names"]) {
  return names.length === 2 ? ["双人全景", "过肩拍" + names[0], "过肩拍" + names[1]] :
    ["多人全景", ...names.map(name => "近景 · " + name)]
}

// 按半开区间对照时间重叠。对白来源与时间重叠可能不同，两者都不构成正式镜头绑定。
export function compareDialogue(draft: Previs, plan: Coverage) {
  const windows = draft.sourceWindows!
  const originals = draft.shots.map(({ shot }, index) => ({
    shot, index, startMs: index ? windows[index - 1].endMs : 0, endMs: windows[index].endMs, candidates: [] as string[],
  }))
  const rows = dialogueRows(plan.windows)
  const cuts = plan.cuts.map((cut, index) => {
    const sources = originals.filter(row => row.endMs > cut.startMs && row.startMs < cut.endMs)
    for (const source of sources) {
      source.candidates.push(cut.id)
    }
    const text = cut.kind === "window" ? plan.windows[index] : cut.line !== undefined ? rows[cut.line].raw : ""
    return { ...cut, text, sources }
  })
  const sourceMs = originals.at(-1)!.endMs
  const durationMs = cuts.at(-1)!.endMs
  return { originals, cuts, sourceMs, durationMs, deltaMs: durationMs - sourceMs }
}

export function dialogueSheet(draft: Previs, documentId: string, revision: number, digest: string) {
  const plan = draft.coverage!
  const report = compareDialogue(draft, plan)
  const names = cameraNames(plan.names)
  const stage = dialogueSet(plan.names.length)
  return {
    documentId, revision, digest, purpose: "dialogue-sheet", ...plan,
    actors: stage.actors.map((point, i) => ({ ...point, name: plan.names[i] })),
    cameras: stage.cameras.map((frame, i) => ({ ...frame, name: names[i] })),
    ...report,
    cuts: report.cuts.map(({ sources, ...cut }) => ({ ...cut, overlaps: sources.map(source => source.shot.id) })),
  }
}
