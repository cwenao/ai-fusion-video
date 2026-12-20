import type { Draft, Snapshot } from "./types"

export type Unsent = {
  snapshot: Snapshot
  base: Draft
  value: Draft
  operation: string
  shotId: string
  timeMs: number
}

export class DraftMemory {
  private entries = new Map<string, Unsent>()

  constructor(readonly user: number | undefined, readonly scope: string | null) {
  }

  warn = (event: BeforeUnloadEvent) => {
    if (this.entries.size) {
      event.preventDefault()
      event.returnValue = true
    }
  }

  read(snapshot: Snapshot) {
    return this.entries.get(snapshot.projectId + "/" + snapshot.documentId)
  }

  keep(snapshot: Snapshot, unsent?: Unsent) {
    const key = snapshot.projectId + "/" + snapshot.documentId
    if (unsent) {
      this.entries.set(key, unsent)
    } else {
      this.entries.delete(key)
    }
  }
}

export function hasLink(text: string) {
  return /https?:\/\/|file:|data:|blob:|media:\/\//i.test(text)
}

export function validationMessage(draft: Draft) {
  if ("lines" in draft) {
    if (Object.values(draft.notes ?? {}).some(note => Object.values(note).some(hasLink))) {
      return "请移除批注和备选文本中的链接"
    }
    if (hasLink(draft.reason) || hasLink(draft.description) || draft.lines.some(hasLink)) {
      return "请移除修订中的链接"
    }
    return ""
  }
  if ("layers" in draft) {
    if (draft.retouch && hasLink(draft.retouch.prompt)) {
      return "请移除重绘要求中的链接"
    }
    return ""
  }
  const index = "shots" in draft ? draft.shots.findIndex(row => hasLink(row.action)) :
    draft.marks.findIndex(row => hasLink(row.note))
  if (index < 0) {
    return ""
  }
  return `请移除第 ${index + 1} ${"shots" in draft ? "镜动作" : "条标记"}中的链接`
}
