"use client"

import { useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Textarea } from "@/components/ui/textarea"
import { dialogueSheet, invalidName, parseWindows, planDialogue, speakerNames, type Coverage } from "@/lib/editor/dialogue"
import type { Previs, Session, Timing } from "@/lib/editor/types"
import { DialoguePlayer } from "./dialogue-player"

interface Props {
  draft: Previs
  session: Session
  saved: boolean
  initialMs: number
  editable: boolean
  change: (value: Previs) => void
  back: (id: string) => void
}

export function DialogueEditor({ draft, session, saved, editable, change, back, initialMs }: Props) {
  const { snapshot, timing } = session
  const plan = draft.coverage
  const original = draft.sourceWindows!
  const [windows, setWindows] = useState(() => plan?.windows ?? original.map(row => row.dialogue))
  const [names, setNames] = useState<Coverage["names"]>(() => plan?.names ?? speakerNames(windows))
  const [error, fail] = useState("")
  const validation = parseWindows(names, windows)
  const sameTiming = draft.shots.every((shot, i) => shot.endMs === original[i].endMs)
  const changed = plan && (names.length !== plan.names.length || names.some((name, i) => name !== plan.names[i]) ||
    windows.some((text, i) => text !== plan.windows[i]))
  function updateCast(next: string[]) {
    setNames(next)
    fail("")
  }
  function update(coverage: Coverage) {
    change({ ...draft, coverage })
  }
  function generate(mode: Timing) {
    try {
      update(planDialogue(draft, mode, names, windows))
      fail("")
    } catch (cause) {
      fail((cause as Error).message)
    }
  }
  function remove() {
    const next = { ...draft }
    delete next.coverage
    change(next)
  }
  function download() {
    const sheet = dialogueSheet(draft, snapshot.documentId, snapshot.revision, snapshot.contentDigest)
    const link = document.createElement("a")
    link.download = "对白镜头表-" + snapshot.subject.id + "-v" + snapshot.revision + ".json"
    link.href = URL.createObjectURL(new Blob([JSON.stringify(sheet, null, 2)], { type: "application/json" }))
    link.click()
    setTimeout(() => URL.revokeObjectURL(link.href), 1000)
  }
  return (
    <div className="grid min-w-0 items-start gap-4 p-1 lg:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]">
      <div className="flex min-w-0 flex-col gap-4">
        <div className="flex flex-wrap items-center gap-2">
          <h3 className="mr-auto font-medium">对白角色 · {names.length} 人</h3>
          {editable && <Button variant="outline" disabled={names.length >= 6}
            onClick={() => updateCast([...names, ""])}>添加角色</Button>}
        </div>
        <div className="grid min-w-0 gap-3 p-1 sm:grid-cols-2">
          {names.map((name, i) => (
            <div key={i} className="flex min-w-0 flex-col gap-2 text-sm">
              <label htmlFor={"speaker-" + i}>从左至右 · 角色 {i + 1}</label>
              <div className="flex min-w-0 items-center gap-2">
                <Input id={"speaker-" + i} value={name} disabled={!editable}
                  aria-invalid={invalidName(name) || names.indexOf(name) !== names.lastIndexOf(name)}
                  onChange={event => updateCast(names.map((v, j) => j === i ? event.target.value : v))} />
                {editable && names.length > 2 && <Button variant="destructive-ghost"
                  aria-label={"移除角色 " + (i + 1)} onClick={() => updateCast(names.filter((_, j) => j !== i))}>移除</Button>}
              </div>
            </div>
          ))}
        </div>
        <p className="text-sm text-muted-foreground">
          每行写“角色：台词”，动作用括号标出。双人戏全部省略姓名时轮流发言，多人戏请逐行标注。全部留空可试排无对白镜头。
        </p>
        <div className="flex flex-wrap items-center gap-2">
          {editable && <>
            {timing === "free" && <Button disabled={!!validation.message} onClick={() => generate("free")}>
              自由排镜
            </Button>}
            <Button variant={timing === "locked" ? "default" : "outline"} disabled={!!validation.message || !sameTiming}
              onClick={() => generate("locked")}>按原镜锁时</Button>
            {plan && <Button variant="destructive-ghost" onClick={remove}>移除方案</Button>}
          </>}
          {plan && session.grants.includes("scene.source") && <Button variant="outline" onClick={download} disabled={!saved || !!changed}>导出对白镜头表</Button>}
        </div>
        {!sameTiming && <p className="text-sm text-muted-foreground">镜头时长已调整，锁时排演请从原工程打开。</p>}
        {editable && <p className="text-xs text-muted-foreground">
          {changed ? "对白有改动，重新排镜后保存。" : plan ? "重新排镜会替换当前方案和手动机位。" : "排镜后保存到本工程，原分镜对白不变。"}
        </p>}
        {(validation.message || error) && <p role="alert" className="text-sm text-destructive">{validation.message || error}</p>}
        {windows.map((text, i) => (
          <div className="flex min-w-0 flex-col gap-2" key={draft.shots[i].shot.id}>
            <label className="flex min-w-0 flex-col gap-2 text-sm">
              原镜 {i + 1} · {i ? original[i - 1].endMs / 1000 : 0} – {original[i].endMs / 1000} 秒
              <Textarea value={text} disabled={!editable} aria-invalid={validation.index === i}
                placeholder="对白或动作" onChange={event => {
                  setWindows(windows.map((line, n) => n === i ? event.target.value : line))
                  fail("")
                }} />
            </label>
            {text !== original[i].dialogue && <p className="whitespace-pre-wrap wrap-anywhere text-xs text-muted-foreground">
              原对白 · {original[i].dialogue || "—"}
            </p>}
          </div>
        ))}
      </div>
      {plan ? <DialoguePlayer key={plan.mode + "/" + plan.cuts[0].id} draft={draft} plan={plan}
        initialMs={initialMs} bundle={session.descriptor.bundleSha256} update={editable && !changed ? update : undefined} back={back} /> :
        <div className="flex aspect-video flex-col items-center justify-center gap-2 rounded-xl border border-dashed border-border/40 p-4">
          <p className="text-sm">尚未排镜</p>
          {editable && <p className="text-xs text-muted-foreground">核对角色和原镜时码后排镜</p>}
        </div>}
    </div>
  )
}
