"use client";

import { useEffect, useRef, useState } from "react";
import { Plus, X } from "lucide-react";
import { SafeImage } from "@/components/media/managed-image";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { call, displaySpan, draftKey, errorText, type Draft, type Edit, type Info, type Options, type Quote,
  type Scope, type Span, type Take, type Write } from "./api";
import { Choice, validSpan } from "./controls";
import { overlaps, selectionConflict, type TakeInput } from "./take-list";

type Props = {
  scope: Scope;
  draft: Draft;
  target: Span;
  edits: Edit[];
  write: Write;
  disabled: boolean;
  visible: boolean;
  models: Info["models"];
  modelId: string | null;
  recipe?: { take: Take; revision: number };
  onModel: (id: string) => void;
  queue: TakeInput[];
  setQueue: (items: TakeInput[]) => void;
  prompt: string;
  setPrompt: (text: string) => void;
  select: (target: Span) => void;
  showPlayer: () => void;
  onSubmitted: (draft: Draft) => void;
};

export function GenerateTake(props: Props) {
  const { models, scope, draft, visible, queue, disabled, modelId, onModel, recipe } = props;
  const [loaded, setLoaded] = useState<{ id: string; options: Options }>();
  const options = loaded?.id === modelId ? loaded.options : undefined;
  const [error, setError] = useState("");
  const [retry, setRetry] = useState(0);
  const { draftId, draftVersion } = draft;

  useEffect(() => {
    if (!visible || !modelId || options) {
      return;
    }
    const controller = new AbortController();
    void call<Options>(scope, "OPTIONS", { draftId, draftVersion, modelId }, controller.signal)
      .then((data) => {
        if (!controller.signal.aborted) {
          setLoaded({ id: modelId, options: data });
          setError("");
        }
      })
      .catch((e) => {
        if (!controller.signal.aborted) {
          setError(errorText(e));
        }
      });
    return () => controller.abort();
  }, [scope, draftId, draftVersion, modelId, options, visible, retry]);

  if (!models.length) {
    return <p className="text-muted-foreground">暂无视频模型，请先在 AI 配置中启用。</p>;
  }

  const previous = recipe?.take;
  const outdated = previous && options && (previous.workflowVersionId !== (options.comfyuiWorkflowVersionId ?? null)
    || previous.referenceIndices.some((source, i) =>
      options.references[source] !== `media://${previous.references[i].mediaId}`));
  return (
    <div className="flex min-w-0 flex-col gap-3">
      <Choice label="视频模型" items={models.map((item) => ({ value: item.id, label: item.name }))}
        value={modelId} disabled={disabled || queue.length > 0} onChange={(id) => {
          if (id !== modelId) {
            setError("");
            onModel(id);
          }
        }} />
      {error && (
        <div className="flex flex-wrap items-center gap-2">
          <p role="alert" className="text-destructive">{error}</p>
          <Button variant="outline" onClick={() => {
            setError("");
            setRetry((n) => n + 1);
          }}>重试</Button>
        </div>
      )}
      {modelId && !options && !error && <span role="status">读取模型配置中…</span>}
      {modelId && options && (outdated ? (
        <>
          <p role="alert" className="text-destructive">工作流或参考图已变更，请重新设置这段的补拍参数。</p>
          <Button variant="outline" onClick={() => onModel(modelId)}>保留动作，重设参数</Button>
        </>
      ) : (
        <TakePlan key={`${modelId}-${recipe?.revision ?? 0}`} {...props} modelId={modelId} options={options} />
      ))}
    </div>
  );
}

