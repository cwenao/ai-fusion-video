"use client"

import { useEffect, useState } from "react"
import { toast } from "sonner"
import { Button } from "@/components/ui/button"
import { Dialog, DialogContent, DialogHeader, DialogTitle, DialogTrigger } from "@/components/ui/dialog"
import type { useEditorHost } from "@/components/editor-host/editor-host"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { editorNames } from "@/lib/editor/names"
import { verify } from "@/lib/editor/registry"
import type { Descriptor, Installation } from "@/lib/editor/types"

type Host = NonNullable<ReturnType<typeof useEditorHost>>
type Reader = { descriptor: Descriptor; status: "READY" | "INCOMPATIBLE" | "REVOKED" }
type Props = { host: Host; policy: Installation }
const labels = { READY: "可用", INCOMPATIBLE: "历史工程不兼容", REVOKED: "版本已撤销" }

function Releases({ host, policy, close }: Props & { close: () => void }) {
  const [items, show] = useState<Reader[]>()
  const [pending, setPending] = useState(false)
  const [selection, select] = useState<string[]>([])
  const [error, fail] = useState("")
  const [attempt, reload] = useState(0)
  const freeze = policy.mode === "STUDIO"
  const api = host.api
  useEffect(() => {
    let current = true
    void api.get<{ items: Reader[] }>("/editor-installation/compatibility").then(data => {
      if (current) {
        const rows = data.items.map(row => ({ status: row.status, descriptor: verify(row.descriptor) }))
        show(rows)
        select(rows.filter(({ descriptor, status }) => status === "READY" &&
          (policy.mode === "LEGACY" || descriptor.editorId in policy.releases)).map(row => row.descriptor.editorId))
      }
    }).catch(cause => {
      if (current) {
        fail(getApiErrorMessage(cause))
      }
    })
    return () => {
      current = false
    }
  }, [api, policy, attempt])

  const selected = items?.filter(row => selection.includes(row.descriptor.editorId)).map(row => row.descriptor)
  const frozen = policy.mode === "FROZEN"
  const unchanged = selected?.length === Object.keys(policy.releases).length &&
    selected.every(item => policy.releases[item.editorId] === item.bundleSha256)
  const removed = Object.keys(policy.releases).filter(id => !selection.includes(id))
  async function change(mode: Exclude<Installation["mode"], "LEGACY">) {
    setPending(true)
    try {
      await api.post("/editor-installation", {
        expectedEpoch: policy.epoch, mode,
        releases: mode === "FROZEN" && !frozen ? policy.releases : Object.fromEntries(selected!.map(d => [d.editorId, d.bundleSha256])),
      })
      close()
      host.refresh()
    } catch (cause) {
      toast.error(getApiErrorMessage(cause))
    } finally {
      setPending(false)
    }
  }
  return (
    <>
      <div className="flex min-h-0 flex-col gap-4 overflow-y-auto p-1">
        {error ? (
          <div className="flex flex-wrap items-center gap-2">
            <p role="alert">{error}</p>
            <Button variant="outline" onClick={() => {
              fail("")
              reload(n => n + 1)
            }}>重试</Button>
          </div>
        ) : !items && <p role="status">正在核对工程兼容性…</p>}
        {items?.map(({ descriptor: item, status }) => {
          const id = item.editorId
          const on = selection.includes(id)
          const active = policy.releases[id]
          return (
            <div key={id} className="flex min-w-0 flex-col gap-2">
              <div className="flex flex-wrap items-center gap-2">
                <strong className="mr-auto">{editorNames[id]} · {item.editorVersion}</strong>
                <span className="text-sm">{labels[status]}</span>
                <Button variant={on ? "secondary" : "outline"} aria-pressed={on}
                  aria-label={"启用" + editorNames[id]} disabled={pending || status !== "READY"}
                  onClick={() => select(on ? selection.filter(key => key !== id) : [...selection, id])}>
                  {on ? "已选" : "选择"}
                </Button>
              </div>
              <code className="break-all text-xs text-muted-foreground">{item.bundleSha256}</code>
              {active && <p className="break-all text-sm">
                {active === item.bundleSha256 ? "项目当前版本" : "当前摘要 " + active}
              </p>}
              {!!item.readOnlyVersions.length && <p className="text-sm">
                可只读打开 {item.readOnlyVersions.join("、")}，编辑需另存分支
              </p>}
            </div>
          )
        })}
        {items && removed.length > 0 && <p>应用后停用{removed.map(id => editorNames[id]).join("、")}，保留已有工程。</p>}
        {policy.mode === "LEGACY" && <p>只读比对期间，可在工作台查看分镜，原有编辑方式不变。</p>}
        {frozen && <p>切换只读版本后仍保持暂停。请核对历史工程和制作记录，再恢复写入。</p>}
        {freeze && <p>暂停写入将保留当前安装版本，不能发起新生成。已受理的任务仍可收片。</p>}
        <p>变更后，当前会话将失效。请先让成员保存修改。</p>
      </div>
      <div className="flex shrink-0 flex-wrap justify-end gap-2">
        <Button variant="outline" onClick={close}>取消</Button>
        {policy.mode === "LEGACY" && (
          <Button variant="outline" onClick={() => change("SHADOW_READ")} disabled={pending || !selected?.length}>只读比对</Button>
        )}
        {freeze && <Button variant="outline" onClick={() => change("FROZEN")} disabled={pending}>暂停写入</Button>}
        {frozen && !unchanged && <Button variant="outline" onClick={() => change("FROZEN")}
          disabled={pending || !selected?.length}>切换只读版本</Button>}
        <Button onClick={() => change("STUDIO")}
          disabled={pending || !selected?.length || freeze && unchanged || frozen && !unchanged}>
          {freeze ? "应用变更" : policy.mode === "FROZEN" ? "恢复写入" : "启用编辑器"}
        </Button>
      </div>
    </>
  )
}

export function ProjectSwitch(props: Props) {
  const [open, setOpen] = useState(false)
  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogTrigger render={<Button variant="outline" />}>管理编辑器</DialogTrigger>
      <DialogContent className="flex max-h-[calc(100vh-2rem)] flex-col overflow-hidden">
        <DialogHeader className="shrink-0"><DialogTitle>项目编辑器</DialogTitle></DialogHeader>
        {open && <Releases {...props} close={() => setOpen(false)} />}
      </DialogContent>
    </Dialog>
  )
}
