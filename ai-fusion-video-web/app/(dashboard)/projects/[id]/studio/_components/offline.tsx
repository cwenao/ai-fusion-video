import { Button } from "@/components/ui/button"
import { useOfflineTools, toolNames, toolStatus } from "@/lib/editor/offline-tools"
import type { EditorApi } from "@/lib/api/production/editor"

const status = {
  UNCONFIGURED: "未配置", MISSING: "缺少文件", UNREADABLE: "无法读取", MISMATCH: "文件不匹配",
  VERIFIED: "已核验", PENDING: "待核准", APPROVED: "已核准",
}

export function Offline({ api }: { api: EditorApi }) {
  const { data, error, retry } = useOfflineTools(api)
  if (error) {
    return (
      <div className="flex flex-wrap items-center gap-2 text-sm">
        <p role="alert">{error}</p>
        <Button variant="outline" onClick={retry}>重试</Button>
      </div>
    )
  }
  if (!data) {
    return <p role="status" className="text-sm">正在读取离线工具…</p>
  }
  return (
    <section className="flex min-w-0 flex-col gap-3 rounded-xl border border-border/30 bg-card p-4 text-sm">
      <h2 className="font-medium">离线工具</h2>
      <p>局部打码与修补 · 在原片分段中设置关键帧或选择干净帧</p>
      <p>局部去闪烁 · {data.deflicker ? "可在原片分段后加入试剪" : "暂不可用，请联系管理员检查视频工具"}</p>
      <p>在整场制作的「离线处理」中选择项目图片或音频，结果保存到项目素材。</p>
      <ul className="flex flex-wrap gap-3">
        {data.tools.map(item => <li key={item.tool}>{toolNames[item.tool]} · {toolStatus[item.status]}</li>)}
      </ul>
      <details className="min-w-0">
        <summary className="cursor-pointer font-medium">模型与许可</summary>
        <ul className="divide-y divide-border/20">
          {data.models.map(({ weight, fileStatus, licenseStatus, licenseSha256 }) => (
            <li key={weight.id} className="flex min-w-0 flex-col gap-2 py-3">
              <div className="flex flex-wrap gap-x-4 gap-y-2">
                <span className="mr-auto">{weight.tool} · {weight.name} {weight.version}</span>
                <span>权重 · {status[fileStatus]}</span>
                <span>许可 · {status[licenseStatus]}</span>
              </div>
              <details className="text-xs text-muted-foreground">
                <summary className="cursor-pointer">查看版本信息</summary>
                <div className="flex flex-col gap-2 pt-2 wrap-anywhere">
                  <p>{weight.repo} · {weight.revision}</p>
                  <p>{weight.file} · {weight.size.toLocaleString()} 字节</p>
                  <p>输入 {weight.inputs}　输出 {weight.outputs}</p>
                  <p>预期 SHA-256 · {weight.sha256}</p>
                  {licenseSha256 && <p>许可 SHA-256 · {licenseSha256}</p>}
                </div>
              </details>
            </li>
          ))}
        </ul>
      </details>
    </section>
  )
}
