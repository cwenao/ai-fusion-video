"use client"

import { useEffect, useState } from "react"
import { AgentPicker } from "@/components/editor-host/agent-picker"
import { SafeImage } from "@/components/media/managed-image"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Textarea } from "@/components/ui/textarea"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { ReferenceClips, type Appearance, type ReferencePort, referenceRange } from "./reference-clips"
import { usePlanStatus } from "./plan-status"
import { Picker } from "./picker"
import { PrevisPicker, PrevisReference } from "./previs-reference"
import { kindName, panel, sourceName, stateName, type Capability, type Media, type Props, type PrevisLink, type Ref, type Segment } from "./types"

type Reference = Pick<Media, "name" | "source" | "kind" | "durationMs"> & {
  usage: string
  assetItem?: Ref
  appearances?: Appearance[]
}

type Preview = {
  previs?: PrevisLink
  plan: Ref
  snapshotDigest: string
  previewReceipt: string
  compiledPrompt: string
  warnings: string[]
  expiresAt: string
  portMap: ReferencePort[]
}

export type FrozenPreview = Preview & {
  grantId?: string
  delegateCredentialId?: string
  request: {
    segment?: Segment
    seed: string
    resolution: string
    aspectRatio: string
    durationSeconds: number
    soundIntent: string
    reviewModelId?: string
    workflow: Capability["workflow"]
    inputs: { kind: string; media: Media["source"]; usage: string }[]
  }
}

export type SegmentPlan = {
  segment: Segment
  minSeconds: number
  prompt: string
  retry?: FrozenPreview
}

export function PlanEditor(props: Props & {
  submitted: () => void; target?: SegmentPlan; pager?: { page: number; focus: number; go: (page: number) => void }
}) {
  const [models, set] = useState<Capability[]>()
  const [error, fail] = useState("")
  const { api, edit, data } = props
  const { target, pager } = props
  const [saved, open] = useState<FrozenPreview | undefined>(target?.retry)
  const [reviews, options] = useState<{ value: string; label: string }[]>([])
  const [retry, refresh] = useState(0)
  useEffect(() => {
    let live = true
    if (edit) {
      void Promise.all([api.get<{ models: Capability[] }>("/h3/capabilities"),
        api.get<{ items: { value: string; label: string }[] }>("/h3/review-models")]).then(([result, review]) => {
        if (live) {
          set(result.models)
          options(review.items)
          fail("")
        }
      }).catch(cause => {
        if (live) {
          fail(getApiErrorMessage(cause))
        }
      })
    }
    return () => {
      live = false
    }
  }, [api, edit, retry])

  async function resume(id: string) {
    try {
      open(await api.get<FrozenPreview>("/h3/plans/" + id))
      fail("")
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    }
  }
  return (
    <div className={target ? "min-w-0" : "grid min-w-0 gap-6 lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]"}>
      <section className={target ? "flex min-w-0 flex-col gap-3 p-1" : panel}>
        <h2 className="text-lg font-semibold">{target || saved?.request.segment ? "局部补拍" : "整场生成"}</h2>
        {target && <p>原片帧 {target.segment.start} – {target.segment.end} · 共 {target.segment.end - target.segment.start} 帧</p>}
        {edit && (error ? <div role="alert">{error} <Button variant="ghost" onClick={() => refresh(v => v + 1)}>重试</Button></div> : !models ? <p>正在读取工作流</p> : !models.length ? (
          <p className="text-sm text-muted-foreground">暂无可用的 H3 工作流，可在「原片与分段」登记项目视频。</p>
        ) : <Planner key={saved?.plan.id || "new"} {...props} models={models} reviews={reviews}
          saved={saved} close={() => {
            if (target?.retry) {
              props.submitted()
            }
            open(undefined)
          }} />)}
        {!target && <ol className="divide-y divide-border/20">
          {data.scene.shots.map((item, i) => (
            <li key={item.shot.id} className="flex gap-4 py-3 text-sm">
              <span className="shrink-0 tabular-nums text-muted-foreground">{item.startMs / 1000} – {item.endMs / 1000} 秒</span>
              <span className="break-words">{data.scene.actions[i] || "—"}</span>
            </li>
          ))}
        </ol>}
      </section>
      {!target && <section className="flex min-w-0 flex-col gap-3">
        <div className="flex flex-wrap items-center gap-2">
          <h2 className="mr-auto font-medium">历史计划</h2>
          {pager && (pager.page > 1 || data.planHasMore) && (
            <>
              <Button variant="outline" disabled={props.busy || pager.page === 1}
                onClick={() => pager.go(pager.page - 1)}>上一页</Button>
              <span className="text-sm">第 {pager.page} 页</span>
              <Button variant="outline" disabled={props.busy || !data.planHasMore}
                onClick={() => pager.go(pager.page + 1)}>下一页</Button>
            </>
          )}
        </div>
        {!data.plans.length && <p className="text-sm text-muted-foreground">尚无生成计划</p>}
        {data.plans.map(row => (
          <details key={row.id} open={pager?.focus === row.sequence} className="break-all text-sm">
            <summary className="cursor-pointer">
              第 {row.sequence} 版 · {row.body.request.segment
                ? `补拍帧 ${row.body.request.segment.start} – ${row.body.request.segment.end}`
                : "整场"} · {stateName(row.state)}
            </summary>
            <p className="whitespace-pre-wrap py-2">{row.body.request.prompt}</p>
            {row.body.previs && <PrevisReference link={row.body.previs} />}
            {row.body.ports.map(port => (
              <p key={port.order}>{kindName[port.kind]}{port.slot}{referenceRange(port)}</p>
            ))}
            <p className="text-xs text-muted-foreground">{row.digest}</p>
            {edit && ["PREVIEW", "AUTHORIZED"].includes(row.state) && (
              <Button variant="outline" disabled={props.busy} onClick={() => resume(row.id)}>继续核对</Button>
            )}
          </details>
        ))}
      </section>}
    </div>
  )
}