function TakePlan({ modelId, options, scope, draft, target, write, disabled, prompt, setPrompt, queue,
  setQueue, select, onSubmitted, edits, recipe, showPlayer }: Props & { modelId: string; options: Options }) {
  const { capability, comfyuiWorkflowVersionId, references } = options;
  const limits = [capability.maxImageInputs, capability.maxReferenceImages].filter((n) => n != null);
  const previous = recipe?.take;
  const [order, setOrder] = useState(() => previous ? previous.referenceIndices : references.map((_, index) => index));
  const [mode, setMode] = useState(previous ? previous.mode : capability.supportsReferenceImages ? "references" : "frames");
  const [guides, setGuides] = useState(previous ? previous.guideChoice : "both");
  const [resolution, setResolution] = useState(previous ? previous.resolution : options.defaultResolution ?? null);
  const [ratio, setRatio] = useState(previous ? previous.ratio : options.defaultAspectRatio ?? null);
  const [seed, setSeed] = useState(previous?.requestedSeed == null ? "" : String(previous.requestedSeed));
  const [pending, setPending] = useState(false);
  const [response, setResponse] = useState<{ key: string; quote?: Quote; error?: string }>();
  const seedValid = seed === "" || (Number.isInteger(Number(seed)) && Number(seed) >= -1 && Number(seed) <= 2147483647);
  const current: TakeInput = {
    prompt: prompt.trim(), target, mode, guides, references: mode === "frames" ? [] : order,
    seed: seed === "" ? null : Number(seed),
  };
  const segments = (current.prompt ? [...queue, current] : [...queue]).sort((a, b) => a.target.start - b.target.start);
  const params = {
    ...draftKey(draft), modelId, resolution, ratio,
    workflowVersionId: comfyuiWorkflowVersionId == null ? null : String(comfyuiWorkflowVersionId),
    ...(segments.length === 1 ? segments[0] : { segments }),
  };
  const key = JSON.stringify(params);
  const conflict = segments.find((item) => selectionConflict(item.target, edits, draft.cuts));
  const duplicate = current.prompt && queue.some((item) => overlaps(item.target, target));
  const invalid = !!conflict || !!duplicate || !!current.prompt && (!validSpan(target, draft.work) || !seedValid);
  const result = response?.key === key && !invalid ? response : undefined;
  const quote = result?.quote;
  const frames = segments.reduce((total, segment) => total + segment.target.end - segment.target.start, 0);

  const modes = [];
  if (capability.supportsReferenceImages) {
    modes.push({ value: "references", label: "参考图" });
  }
  if (capability.supportsFirstFrame) {
    modes.push({ value: "frames", label: "首帧 / 首尾帧" });
  }
  if (!modes.length) {
    return <p role="alert">模型不支持画面引导，请更换视频模型。</p>;
  }

  async function plan() {
    setPending(true);
    try {
      setResponse({ key, quote: await call<Quote>(scope, "PLAN", params) });
    } catch (e) {
      setResponse({ key, error: errorText(e) });
    } finally {
      setPending(false);
    }
  }

  async function submit(confirmation: string) {
    const next = await write("GENERATE", { ...params, confirmation });
    setResponse(undefined);
    if (next) {
      setQueue([]);
      setPrompt("");
      setSeed("");
      onSubmitted(next);
    }
  }

  function edit(item: TakeInput) {
    select(item.target);
    setPrompt(item.prompt);
    setGuides(item.guides);
    setMode(item.mode);
    setOrder(item.references);
    setSeed(item.seed === null ? "" : String(item.seed));
    setQueue(queue.filter((entry) => entry !== item));
  }

  return (
    <div className="flex min-w-0 flex-col gap-3">
      <p className="text-xs text-muted-foreground">
        {options.model} · {options.supportedDurations?.join(" / ") ??
          `${options.minDuration ?? "—"} 至 ${options.maxDuration ?? "—"}`} 秒
        {comfyuiWorkflowVersionId != null && ` · 工作流 v${options.comfyuiWorkflowVersionNo ?? "—"}（#${comfyuiWorkflowVersionId}）`}
      </p>
      {queue.length > 0 && (
        <section className="flex min-w-0 flex-col gap-2 rounded-lg border border-border/20 bg-background/70 p-3">
          <h3 className="font-medium">补拍清单 · {queue.length} 段</h3>
          {queue.map((item) => (
            <div className="flex min-w-0 items-center gap-2" key={item.target.start}>
              <Button variant="ghost" className="min-w-0 flex-1 justify-start" disabled={disabled || !!current.prompt}
                title={current.prompt ? "请先加入当前选段或清空动作" : "编辑这段补拍"}
                aria-label={`编辑补拍 ${displaySpan(item.target)}`} onClick={() => edit(item)}>
                {displaySpan(item.target)} <span className="truncate">{item.prompt}</span>
              </Button>
              <Button size="icon" variant="destructive-ghost" disabled={disabled}
                aria-label={`移除补拍 ${displaySpan(item.target)}`} onClick={() => setQueue(queue.filter((entry) => entry !== item))}>
                <X />
              </Button>
            </div>
          ))}
          <p className="text-xs text-muted-foreground">可继续在底片选段，整批共用模型、分辨率和画幅。</p>
          <div className="lg:hidden">
            <Button variant="outline" onClick={showPlayer}>回到底片选段</Button>
          </div>
        </section>
      )}
      <label className="flex min-w-0 flex-col gap-2">
        局部动作{validSpan(target, draft.work) && ` · ${displaySpan(target)}`}
        <Textarea value={prompt} disabled={disabled} maxLength={16000} placeholder="描述选区内需要修正的动作和运镜"
          onChange={(event) => setPrompt(event.target.value)} />
      </label>
      <div className="grid min-w-0 grid-cols-2 gap-3">
        <Choice label="输入方式" items={modes} value={mode} disabled={disabled} onChange={setMode} />
        <Choice label="同镜衔接画面" value={guides} disabled={disabled} onChange={setGuides}
          items={[
            { value: "both", label: "前后可用帧" }, { value: "before", label: "仅前一帧" },
            { value: "after", label: "仅后一帧" }, { value: "none", label: "不使用" },
          ]} />
        {!!options.supportedResolutions?.length && (
          <Choice label="分辨率" value={resolution} disabled={disabled} onChange={setResolution}
            items={options.supportedResolutions.map((value) => ({ value, label: value }))} />
        )}
        {!!options.supportedAspectRatios?.length && (
          <Choice label="画幅" value={ratio} disabled={disabled} onChange={setRatio}
            items={options.supportedAspectRatios.map((value) => ({ value, label: value }))} />
        )}
        {options.supportSeed && (
          <label className="flex min-w-0 flex-col gap-2 text-xs text-muted-foreground">
            随机种子
            <Input type="number" min={-1} max={2147483647} value={seed} disabled={disabled} aria-invalid={!seedValid} placeholder="预检时确定"
              onChange={(event) => setSeed(event.target.value)} />
          </label>
        )}
      </div>
      {mode === "references" && references.length > 0 && (
        <div className="flex flex-col gap-2">
          <span className="text-xs text-muted-foreground">
            已选 {order.length} 张 · 按选择顺序传入，衔接帧排在最后
            {limits.length > 0 && ` · 合计上限 ${Math.min(...limits)} 张`}
          </span>
          <div className="flex flex-wrap gap-2">
            {references.map((url, i) => {
              const position = order.indexOf(i);
              return (
                <div className="flex w-16 flex-col gap-1" key={i}>
                  <SafeImage className="aspect-square w-full rounded-lg object-cover" src={url} alt={`参考图 ${i + 1}`} />
                  <Button variant={position < 0 ? "ghost" : "secondary"} size="xs" aria-pressed={position >= 0}
                    disabled={disabled} aria-label={`参考图 ${i + 1}`} onClick={() => setOrder(position < 0 ? [...order, i] : order.filter((n) => n !== i))}>
                    {position < 0 ? "选入" : `图 ${position + 1}`}
                  </Button>
                </div>
              );
            })}
          </div>
        </div>
      )}
      {!seedValid && <p role="alert" className="text-destructive">种子须为 −1 至 2147483647 的整数。</p>}
      {duplicate && <p role="alert" className="text-destructive">与清单里的区间重叠，请另选一段。</p>}
      {conflict && <p role="alert" className="text-destructive">{displaySpan(conflict.target)} 与试剪选段重叠，请调整范围。</p>}
      {result?.error && <p role="alert" className="text-destructive">{result.error}</p>}
      {segments.length > 0 && !invalid && (
        <p className="text-xs text-muted-foreground" role="status">
          本次补拍 {segments.length} 段 · 替换 {frames} 帧{queue.length > 0 && current.prompt && " · 含当前选段"}
        </p>
      )}
      <div className="flex flex-wrap items-center gap-2">
        <Button variant="outline" disabled={disabled || !current.prompt || invalid || pending}
          onClick={() => {
            setQueue(segments);
            setPrompt("");
            setSeed("");
            setResponse(undefined);
          }}>
          <Plus /> 加入清单
        </Button>
        {!quote && (
          <Button variant="secondary" className="flex-1" disabled={disabled || invalid || pending || !segments.length}
            onClick={() => void plan()}>
            {pending ? "预检中…" : "查看补拍方案"}
          </Button>
        )}
      </div>
      {quote && <ReviewPlan quote={quote} disabled={disabled} submit={submit} />}
    </div>
  );
}

