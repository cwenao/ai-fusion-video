"use client"

import { useState } from "react"
import { Button } from "@/components/ui/button"
import { Textarea } from "@/components/ui/textarea"
import { hasLink } from "@/lib/editor/draft-memory"
import type { EditorApi } from "@/lib/api/production/editor"
import { SceneMaterials } from "./scene-materials"
import { WindowPicker, windowTitle } from "./window-picker"
import type { DialogueWindow, WritingDraft, WritingNote, Session } from "@/lib/editor/types"

type Props = { api: EditorApi; session: Session; draft: WritingDraft; editable: boolean; change: (value: WritingDraft) => void }

export default function WritingEditor({ draft, editable, change, api, session }: Props) {
  const [changedOnly, filter] = useState(false)
  const { original, lines, description, reason } = draft
  const rows = [
    { label: "场景描述", before: original.description, value: description },
    ...original.lines.map((item, i) => ({
      label: `${i + 1} · ${item.label}`, before: item.text, value: lines[i],
    })),
  ]
  function update(i: number, text: string) {
    change(i ? { ...draft, lines: lines.map((line, j) => j === i - 1 ? text : line) } :
      { ...draft, description: text })
  }
  function link(i: number, value?: DialogueWindow) {
    const windows = { ...draft.windows }
    if (value) {
      windows[i] = value
    } else {
      delete windows[i]
    }
    const next = { ...draft }
    if (Object.keys(windows).length) {
      next.windows = windows
    } else {
      delete next.windows
    }
    change(next)
  }
  function annotate(i: number, field: keyof WritingNote, text: string) {
    const notes = { ...draft.notes }
    const note = { ...notes[i] }
    if (text) {
      note[field] = text
    } else {
      delete note[field]
    }
    if (Object.keys(note).length) {
      notes[i] = note
    } else {
      delete notes[i]
    }
    const next = { ...draft }
    if (Object.keys(notes).length) {
      next.notes = notes
    } else {
      delete next.notes
    }
    change(next)
  }
  const count = rows.filter(item => item.before !== item.value).length
  return (
    <section className="flex min-w-0 flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="font-medium">修改 {count} 处</h3>
        <Button variant={changedOnly ? "secondary" : "outline"} aria-pressed={changedOnly}
          onClick={() => filter(!changedOnly)}>只看修改与标注</Button>
      </div>
      <SceneMaterials api={api} session={session} />
      {rows.map(({ value, before, label }, i) => {
        const note = draft.notes?.[i]
        const alternative = note?.alternative
        const window = draft.windows?.[i]
        if (changedOnly && value === before && !note && !window) {
          return null
        }
        const invalid = hasLink(value) || i > 0 && before !== value && !value.trim()
        return (
          <div key={i} className="grid min-w-0 gap-4 border-t border-border/20 pt-4 sm:grid-cols-2">
            <div className="flex min-w-0 flex-col gap-2 text-sm text-muted-foreground">
              <span>{label} · 原文</span>
              <p className="whitespace-pre-wrap wrap-anywhere">{before || "—"}</p>
            </div>
            <label className="flex min-w-0 flex-col gap-2 text-sm">
              {label} · 修订
              <Textarea value={value} aria-invalid={invalid} readOnly={!editable} maxLength={65535}
                onChange={event => update(i, event.target.value)} />
            </label>
            {window && <p className="text-sm text-muted-foreground sm:col-span-2">{windowTitle(window)}</p>}
            {editable && i > 0 && <WindowPicker api={api} session={session} current={window} update={value => link(i, value)} />}
            {(editable || note) && <details className="min-w-0 text-sm sm:col-span-2">
              <summary className="cursor-pointer">
                批注与备选{note?.comment && " · 有批注"}{alternative && (alternative === value ? " · 已采用" : " · 有备选")}
              </summary>
              <div className="grid min-w-0 gap-3 p-1 pt-3 sm:grid-cols-2">
                <label className="flex min-w-0 flex-col gap-2">
                  批注
                  <Textarea maxLength={2000} readOnly={!editable} value={note?.comment ?? ""}
                    aria-invalid={!!note?.comment && hasLink(note.comment)}
                    onChange={e => annotate(i, "comment", e.target.value)} />
                  <span className="text-xs text-muted-foreground">正文有改动时，批注随该行送审。</span>
                </label>
                <div className="flex min-w-0 flex-col gap-2">
                  <label className="flex min-w-0 flex-col gap-2">
                    AI 备选
                    <Textarea maxLength={65535} readOnly={!editable} value={alternative ?? ""}
                      placeholder={editable ? "粘贴备选文本" : undefined} aria-invalid={!!alternative && hasLink(alternative)}
                      onChange={e => annotate(i, "alternative", e.target.value)} />
                  </label>
                  {editable && <div className="flex flex-wrap gap-2">
                    <Button variant="outline" disabled={!alternative?.trim() || alternative === value || hasLink(alternative)}
                      onClick={() => update(i, alternative!)}>采用到修订</Button>
                    <Button variant="ghost" disabled={value === before} onClick={() => update(i, before)}>恢复原文</Button>
                  </div>}
                </div>
              </div>
            </details>}
          </div>
        )
      })}
      {changedOnly && !count && !draft.notes && !draft.windows && <p className="text-sm text-muted-foreground">暂无修改</p>}
      <label className="flex min-w-0 flex-col gap-2 text-sm">
        修订理由
        <Textarea value={reason} readOnly={!editable} aria-invalid={hasLink(reason)} maxLength={2000}
          placeholder="送审前填写修改原因" onChange={event => change({ ...draft, reason: event.target.value })} />
      </label>
    </section>
  )
}