function Planner({ api, models, data, media, send, busy, submitted, saved, reviews, close, target }: Props & {
  target?: SegmentPlan
  models: Capability[]
  reviews: { value: string; label: string }[]
  saved?: FrozenPreview
  close: () => void
  submitted: () => void
}) {
  const { scene } = data
  const [modelId, select] = useState(models[0].workflow.modelId)
  const [format, setFormat] = useState("0")
  const [seed, setSeed] = useState("1")
  const [sound, setSound] = useState("NATIVE")
  const [prompt, write] = useState(target?.prompt ?? scene.actions.join("\n"))
  const [refs, update] = useState<Reference[]>([])
  const [plan, preview] = useState<FrozenPreview | undefined>(saved)
  const [review, setReview] = useState("none")
  const [previs, link] = useState<PrevisLink>()
  const [grant, authorize] = useState(saved?.grantId)
  const [delegate, selectDelegate] = useState(saved?.delegateCredentialId ?? "")
  const [delegated, confirmDelegate] = useState(!!saved?.delegateCredentialId)
  const check = usePlanStatus(api, delegated || grant ? plan?.plan.id : undefined)
  const ended = check?.state && check.state !== "AUTHORIZED"
  const [agentMode, toggleAgent] = useState(!!saved?.delegateCredentialId)
  const model = models.find(m => m.workflow.modelId === modelId)!
  const [seconds, setSeconds] = useState("")
  const minimum = Math.max(model.minSeconds, target?.minSeconds ?? 0)
  const duration = target ? Number(seconds || minimum) : scene.shots.at(-1)!.endMs / 1000
  const invalidTime = !Number.isInteger(duration) || duration < model.minSeconds || duration > model.maxSeconds
  const count = new Map<string, number>()
  const inputs = refs.map((ref, i) => {
    const slot = (count.get(ref.kind) ?? 0) + 1
    count.set(ref.kind, slot)
    return { kind: ref.kind, slot, order: i + 1, media: ref.source, usage: ref.usage, assetItem: ref.assetItem }
  })
  const limits: Record<string, number> = { IMAGE: model.imageMax, VIDEO: model.videoMax, AUDIO: model.audioMax }
  const excessive = Array.from(count).some(([kind, n]) => n > limits[kind])
  const request = {
    scene: scene.scene, scriptRevisionId: scene.scriptRevisionId, shots: scene.shots, workflow: model.workflow,
    durationSeconds: duration, ...model.renderOptions[Number(format)], prompt, seed, inputs, soundIntent: sound,
    previsRevisionId: previs?.revisionId, segment: target?.segment, reviewModelId: review === "none" ? undefined : review,
  }
  const actions = { plan: plan?.plan, snapshotDigest: plan?.snapshotDigest }
  return (
    <>
      <fieldset hidden={!!plan} disabled={busy || !!plan} className="flex min-w-0 flex-col gap-3">
        <Picker value={modelId} label="工作流" options={models.map(m => ({ value: m.workflow.modelId, label: m.label }))}
          disabled={busy || !!plan} change={value => {
            select(value)
            setFormat("0")
            setSeconds("")
          }} />
        {target && (
          <label className="flex min-w-0 flex-col gap-2 text-sm">生成时长
            <Picker value={String(duration)} label="补拍时长" disabled={busy || !!plan} change={setSeconds}
              options={Array.from({ length: Math.max(0, model.maxSeconds - minimum + 1) }, (_, i) =>
                ({ value: String(minimum + i), label: (minimum + i) + " 秒" }))} />
          </label>
        )}
        <div className="grid gap-3 sm:grid-cols-3">
          <label className="flex min-w-0 flex-col gap-2 text-sm">画幅
            <Picker value={format} label="选择画幅" options={model.renderOptions.map((item, i) =>
              ({ label: item.resolution + " · " + item.aspectRatio, value: String(i) }))}
              change={setFormat} disabled={busy || !!plan} />
          </label>
          <label className="flex min-w-0 flex-col gap-2 text-sm">种子
            <Input value={seed} inputMode="numeric" aria-invalid={!/^\d{1,19}$/.test(seed)}
              onChange={e => setSeed(e.target.value)} />
          </label>
          <label className="flex min-w-0 flex-col gap-2 text-sm">声音
            <Picker label="声音意图" value={sound} change={setSound} disabled={busy || !!plan}
              options={[{ label: "保留原声", value: "NATIVE" }, { label: "剪辑时静音", value: "MUTE_IN_EDIT" },
                { label: "独立音轨", value: "SEPARATE" }]} />
          </label>
        </div>
        <label className="flex min-w-0 flex-col gap-2 text-sm">内容审查
          <Picker value={review} change={setReview} label="内容审查" disabled={busy || !!plan}
            options={[{ value: "none", label: "不启用" }, ...reviews]} />
        </label>
        <PrevisPicker scene={scene.scene} api={api} busy={busy || !!plan} value={previs} change={link} />
        <label className="flex min-w-0 flex-col gap-2 text-sm">提示词
          <Textarea value={prompt} onChange={e => write(e.target.value)} placeholder="用图1、视频1、音频1引用素材" />
        </label>
        <p className="text-sm">参考素材 · 最多 {model.imageMax} 图、{model.videoMax} 视频、{model.audioMax} 音频，共 {model.totalMax} 项</p>
        {inputs.map((ref, i) => (
          <div key={i} className="flex flex-wrap items-center gap-2 text-sm">
            <span className="max-w-48 truncate">{kindName[ref.kind]}{ref.slot} · {refs[i].name}</span>
            <Input className="min-w-32 flex-1" placeholder="素材用途" maxLength={500} aria-label={`素材 ${i + 1} 用途`}
              value={ref.usage} onChange={e => update(refs.map((item, j) => j === i ? { ...item, usage: e.target.value } : item))} />
            <Button variant="outline" disabled={!i} onClick={() => {
              const copy = refs.slice()
              copy.splice(i - 1, 0, ...copy.splice(i, 1))
              update(copy)
            }}>上移</Button>
            <Button variant="ghost" onClick={() => update(refs.filter((_, j) => i !== j))}>移除</Button>
            {!!refs[i].appearances?.length && (
              <Picker label={"图" + ref.slot + " 对应造型"} disabled={busy || !!plan}
                value={ref.assetItem?.id ?? "none"}
                options={[{ value: "none", label: "仅引用图片" }, ...refs[i].appearances.map(item => ({
                  value: item.itemId, label: item.assetName + " / " + (item.itemName || "未命名造型") + " · 第 " + item.itemVersion + " 版",
                }))]}
                change={id => {
                  const chosen = refs[i].appearances!.find(item => item.itemId === id)
                  const assetItem = chosen && { id: chosen.itemId, version: chosen.itemVersion }
                  update(refs.map((item, j) => i === j ? { ...item, assetItem } : item))
                }} />
            )}
            {ref.kind === "VIDEO" && ref.slot <= model.videoMax && (
              <ReferenceClips key={[modelId, ref.slot, ref.media.mediaId].join("/")}
                source={ref.media} duration={refs[i].durationMs} api={api} send={send} model={model}
                slot={ref.slot} busy={busy || !!plan} revision={previs?.revisionId}
                accept={(source, durationMs) => update(refs.map((item, j) => i === j ?
                  { ...item, source, durationMs, name: "动作参考 · " + source.mediaId } : item))} />
            )}
          </div>
        ))}
        <Picker value="" label="添加参考素材" disabled={busy || !!plan || refs.length >= model.totalMax}
          options={media.filter(m => (count.get(m.kind) ?? 0) < limits[m.kind])
            .map(m => ({ label: kindName[m.kind] + " · " + m.name, value: m.source.mediaId }))}
          change={value => {
            const image = media.find(m => m.source.mediaId === value)!
            const choice = image.appearances.length === 1 ? image.appearances[0] : undefined
            const assetItem = choice && { id: choice.itemId, version: choice.itemVersion }
            update([...refs, { ...image, usage: "", assetItem }])
          }} />
      </fieldset>
      {!plan && excessive && <p role="alert">素材超过工作流上限，请移除多余素材。</p>}
      {!plan && invalidTime && <p role="alert">当前模型需要 {model.minSeconds} 至 {model.maxSeconds} 秒的整数时长，请调整{target ? "补拍范围" : "稿面"}。</p>}
      {!plan ? (
        <Button disabled={busy || excessive || invalidTime || !/^\d{1,19}$/.test(seed) || !prompt.trim() ||
          !count.has("IMAGE") || inputs.some(i => !i.usage.trim() || i.usage.length > 500)}
          onClick={() => send<Preview>("/h3/plans", request, result => preview({ ...result, request }))}>{target ? "预检补拍" : "预检整场"}</Button>
      ) : (
        <div className="flex min-w-0 flex-col gap-3 text-sm">
          <h3 className="font-medium">生成 1 条 · {new Date(plan.expiresAt).toLocaleTimeString()} 前有效</h3>
          {plan.request.segment && (
            <p className="break-all">
              补拍帧 {plan.request.segment.start} – {plan.request.segment.end} · 原片 {plan.request.segment.takeId}
              {plan.request.segment.retryOf && " · 重试失败段"}
            </p>
          )}
          <p>工作流 {plan.request.workflow.workflowVersionId} · {plan.request.durationSeconds} 秒 · {plan.request.resolution}
            {" · "}{plan.request.aspectRatio} · 种子 {plan.request.seed}</p>
          <p>{plan.request.soundIntent === "NATIVE" ? "保留原声" : plan.request.soundIntent === "SEPARATE" ? "独立音轨" : "剪辑时静音"}
            {" · "}{plan.request.reviewModelId ? "额外调用审查模型 " + plan.request.reviewModelId : "未启用内容审查"}</p>
          {plan.previs && <PrevisReference link={plan.previs} />}
          <p className="whitespace-pre-wrap break-words">{plan.compiledPrompt}</p>
          {plan.request.inputs.map((input, i) => (
            <div key={i} className="flex min-w-0 items-center gap-2">
              {input.kind === "IMAGE" && <SafeImage src={sourceName(input.media)} alt={input.usage}
                className="size-16 rounded-lg object-contain" width={64} height={64} />}
              <div className="min-w-0 break-all">
                <p>{i + 1} · {input.usage}</p>
                <p className="font-mono text-xs text-muted-foreground">{input.media.sha256}</p>
              </div>
            </div>
          ))}
          {plan.portMap.map(p => (
            <p key={p.order}>{kindName[p.kind]}{p.slot} → {p.nodeId} / {p.inputName}
              {referenceRange(p)}</p>
          ))}
          {plan.warnings.map(t => <p key={t}>{t}</p>)}
          {!grant && !delegated && (
            <div>
              <Button variant={agentMode ? "secondary" : "outline"} aria-pressed={agentMode} disabled={busy}
                onClick={() => toggleAgent(!agentMode)}>{agentMode ? "改为本人提交" : "委托 Agent 提交"}</Button>
            </div>
          )}
          {agentMode && !delegated && (
            <div className="flex min-w-0 flex-col gap-2 p-1">
              <AgentPicker api={api} value={delegate} change={selectDelegate} disabled={busy} />
              <p>确认后，所选凭证可在有效期内提交此计划 1 次，按当前模型计费。</p>
            </div>
          )}
          {check?.error && <p role="alert">暂时无法核对授权状态。{check.error}</p>}
          {ended && <p role="status">计划{stateName(check.state!)}</p>}
          {delegated && !ended && !check?.error && (
            <div className="flex flex-col gap-2 break-all">
              <p>已委托凭证 {delegate.slice(0, 8)} 提交 1 条。撤销仅对尚未提交的计划生效。</p>
              <p>计划 {plan.plan.id} · 第 {plan.plan.version} 版</p>
              <p>摘要 {plan.snapshotDigest}</p>
            </div>
          )}
          <div className="flex flex-wrap gap-2">
            <Button variant="outline" disabled={busy} onClick={() => {
              preview(undefined)
              authorize(undefined)
              confirmDelegate(false)
              toggleAgent(false)
              selectDelegate("")
              close()
            }}>{saved || delegated || grant ? "关闭预检" : "重新编辑"}</Button>
            {check?.state === "CONSUMED" && !target && (
              <Button variant="secondary" onClick={submitted}>查看原片与分段</Button>
            )}
            {(delegated || grant) && !ended && (
              <Button variant="destructive-ghost" disabled={busy} onClick={() => send("/h3/revoke", plan.plan, () => {
                preview(undefined)
                authorize(undefined)
                confirmDelegate(false)
                toggleAgent(false)
                selectDelegate("")
                close()
              })}>撤销授权</Button>
            )}
            {!ended && (grant ? (
              <Button disabled={busy || !!check?.error} onClick={() => send("/h3/takes", { ...actions, grantId: grant }, () => {
                preview(undefined)
                authorize(undefined)
                close()
                if (!target?.retry) {
                  submitted()
                }
              })}>提交生成 1 条</Button>
            ) : !delegated && (
              <Button disabled={busy || agentMode && !delegate}
                onClick={() => send<{ grantId?: string; delegateCredentialId?: string }>("/h3/confirmations", {
                  ...actions, previewReceipt: plan.previewReceipt, maxTakes: 1, acknowledgeWarnings: true,
                  delegateCredentialId: agentMode ? delegate : undefined,
                }, result => {
                  authorize(result.grantId)
                  confirmDelegate(!!result.delegateCredentialId)
                })}>{agentMode ? "确认委托 1 次" : "确认并授权 1 次"}</Button>
            ))}
          </div>
        </div>
      )}
    </>
  )
}
