import { useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { useOfflineTools } from "@/lib/editor/offline-tools"
import type { Props, Replacement } from "./types"

export function Deflicker({ api, disabled, length, append }: {
  api: Props["api"]; disabled: boolean; length: number; append: (frames: number) => void
}) {
  const { data, error, retry } = useOfflineTools(api)
  const [frames, set] = useState("5")
  if (error) {
    return (
      <div className="flex flex-wrap items-center gap-2">
        <p role="alert">{error}</p>
        <Button variant="outline" onClick={retry}>重试</Button>
      </div>
    )
  }
  if (!data) {
    return <p role="status">正在检查去闪烁工具…</p>
  }
  if (!data.deflicker) {
    return <p>去闪烁暂不可用，请联系管理员检查视频工具</p>
  }
  const max = Math.min(31, length)
  const valid = /^\d{1,2}$/.test(frames) && Number(frames) >= 2 && Number(frames) <= max
  return (
    <div className="flex min-w-0 flex-col gap-2">
      <label className="flex min-w-0 flex-col gap-2">去闪烁窗口（帧）
        <Input type="number" min={2} max={max} value={frames} disabled={disabled || length < 2}
          aria-invalid={!disabled && length >= 2 && !valid} onChange={event => set(event.target.value)} />
      </label>
      {!disabled && !valid && <p role="alert" className="text-destructive">
        {length < 2 ? "去闪烁至少需要 2 帧" : `请输入 2 到 ${max} 之间的整数`}
      </p>}
      <div>
        <Button variant="outline" disabled={disabled || !valid} onClick={() => append(Number(frames))}>加入去闪烁</Button>
      </div>
    </div>
  )
}

export function editName(item: Replacement) {
  if (item.pixel) {
    const name = item.pixel.mode === "PATCH" ? "修补 · 参考帧 " + item.pixel.reference : "局部打码"
    return name + " · " + item.pixel.keys.length + " 个关键帧"
  }
  if (item.deflickerFrames) {
    return `去闪烁 · ${item.deflickerFrames} 帧窗口`
  }
  return item.candidate ? "补拍" : "替换"
}
