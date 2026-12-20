"use client"

import { useEffect, useState } from "react"
import { Button } from "@/components/ui/button"

export type Index = {
  source: { mediaId: string; version: number; sha256: string }
  timeBase: string
  averageFrameRate: string
  pts: string[]
  cutFrames: number[]
  audioSampleRates: number[]
  videoStartMs: number
  peaks20ms: number[]
}

export type Job = {
  id: string
  state: "QUEUED" | "RUNNING" | "FAILED" | "CANCELLED" | "SUCCEEDED"
  revision: number
  inputRevision: number
  resultObjectId?: string
}

export interface AnalysisPort {
  start: () => Promise<Job>
  lookup: () => Promise<Job | undefined>
  cancel: (job: Job) => Promise<Job>
  read: (job: Job) => Promise<Index>
}

interface Props {
  port: AnalysisPort
  editable: boolean
  select: (index: Index) => void
}

export function Analysis({ port, editable, select }: Props) {
  const [job, setJob] = useState<Job>()
  const [pending, setPending] = useState(false)
  const [error, setError] = useState("")
  const [attempt, refresh] = useState(0)
  useEffect(() => {
    let stopped = false
    let timer: ReturnType<typeof setTimeout>
    async function check() {
      try {
        const current = await port.lookup()
        if (stopped) {
          return
        }
        setJob(current)
        if (current?.state === "SUCCEEDED") {
          const result = await port.read(current)
          if (!stopped) {
            select(result)
          }
        } else if (current?.state === "QUEUED" || current?.state === "RUNNING") {
          timer = setTimeout(check, 1500)
        }
      } catch (cause) {
        if (!stopped) {
          setError((cause as Error).message)
        }
      }
    }
    void check()
    return () => {
      stopped = true
      clearTimeout(timer)
    }
  }, [port, attempt, select])

  const active = job?.state === "QUEUED" || job?.state === "RUNNING"
  async function dispatch() {
    setPending(true)
    setError("")
    try {
      setJob(active ? await port.cancel(job) : await port.start())
      refresh(n => n + 1)
    } catch (cause) {
      setError((cause as Error).message)
    } finally {
      setPending(false)
    }
  }

  return (
    <>
      {editable && job?.state !== "SUCCEEDED" &&
        <Button variant="secondary" disabled={pending} onClick={dispatch}>{active ? "取消检测" : "检测切点"}</Button>}
      {active && <span role="status">正在分析原片</span>}
      {job?.state === "FAILED" && <span role="alert">无法分析原片，请检查视频或重试。</span>}
      {error && <span role="alert">{error}</span>}
    </>
  )
}
