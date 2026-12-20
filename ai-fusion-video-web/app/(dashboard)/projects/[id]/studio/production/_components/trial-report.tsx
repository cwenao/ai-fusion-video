"use client"

import { useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { compareTrials, template, TrialError, type RecordSet } from "./trial-model"
import type { Props, Ref } from "./types"

function download(value: unknown, name: string) {
  const url = URL.createObjectURL(new Blob([JSON.stringify(value, null, 2)], { type: "application/json" }))
  const link = document.createElement("a")
  link.href = url
  link.download = name + ".json"
  link.click()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}

type Result = ReturnType<typeof compareTrials>
function amount(value: number | null) {
  return value === null ? "—" : value.toFixed(2)
}

function Comparison({ result }: { result: Result }) {
  const { before, after, comparable } = result
  const metrics: [string, (item: Result["before"]) => string][] = [
    ["首轮通过 / 送审", row => row.passed + " / " + row.submitted],
    ["首轮通过率", row => row.rate === null ? "—" : amount(100 * row.rate) + "%"],
    ["技术失败次数", row => String(row.events.technicalFailures)],
    ["人工分钟", row => amount(row.workload)],
    ["占卡秒数", row => amount(row.gpu)],
    ["签收片长（分钟）", row => row.minutes ? amount(row.minutes) : "未交付"],
    ["无关受损镜头", row => String(row.affected.damaged)],
  ]
  if (comparable) {
    metrics.push(["每成片分钟人工（分钟）", row => amount(row.laborPerMinute)],
      ["每成片分钟占卡（秒）", row => amount(row.gpuPerMinute)],
      ["交付周期（小时）", row => amount(row.elapsedHours)])
  }
  return (
    <>
      <p role="status">{result.category} · {result.status}</p>
      <table className="w-full text-left">
        <thead><tr><th>指标</th><th>现用流程</th><th>工作台</th></tr></thead>
        <tbody>
          {metrics.map(([name, format]) => (
            <tr key={name} className="border-t border-border/20">
              <th className="py-2 font-normal">{name}</th><td>{format(before)}</td><td>{format(after)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  )
}

export function TrialReport({ api, episode }: { api: Props["api"]; episode: Ref }) {
  const [record, show] = useState<RecordSet>()
  const [output, save] = useState<{ result: Result; input: unknown }>()
  const [busy, wait] = useState(false)
  const [error, fail] = useState("")
  async function load(file?: File) {
    wait(true)
    fail("")
    show(undefined)
    save(undefined)
    try {
      const data = await api.get<RecordSet>("/production/episodes/" + episode.id + "/trial?version=" + episode.version)
      show(data)
      if (file) {
        if (file.size > 8 * 1024 * 1024) {
          throw new TrialError("请使用 8 MiB 以内的对照记录")
        }
        const input: unknown = JSON.parse(await file.text())
        save({ result: compareTrials(data, input), input })
      }
    } catch (cause) {
      fail(cause instanceof SyntaxError ? "对照文件格式有误，请核对 JSON" :
        cause instanceof TrialError ? cause.message : getApiErrorMessage(cause))
      show(undefined)
    } finally {
      wait(false)
    }
  }
  const report = record?.report
  return (
    <details className="min-w-0 text-sm">
      <summary className="cursor-pointer py-2 font-medium">本集试点对照</summary>
      <div className="flex min-w-0 flex-col gap-3 p-1">
        <p>有签收母版时按其清单统计镜头，否则按当前分镜统计。对照记录仅在本机读取。</p>
        <div className="flex flex-wrap gap-2">
          <Button variant="outline" disabled={busy} onClick={() => load()}>{busy ? "正在读取" : "读取本集记录"}</Button>
          {record && <Button variant="ghost" disabled={busy} onClick={() =>
            download(template(record), "试点对照模板-" + episode.id)}>下载模板</Button>}
        </div>
        {report && (
          <>
            <p>第 {report.episode.version} 版 · {report.shots.length} 镜 · 首轮通过 {report.firstPassed} /
              {" "}{report.firstReviews.length} · 待审 {report.pending} · {report.delivered ? "已签收" : "未交付"}</p>
            <p className="text-muted-foreground">填入两组样本摘要、工时、设备忙时、失败和返修记录，附导演、剪辑、制片和安全核对结论。</p>
          </>
        )}
        <label className="flex min-w-0 flex-col gap-2">载入已填写的对照记录
          <Input type="file" accept=".json" disabled={busy} onChange={event => {
            const file = event.target.files?.[0]
            event.target.value = ""
            if (file) {
              void load(file)
            }
          }} />
        </label>
        {error && <p role="alert" className="text-destructive">{error}</p>}
        {output && record && (
          <>
            <Comparison result={output.result} />
            <Button variant="outline" className="self-start" onClick={() =>
              download({ ...record, ...output }, "试点记录与对照-" + episode.id)}>下载对照与原始记录</Button>
          </>
        )}
      </div>
    </details>
  )
}
