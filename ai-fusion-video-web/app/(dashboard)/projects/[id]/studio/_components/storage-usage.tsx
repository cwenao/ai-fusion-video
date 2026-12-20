import { useEffect, useState } from "react"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { EditorApi } from "@/lib/api/production/editor"

type Usage = { bytes: number; byteLimit: number; pending: number; uploadLimit: number }
const size = (bytes: number) => (bytes / (1024 * 1024)).toLocaleString("zh-CN", { maximumFractionDigits: 2 })

export function StorageUsage({ api, refresh }: { api: EditorApi; refresh: number }) {
  const [usage, show] = useState<Usage>()
  const [failure, fail] = useState("")
  useEffect(() => {
    let live = true
    void api.get<Usage>("/editor-storage").then(result => {
      if (live) {
        fail("")
        show(result)
      }
    }).catch(error => {
      if (live) {
        fail(getApiErrorMessage(error))
      }
    })
    return () => {
      live = false
    }
  }, [api, refresh])
  if (failure) {
    return <p className="text-sm text-destructive" role="alert">无法读取工程用量。{failure}</p>
  }
  return (
    <p className="text-sm text-muted-foreground">
      {usage ? `工程用量 ${size(usage.bytes)} / ${size(usage.byteLimit)} MiB · 暂存上传 ${usage.pending} / ${usage.uploadLimit}` :
        "正在读取工程用量"}
      {!!usage?.pending && " · 未完成的上传保留 24 小时"}
    </p>
  )
}
