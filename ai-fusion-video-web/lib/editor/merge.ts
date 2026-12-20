import type { Draft, Position, WritingNote } from "./types"
import type { Edit, Motion, World } from "./truman"

// 对象的三维坐标、同一机位的运镜与焦距、互相触发的动作轨道分别作为整体，不能拆开拼接。
type Adjustment = { edits: Edit[]; motion: Motion }

function adjustments(world: World) {
  const groups = new Map<string, Adjustment>()
  function group(key: string) {
    let row = groups.get(key)
    if (!row) {
      row = { edits: [], motion: {} }
      groups.set(key, row)
    }
    return row
  }
  for (const edit of [...world.edits].sort((a, b) => a.axis.localeCompare(b.axis))) {
    group((edit.axis === "focalLength" ? "机位 " : "物体 ") + (edit.index + 1)).edits.push(edit)
  }
  for (const [path, value] of Object.entries(world.motion ?? {}).sort(([a], [b]) => a.localeCompare(b))) {
    const [, section, index] = path.split("/")
    const name = section === "cameras" ? "机位 " + (Number(index) + 1) : section === "life" ? "动作轨道" : "场景光照"
    group(name).motion[path] = value
  }
  return groups
}

function combineScene(base: World, mine: World, latest: World, conflicts: string[]): World | undefined {
  const files = (world: World) => JSON.stringify([world.scene, world.models, world.library, world.links])
  if (files(mine) !== files(base) || files(latest) !== files(base)) {
    conflicts.push("场景原件或镜头绑定")
    return
  }
  const original = adjustments(base)
  const local = adjustments(mine)
  const remote = adjustments(latest)
  const edits: Edit[] = []
  const motion: Motion = {}
  for (const name of new Set([...original.keys(), ...local.keys(), ...remote.keys()])) {
    const source = JSON.stringify(original.get(name))
    const a = JSON.stringify(local.get(name))
    const b = JSON.stringify(remote.get(name))
    if (a !== source && b !== source && a !== b) {
      conflicts.push(name)
      continue
    }
    const selected = a !== source ? local.get(name) : remote.get(name)
    if (selected) {
      edits.push(...selected.edits)
      Object.assign(motion, selected.motion)
    }
  }
  if (conflicts.length) {
    return
  }
  if (edits.length > 1524 || edits.some(row => row.axis === "focalLength" && row.index >= 24) ||
      Object.keys(motion).length > 2048) {
    conflicts.push("调整数量超限")
    return
  }
  const result = { ...latest, edits }
  if (Object.keys(motion).length) {
    result.motion = motion
  } else {
    delete result.motion
  }
  return result
}

function equal(a: Position, b: Position) {
  return a.x === b.x && a.z === b.z && a.yaw === b.yaw &&
    a.staging?.view === b.staging?.view && a.staging?.extras === b.staging?.extras &&
    a.staging?.motion === b.staging?.motion && a.staging?.light === b.staging?.light
}

