import { useEffect, useState } from "react"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { EditorApi } from "@/lib/api/production/editor"

export type Audit = {
  weight: {
    id: string; tool: string; name: string; version: string; file: string; size: number; sha256: string
    repo: string; revision: string; inputs: string; outputs: string
  }
  fileStatus: "UNCONFIGURED" | "MISSING" | "UNREADABLE" | "MISMATCH" | "VERIFIED"
  licenseStatus: "UNCONFIGURED" | "MISSING" | "UNREADABLE" | "PENDING" | "APPROVED"
  licenseSha256?: string
}

export const toolNames = { LINE: "线稿", MASK: "动漫人物选区", HAND: "手部骨架", STEM: "人声分离", INPAINT: "原生蒙版修补", CAPTION: "字幕识别" }
export type Tool = keyof typeof toolNames
export const toolStatus = { DISABLED: "未启用", UNAPPROVED: "待核对权重与许可", UNAVAILABLE: "运行环境不可用", READY: "可用" }

export const modes = {
  LINE: { BLACK: "白底黑线", WHITE: "黑底白线" },
  MASK: {
    "0": "背景选区", CUTOUT0: "背景图层",
    "1": "头发选区", CUTOUT1: "头发图层",
    "2": "眼睛选区", CUTOUT2: "眼睛图层",
    "3": "嘴部选区", CUTOUT3: "嘴部图层",
    "4": "面部选区", CUTOUT4: "面部图层",
    "5": "身体皮肤选区", CUTOUT5: "身体皮肤图层",
    "6": "服装选区", CUTOUT6: "服装图层",
  },
  INPAINT: { REMOVE: "移除并填补选区" },
  CAPTION: { SINGLE: "简体中文单行字幕" },
  HAND: { SKELETON: "透明底骨架图" },
  STEM: { VOICE: "人声", MUSIC: "伴奏" },
} satisfies Record<Tool, Record<string, string>>

type Capability = { tool: Tool; assets: Audit[]; runtime?: string } & (
  { status: "READY"; digest: string } | { status: Exclude<keyof typeof toolStatus, "READY"> }
)
type Inventory = { deflicker: boolean; models: Audit[]; tools: Capability[] }

export function useOfflineTools(api: EditorApi) {
  const [request, refresh] = useState(0)
  const [result, show] = useState<{ data?: Inventory; error?: string }>({})
  useEffect(() => {
    let live = true
    void api.get<Inventory>("/offline-tools").then(data => {
      if (live) {
        show({ data })
      }
    }).catch(cause => {
      if (live) {
        show({ error: getApiErrorMessage(cause) })
      }
    })
    return () => {
      live = false
    }
  }, [api, request])
  return {
    ...result, retry() {
      show({})
      refresh(value => value + 1)
    },
  }
}
