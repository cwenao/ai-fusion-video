import type { Replacement } from "./types"

export type RepairList = { previous: Replacement[][]; edits: Replacement[]; next: Replacement[][] }
export type RepairAction =
  | { type: "append"; item: Replacement }
  | { type: "remove"; start: number }
  | { type: "undo" }
  | { type: "redo" }

export function unavailable(edits: Replacement[], start: number, end: number) {
  if (edits.length >= 8) {
    return "一次试剪最多使用 8 段"
  }
  if (edits.some(item => item.end > start && item.start < end)) {
    return "替换范围与已选片段重叠"
  }
}

export function changeRepairs(state: RepairList, action: RepairAction): RepairList {
  const { previous, edits, next } = state
  if (action.type === "undo") {
    return previous.length
      ? { previous: previous.slice(0, -1), edits: previous.at(-1)!, next: [edits, ...next] }
      : state
  }
  if (action.type === "redo") {
    return next.length ? { previous: [...previous, edits], edits: next[0], next: next.slice(1) } : state
  }
  if (action.type === "append" && unavailable(edits, action.item.start, action.item.end)) {
    return state
  }
  return {
    previous: [...previous.slice(-31), edits],
    edits: action.type === "append"
      ? [...edits, action.item].sort((a, b) => a.start - b.start)
      : edits.filter(item => item.start !== action.start),
    next: [],
  }
}