function ReviewPlan({ quote, disabled, submit }: {
  quote: Quote;
  disabled: boolean;
  submit: (confirmation: string) => Promise<void>;
}) {
  const summary = useRef<HTMLElement>(null);
  useEffect(() => {
    summary.current?.scrollIntoView({ block: "nearest" });
  }, []);
  return (
    <section ref={summary} className="flex min-w-0 scroll-my-1 flex-col gap-3 rounded-lg border border-border/20 bg-background/70 p-3">
      <h3 className="font-medium">补拍方案 · {quote.takes.length} 条候选</h3>
      {quote.takes.map((take) => (
        <div key={take.target.start} className="text-xs leading-5">
          <p className="font-medium">{displaySpan(take.target)} · {take.target.end - take.target.start} 帧 · 请求 {take.seconds} 秒</p>
          <p className="whitespace-pre-wrap break-words text-sm">{take.prompt}</p>
          <p>图序 {take.referenceIndices?.map((i) => i + 1).join("、") || "无"} · 衔接帧 {take.guides.join("、") || "无"}</p>
          <p>{take.model} · {take.resolution ?? "—"} · {take.ratio ?? "—"} · 种子 {take.seed ?? "模型默认"}</p>
        </div>
      ))}
      {quote.noSaving && <p role="alert">请求时长已达到整段时长，无法减少生成量。</p>}
      <Button variant="video" disabled={disabled} onClick={() => void submit(quote.confirmation)}>
        确认补拍 {quote.takes.length} 条 · 共 {quote.totalSeconds} 秒
      </Button>
    </section>
  );
}
