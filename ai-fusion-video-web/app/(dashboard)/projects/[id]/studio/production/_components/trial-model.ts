export type RecordSet = {
  sha256: string
  report: {
    project: string
    episode: { id: string; version: number }
    shots: string[]
    firstReviews: { shot: string; submission: string; decision?: string }[]
    firstPassed: number
    pending: number
    delivered?: {
      exportId: string; outputDigest: string; manifestDigest: string; durationMs?: number; acceptedAt: string
    }
  }
}

export class TrialError extends Error {}
type Data = Record<string, unknown>
const phases = ["wait", "queue", "render", "transfer", "rework"] as const
const groups = ["operators", "devices", ...phases] as const
const impacts = ["changed", "recheck", "regenerated", "damaged"] as const
const counts = ["technicalFailures", "fileSearch", "reselect", "copyId", "relocate"] as const
const signers = ["director", "editor", "producer", "safety"] as const

function object(item: unknown): Data {
  if (!item || typeof item !== "object" || Array.isArray(item)) {
    throw new TrialError("记录结构不完整，请使用本集的对照模板")
  }
  return item as Data
}

function count(item: unknown) {
  if (typeof item !== "number" || !Number.isSafeInteger(item) || item < 0) {
    throw new TrialError("请填写非负整数，未发生的项目填 0")
  }
  return item
}

function required(value: unknown) {
  if (typeof value !== "string" || !value.trim() || value.length > 256) {
    throw new TrialError("请补齐样本、记录编号与核对人")
  }
  return value.trim()
}

function timestamp(value: unknown) {
  if (typeof value !== "string" || !/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,9})?Z$/.test(value) ||
      !Number.isFinite(Date.parse(value)) || new Date(value).toISOString().slice(0, 19) !== value.slice(0, 19)) {
    throw new TrialError("时间须为有效的 UTC 日期和时间，请核对时区")
  }
  return Date.parse(value)
}

function array(input: unknown) {
  if (!Array.isArray(input) || input.length > 20000) {
    throw new TrialError("每类记录须为列表，最多 20000 项")
  }
  return input
}

// 同一人或同一物理设备的交叠时间只算一次。各等待阶段统计墙钟时间，不能相加推算交付周期。
function seconds(input: unknown, start: number, end: number, group: boolean) {
  const rows = new Map<string, [number, number][]>()
  for (const raw of array(input)) {
    const row = object(raw)
    const key = group ? required(row.id) : "elapsed"
    const from = timestamp(row.start)
    const to = timestamp(row.end)
    if (from < start || to <= from || to > end) {
      throw new TrialError("投入区间应在开工至记录截止之间，结束须晚于开始")
    }
    const bucket = rows.get(key) ?? []
    bucket.push([from, to])
    rows.set(key, bucket)
  }
  let total = 0
  for (const bucket of rows.values()) {
    let cursor = start
    for (const [from, to] of bucket.sort((a, b) => a[0] - b[0])) {
      total += Math.max(0, to - Math.max(cursor, from))
      cursor = Math.max(cursor, to)
    }
  }
  return total / 1000
}

export function template(data: RecordSet) {
  const observations = {
    sampleHash: null, startedAt: null, recordedUntil: null, evidence: null, complete: false,
    ...Object.fromEntries([...groups, ...impacts].map(key => [key, []])),
    ...Object.fromEntries(counts.map(key => [key, null])),
    ...Object.fromEntries(signers.map(key => [key, { name: null, passed: null }])),
  }
  return {
    version: 1, sourceDigest: data.sha256, category: null,
    control: { ...observations, submitted: null, firstPassed: null, pending: null, delivered: null },
    studio: observations,
  }
}

function summarize(input: Data, report?: RecordSet["report"]) {
  if (input.complete !== true || !report && input.delivered === undefined) {
    throw new TrialError("请先核对全部投入与失败记录")
  }
  const start = timestamp(input.startedAt)
  const end = timestamp(input.recordedUntil)
  const evidence = required(input.evidence)
  const delivered = report ? report.delivered : input.delivered === null ? undefined : object(input.delivered)
  const accepted = delivered ? timestamp(delivered.acceptedAt) : null
  if (end <= start || accepted !== null && (accepted < start || accepted > end)) {
    throw new TrialError("请核对开工、签收与记录截止时间")
  }
  const minutes = delivered && delivered.durationMs != null ? count(delivered.durationMs) / 60000 : null
  if (delivered && !minutes) {
    throw new TrialError("已签收母版缺少实测时长，请先核对原件")
  }
  const submitted = report ? report.firstReviews.length : count(input.submitted)
  const passed = report ? report.firstPassed : count(input.firstPassed)
  const pending = report ? report.pending : count(input.pending)
  if (passed + pending > submitted) {
    throw new TrialError("首轮通过和待审核计超过首次送审数")
  }
  const workload = seconds(input.operators, start, end, true) / 60
  const gpu = seconds(input.devices, start, end, true)
  const durations = Object.fromEntries(phases.map(key => [key, seconds(input[key], start, end, false)]))
  const affected = Object.fromEntries(impacts.map(key => [key, new Set(array(input[key]).map(required)).size]))
  const events = Object.fromEntries(counts.map(key => [key, count(input[key])]))
  const decisions = signers.map(role => {
    const verdict = object(input[role])
    if (typeof verdict.passed !== "boolean" && !(verdict.passed === null && !delivered)) {
      throw new TrialError("请补齐人工核对结论")
    }
    return { role, name: verdict.passed === null ? null : required(verdict.name), passed: verdict.passed }
  })
  return {
    evidence, submitted, passed, pending, rate: submitted ? passed / submitted : null,
    minutes, workload, gpu, laborPerMinute: minutes ? workload / minutes : null,
    gpuPerMinute: minutes ? gpu / minutes : null, elapsedHours: accepted === null ? null : (accepted - start) / 3600000,
    durations, affected, events, decisions,
    qualified: decisions.every(row => row.passed !== false) && affected.damaged === 0,
  }
}

export function compareTrials(data: RecordSet, file: unknown) {
  const input = object(file)
  const control = object(input.control)
  const studio = object(input.studio)
  if (input.version !== 1 || input.sourceDigest !== data.sha256) {
    throw new TrialError("制作记录已变化，请下载最新模板并核对本次范围")
  }
  const category = required(input.category)
  if (!["对白", "跨场动作", "静帧", "整集", "跨集返修"].includes(category) ||
      typeof control.sampleHash !== "string" || !/^[a-f0-9]{64}$/.test(control.sampleHash) || control.sampleHash !== studio.sampleHash) {
    throw new TrialError("请核对试点类别和两组样本摘要")
  }
  const before = summarize(control)
  const after = summarize(studio, data.report)
  const ok = before.qualified && after.qualified
  const comparable = ok && !!before.minutes && !!after.minutes && !before.pending && !after.pending
  return {
    category, before, after, comparable,
    status: !ok ? "质量或安全核对未通过，暂停扩大试点" : !before.minutes || !after.minutes ?
      "尚未完成两组交付" : !comparable ? "首轮仍有待审镜头" : "已具备对照数据，待业务复核",
  }
}
