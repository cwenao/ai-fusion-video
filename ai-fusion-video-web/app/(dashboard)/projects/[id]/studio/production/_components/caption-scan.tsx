"use client"

import { useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { toolStatus, useOfflineTools } from "@/lib/editor/offline-tools"
import type { Props } from "./types"
import { clock } from "./subtitle-track"

export type Scan = { step: number; capabilityDigest: string }
export type Caption = { start: number; end: number; text: string }

export function CaptionScan({ api, disabled, submit, width, height, length }: Pick<Props, "api"> & {
  disabled: boolean; submit: (params: Scan) => void; width: number; height: number; length: number
}) {
  const { data, error, retry } = useOfflineTools(api)
  const [every, update] = useState("6")
  const tool = data?.tools.find(item => item.tool === "CAPTION")
  if (error) {
    return <div className="flex flex-wrap items-center gap-2">
      <p role="alert">{error}</p>
      <Button variant="ghost" onClick={retry}>重试</Button>
    </div>
  }
  if (!tool) {
    return <p role="status">正在读取字幕工具…</p>
  }
  if (tool.status !== "READY") {
    return <p>字幕识别 · {toolStatus[tool.status]}</p>
  }
  const step = Number(every)
  const valid = /^\d{1,2}$/.test(every) && step > 0 && step <= 24 && length <= 48 * step
  const area = width >= 12 && height >= 12 && height <= 512 && width <= 4096
  return (
    <div className="flex min-w-0 flex-col gap-2">
      <p>框选一行简体中文字幕。按当前定点采样，识别草稿对项目成员可见。</p>
      <label className="flex min-w-0 flex-col gap-2">采样间隔（帧）
        <Input type="number" min={1} max={24} value={every} disabled={disabled} aria-invalid={!valid}
          onChange={event => update(event.target.value)} />
      </label>
      {!valid && <p role="alert">间隔为 1 至 24 帧，每次最多识别 48 帧。</p>}
      {!area && <p>字幕框宽度为 12 至 4096 像素，高度为 12 至 512 像素。</p>}
      <Button variant="outline" className="self-start" disabled={disabled || !valid || !area}
        onClick={() => submit({ step, capabilityDigest: tool.digest })}>识别字幕</Button>
    </div>
  )
}

export function CaptionReview({ cues, times, seek }: {
  cues: Caption[]; times: number[]; seek: (frame: number) => void
}) {
  const [rows, edit] = useState(() => cues.map(row => ({
    ...row, inMs: String(Math.round(times[row.start])),
    outMs: row.end < times.length ? String(Math.round(times[row.end])) : "",
  })))
  if (!rows.length) {
    return <p>未识别到字幕，请调整选区或采样间隔。</p>
  }
  const valid = rows.map(({ text, inMs, outMs }, i) => ({
    text: !!text.trim() && !/-->|<|\{\\|\\N/.test(text) && text.length <= 4000,
    start: /^\d{1,9}$/.test(inMs) && (i === 0 || Number(inMs) >= Number(rows[i - 1].outMs)),
    end: /^\d{1,9}$/.test(outMs) && Number(outMs) < 360000000 && Number(outMs) > Number(inMs),
  }))
  const ready = valid.every(row => row.text && row.start && row.end)
  function save() {
    const stamp = (value: string) => clock(Number(value)).replace(".", ",")
    const body = rows.map((row, i) =>
      [String(i + 1), stamp(row.inMs) + " --> " + stamp(row.outMs), row.text.trim(), ""].join("\r\n")).join("\r\n")
    const link = document.createElement("a")
    link.href = URL.createObjectURL(new Blob([body], { type: "text/plain;charset=utf-8" }))
    link.download = "原片字幕.srt"
    link.click()
    setTimeout(() => URL.revokeObjectURL(link.href), 1000)
  }
  return (
    <details className="w-full min-w-0">
      <summary className="cursor-pointer">校对 {rows.length} 句字幕</summary>
      <div className="flex min-w-0 flex-col gap-3 p-1">
        <p>时码取自原片，采样间隔内可能漏字。校对只保留在本页，请在切换区间或翻页前下载。</p>
        {rows.map((row, i) => (
          <div key={row.start} className="flex min-w-0 flex-col gap-2">
            <Button variant="ghost" className="self-start" onClick={() => seek(row.start)}>查看原片帧 {row.start}</Button>
            <label className="flex min-w-0 flex-col gap-2">第 {i + 1} 句
              <Input value={row.text} aria-invalid={!valid[i].text} onChange={event =>
                edit(rows.map(item => item === row ? { ...row, text: event.target.value } : item))} />
            </label>
            <div className="grid min-w-0 grid-cols-2 gap-2">
              {(["inMs", "outMs"] as const).map(field => (
                <label className="flex min-w-0 flex-col gap-2" key={field}>{field === "inMs" ? "开始" : "结束"}（毫秒）
                  <Input type="number" min={0} step={1} value={row[field]}
                    aria-invalid={field === "inMs" ? !valid[i].start : !valid[i].end}
                    onChange={event => edit(rows.map(item =>
                      item === row ? { ...row, [field]: event.target.value } : item))} />
                </label>
              ))}
            </div>
            {rows.length > 1 && <Button className="self-start" variant="destructive-ghost"
              onClick={() => edit(rows.filter(item => item !== row))}>移除此句</Button>}
          </div>
        ))}
        {!ready && <p role="alert">请补全纯文本和起止时码，字幕不能重叠。原片末帧的结束时间需手动确认。</p>}
        <div className="flex flex-wrap gap-2">
          <Button variant="outline" disabled={!ready} onClick={save}>下载 SRT</Button>
        </div>
      </div>
    </details>
  )
}