// 镜头身份不可更换。自由试排的时间轴按整体合并，机位与人物站位不可拆开。
export function proposeMerge(base: Draft, mine: Draft, latest: Draft, conflicts: string[] = []): Draft | undefined {
  if ("shots" in base && "shots" in mine && "shots" in latest) {
    // 排镜与时码、对白来源和手动选机位一起复核，不能把候选静默拼进另一端的版本。
    const baseline = JSON.stringify(base.coverage)
    if (JSON.stringify(mine.coverage) !== baseline || JSON.stringify(latest.coverage) !== baseline) {
      return
    }
    const localWorld = JSON.stringify(mine.truman)
    const remoteWorld = JSON.stringify(latest.truman)
    const sourceWorld = JSON.stringify(base.truman)
    let scene = localWorld !== sourceWorld ? mine.truman : latest.truman
    if (localWorld !== sourceWorld && remoteWorld !== sourceWorld && localWorld !== remoteWorld) {
      if (!base.truman || !mine.truman || !latest.truman) {
        return
      }
      scene = combineScene(base.truman, mine.truman, latest.truman, conflicts)
      if (!scene) {
        return
      }
    }
    const sameTimes = (a: typeof base, b: typeof base) => a.shots.every((shot, i) =>
      shot.startMs === b.shots[i].startMs && shot.endMs === b.shots[i].endMs)
    if (!sameTimes(mine, base) && !sameTimes(latest, base) && !sameTimes(mine, latest)) {
      return
    }
    if (base.coverage && (!sameTimes(mine, base) || !sameTimes(latest, base))) {
      return
    }
    const shots = sameTimes(mine, base) ? [...latest.shots] :
      mine.shots.map((shot, i) => ({ ...shot, action: latest.shots[i].action }))
    // 新建绑定和另一端的时长修改不能自动拼成一个不等长的镜头。
    const bound = localWorld !== sourceWorld ? mine : latest
    for (const link of bound.truman?.links ?? []) {
      const index = bound.shots.findIndex(row => row.shot.id === link.shotId)
      const original = bound.shots[index]
      if (shots[index].endMs - shots[index].startMs !== original.endMs - original.startMs) {
        return
      }
    }
    const positions = { ...latest.positions }
    for (const [i, source] of base.shots.entries()) {
      const id = source.shot.id
      const local = mine.shots[i]
      const remote = latest.shots[i]
      if (local.action !== source.action) {
        if (remote.action !== source.action && remote.action !== local.action) {
          return
        }
        shots[i] = { ...shots[i], action: local.action }
      }
      if (!equal(mine.positions[id], base.positions[id])) {
        if (!equal(latest.positions[id], base.positions[id]) && !equal(latest.positions[id], mine.positions[id])) {
          return
        }
        positions[id] = mine.positions[id]
      }
    }
    const result = { ...latest, shots, positions }
    if (scene) {
      result.truman = scene
    }
    return result
  }
  if ("lines" in base && "lines" in mine && "lines" in latest) {
    const own = [mine.description, mine.reason, ...mine.lines]
    const other = [latest.description, latest.reason, ...latest.lines]
    const original = [base.description, base.reason, ...base.lines]
    for (const [i, value] of own.entries()) {
      if (value !== original[i]) {
        if (other[i] !== original[i] && other[i] !== value) {
          return
        }
        other[i] = value
      }
    }
    const [description, reason, ...lines] = other
    const result = { ...latest, description, reason, lines }
    // 不能将一方的新对白套到另一方新选的时段。镜头引用和该行正文一起比较。
    const windows = { ...latest.windows }
    for (const key of new Set([base, mine, latest].flatMap(draft => Object.keys(draft.windows ?? {})))) {
      const row = Number(key) - 1
      const old = JSON.stringify(base.windows?.[key])
      const local = JSON.stringify(mine.windows?.[key])
      const remote = JSON.stringify(latest.windows?.[key])
      if (local !== remote && (local !== old && (remote !== old || latest.lines[row] !== base.lines[row]) ||
        remote !== old && mine.lines[row] !== base.lines[row])) {
        conflicts.push("第 " + key + " 行对白时段")
        return
      }
      if (local !== old) {
        if (mine.windows?.[key]) {
          windows[key] = mine.windows[key]
        } else {
          delete windows[key]
        }
      }
    }
    if (Object.keys(windows).length) {
      result.windows = windows
    } else {
      delete result.windows
    }
    const notes: Record<string, WritingNote> = {}
    for (const key of new Set([base, mine, latest].flatMap(draft => Object.keys(draft.notes ?? {})))) {
      const item: WritingNote = {}
      for (const name of ["comment", "alternative"] as const) {
        const old = base.notes?.[key]?.[name]
        const local = mine.notes?.[key]?.[name]
        const remote = latest.notes?.[key]?.[name]
        if (local !== old && remote !== old && local !== remote) {
          conflicts.push((key === "0" ? "场景描述" : "第 " + key + " 行") + (name === "comment" ? "批注" : "备选"))
          return
        }
        const text = local === old ? remote : local
        if (text !== undefined) {
          item[name] = text
        }
      }
      if (Object.keys(item).length) {
        notes[key] = item
      }
    }
    if (Object.keys(notes).length) {
      result.notes = notes
    } else {
      delete result.notes
    }
    return result
  }
  if ("marks" in base && "marks" in mine && "marks" in latest) {
    const local = new Map(mine.marks.map(mark => [mark.timeMs, mark]))
    const remote = new Map(latest.marks.map(mark => [mark.timeMs, mark]))
    const original = new Map(base.marks.map(mark => [mark.timeMs, mark]))
    for (const time of original.keys()) {
      if (!local.has(time) || !remote.has(time)) {
        return
      }
    }
    for (const [time, mark] of local) {
      const before = original.get(time)
      const current = remote.get(time)
      if (mark.note !== before?.note) {
        if (current && current.note !== before?.note && current.note !== mark.note) {
          return
        }
        remote.set(time, mark)
      }
    }
    if (remote.size <= 500) {
      return { ...latest, marks: [...remote.values()].sort((a, b) => a.timeMs - b.timeMs) }
    }
  }
}
