import type { Position, Previs } from "./types"

// 历史回看按正式镜头定位。一个工程可包含多套机位，未绑定的场景和自由候选不占用本镜入口。
export function historyCamera(draft: Previs, shotId: string) {
  const link = draft.truman?.links?.find(item => item.shotId === shotId)
  const paired = draft.coverage?.mode === "locked"
  const staged = draft.positions[shotId].staging
  const primary = link ? "scene" : staged ? "stage" : paired ? "dialogue" : "unset"
  return { link, paired, primary }
}

// 机位沿舞台中心每 30° 一档，正反打在相同轴侧交替。边界上的正侧视图不判越轴。
export function crossesAxis(previous?: Position, current?: Position) {
  function side(p?: Position) {
    if (!p?.staging || p.staging.view === 3 || p.staging.view === 9) {
      return 0
    }
    return p.staging.view > 3 && p.staging.view < 9 ? -1 : 1
  }
  return side(previous) * side(current) < 0
}

export function stageScene(value: Previs) {
  const positions = { ...value.positions }
  let side = 1
  let alternate = 1
  for (const shot of value.shots) {
    const id = shot.shot.id
    const point = positions[id]
    if (point.staging) {
      const view = point.staging.view
      if (view !== 3 && view !== 9) {
        side = view > 3 && view < 9 ? -1 : 1
      }
    } else {
      const view = ((side === 1 ? 0 : 6) + alternate + 12) % 12
      positions[id] = { ...point, staging: { view, extras: 0 } }
    }
    alternate = -alternate
  }
  return { ...value, positions }
}

export function cameraSheet(value: Previs, documentId: string, revision: number, digest: string) {
  return {
    documentId, revision, digest, purpose: "camera-sheet",
    shots: value.shots.map((item, i) => {
      const point = value.positions[item.shot.id]
      const previous = i > 0 ? value.positions[value.shots[i - 1].shot.id] : undefined
      const link = value.truman?.links?.find(row => row.shotId === item.shot.id)
      const scene = link && { sha256: value.truman!.scene.sha256, cameraIndex: link.camera, shotIndex: link.shot }
      return { ...item, point, crossesAxis: crossesAxis(previous, point), ...(scene && { scene }) }
    }),
  }
}

export function retime(value: Previs, index: number, length: number): Previs {
  const current = value.shots[index]
  const delta = length - (current.endMs - current.startMs)
  return {
    ...value,
    shots: value.shots.map((shot, i) => i < index ? shot : {
      ...shot, startMs: i === index ? shot.startMs : shot.startMs + delta, endMs: shot.endMs + delta,
    }),
  }
}

// 以相邻镜头已排动作的末态比较入场站位。机位按舞台横轴计算，朝向按整圈归一。
export function continuityNotes(exit: Position, entry: Position) {
  const notes: string[] = []
  if (!exit.staging || !entry.staging) {
    notes.push("机位未排齐")
  } else {
    if (crossesAxis(exit, entry)) {
      notes.push("机位越轴")
    }
    if (exit.staging.light !== entry.staging.light) {
      notes.push("灯光变化")
    }
    if (exit.staging.extras !== entry.staging.extras) {
      notes.push("群演人数变化")
    }
  }
  const distance = exit.staging?.motion === "WALK" ? 1.2 : 0
  const rad = exit.yaw * Math.PI / 180
  const x = exit.x + distance * Math.sin(rad)
  const z = exit.z + distance * Math.cos(rad)
  const delta = Math.round(Math.hypot(x - entry.x, z - entry.z) * 100)
  if (delta > 0) {
    notes.push(`站位相差 ${delta / 100} 米`)
  }
  const yaw = exit.yaw + (exit.staging?.motion === "TURN" ? 180 : 0)
  const turn = Math.abs((yaw - entry.yaw + 540) % 360 - 180)
  if (turn > 0) {
    notes.push(`朝向相差 ${turn}°`)
  }
  return notes
}
