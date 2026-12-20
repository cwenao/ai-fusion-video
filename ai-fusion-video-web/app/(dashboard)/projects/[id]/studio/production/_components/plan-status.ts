import { useEffect, useState } from "react"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { EditorApi } from "@/lib/api/production/editor"

type Check = { id: string; state?: string; error?: string }

// 独立读取当前授权，不能从历史列表的当前页推断是否已提交。
export function usePlanStatus(api: EditorApi, id?: string) {
  const [check, update] = useState<Check>()
  useEffect(() => {
    if (!id) {
      return
    }
    let live = true
    let timer: ReturnType<typeof setTimeout>
    const inspect = async () => {
      try {
        const { state } = await api.get<{ state: string }>(`/h3/plans/${id}/status`)
        if (live) {
          update({ id, state })
          if (state === "AUTHORIZED") {
            timer = setTimeout(inspect, 3000)
          }
        }
      } catch (cause) {
        if (live) {
          update({ id, error: getApiErrorMessage(cause) })
          timer = setTimeout(inspect, 10000)
        }
      }
    }
    void inspect()
    return () => {
      live = false
      clearTimeout(timer)
    }
  }, [api, id])
  return id && check?.id === id ? check : undefined
}
