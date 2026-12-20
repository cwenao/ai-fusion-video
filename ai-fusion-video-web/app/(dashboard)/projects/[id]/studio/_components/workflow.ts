import type { FrozenPreview } from "../production/_components/plan-editor"
import type { EditorApi } from "@/lib/api/production/editor"
import type { Desk, Ref } from "../production/_components/types"
import type { Installation } from "@/lib/editor/types"

export type Target = { upstream?: string; digest: string; refs: Record<string, Ref[]>; entryId?: string }
export type Step = {
  version: number
  state: "ASSIGNED" | "APPROVED" | "RETURNED" | "PENDING" | "PAUSED"
  cycle: number
  action: string
  returns: number
  actorId: string
  at: string
  assignment: { assigneeId: string; reviewerId: string }
  assignedToMe: boolean
  reviewByMe: boolean
  reason: string
  target?: Target
}
export type Stage = {
  subject: string
  step?: Step
  current?: Target
  blocked: boolean
  stale?: boolean
  ready?: boolean
  plan?: {
    request: FrozenPreview["request"] & { prompt: string }
    ports: FrozenPreview["portMap"]
    warnings: string[]
  }
}
export type Board = { enabled: boolean; items: Stage[] }
export type WorkProps = { api: EditorApi; policy: Installation; desk?: Desk; focus?: string | null }
export const labels: Record<string, string> = {
  SCRIPT: "全剧剧本", ART: "视觉资产与场景", BOARD: "全剧分镜",
  PLAN: "场计划", EDIT: "时间线", DELIVERY: "母版交付",
}
export const states = {
  ASSIGNED: "已分派", APPROVED: "已通过", RETURNED: "待返工", PENDING: "待复核", PAUSED: "已暂停",
}
export const actions: Record<string, string> = {
  ASSIGN: "分派", SUBMIT: "送审", WITHDRAW: "撤回", RETURN: "退回",
  APPROVE: "通过", RELEASE: "放行", ACCEPT: "签收",
}
export const kinds: Record<string, string> = {
  script: "剧本", scriptEpisode: "剧集", scriptScene: "剧本场景", asset: "资产", assetItem: "造型",
  storyboard: "分镜稿", storyboardEpisode: "分集", storyboardScene: "分镜场次", shot: "镜头",
}

export function changes(stage: Stage) {
  const original = stage.step?.target
  if (!original || !stage.current) {
    return []
  }
  const output: string[] = []
  if (original.upstream !== stage.current.upstream) {
    output.push("上游批准版本已变更")
  }
  for (const [type, rows] of Object.entries(stage.current.refs)) {
    const stored = new Map(original.refs[type].map(row => [row.id, row.version]))
    for (const row of rows) {
      const previous = stored.get(row.id)
      stored.delete(row.id)
      if (previous !== row.version) {
        output.push(kinds[type] + " " + row.id + (previous === undefined ? " 新增" : " v" + previous + " → v" + row.version))
      }
    }
    for (const key of stored.keys()) {
      output.push(kinds[type] + " " + key + " 已移除")
    }
  }
  return output
}
