"use client";

import { useEffect, useState } from "react";
import { SafeImage } from "@/components/media/managed-image";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { call, displaySpan, draftKey, errorText, type Draft, type Info, type Options, type Quote,
  type Scope, type Span, type Write } from "./api";
import { Choice } from "./controls";

type Props = {
  scope: Scope;
  draft: Draft;
  target: Span;
  write: Write;
  disabled: boolean;
  models: Info["models"];
};

export function GenerateTake(props: Props) {
  const { models, scope, draft } = props;
  const [modelId, setModel] = useState(models.find((item) => item.defaultModel)?.id ?? null);
  const [options, setOptions] = useState<Options>();
  const [error, setError] = useState("");
  const [prompt, setPrompt] = useState("");
  const { draftId, draftVersion } = draft;

  useEffect(() => {
    if (!modelId) {
      return;
    }
    const controller = new AbortController();
    void call<Options>(scope, "OPTIONS", { draftId, draftVersion, modelId }, controller.signal)
      .then((data) => {
        if (!controller.signal.aborted) {
          setOptions(data);
          setError("");
        }
      })
      .catch((e) => {
        if (!controller.signal.aborted) {
          setError(errorText(e));
        }
      });
    return () => controller.abort();
  }, [scope, draftId, draftVersion, modelId]);

  if (!models.length) {
    return <p className="text-muted-foreground">暂无视频模型，请先在 AI 配置中启用。</p>;
  }

  return (
    <div className="flex min-w-0 flex-col gap-3">
      <label className="flex min-w-0 flex-col gap-2">
        局部动作
        <Textarea value={prompt} maxLength={16000} placeholder="描述选区内需要修正的动作和运镜"
          onChange={(event) => setPrompt(event.target.value)} />
      </label>
      <Choice label="视频模型" items={models.map((item) => ({ value: item.id, label: item.name }))}
        value={modelId} onChange={(id) => {
          setError("");
          setOptions(undefined);
          setModel(id);
        }} />
      {error && <p role="alert" className="text-destructive">{error}</p>}
      {modelId && !options && !error && <span role="status">读取模型配置中…</span>}
      {modelId && options && (
        <TakePlan key={JSON.stringify([modelId, options])} {...props} modelId={modelId} options={options} prompt={prompt} />
      )}
    </div>
  );
}

function TakePlan({ modelId, options, scope, draft, target, write, disabled, prompt }: Props & {
  modelId: string;
  options: Options;
  prompt: string;
}) {
  const { capability, comfyuiWorkflowVersionId, references } = options;
  const limits = [capability.maxImageInputs, capability.maxReferenceImages].filter((n) => n != null);
  const [order, setOrder] = useState(references.map((_, index) => index));
  const [mode, setMode] = useState(capability.supportsReferenceImages ? "references" : "frames");
  const [guides, setGuides] = useState("both");
  const [resolution, setResolution] = useState(options.defaultResolution ?? null);
  const [ratio, setRatio] = useState(options.defaultAspectRatio ?? null);
  const [seed, setSeed] = useState("");
  const [pending, setPending] = useState(false);
  const [response, setResponse] = useState<{ key: string; quote?: Quote; error?: string }>();
  const params = {
    ...draftKey(draft), modelId, prompt, target, mode, guides, resolution, ratio,
    references: mode === "frames" ? [] : order, seed: seed === "" ? null : Number(seed),
    workflowVersionId: comfyuiWorkflowVersionId == null ? null : String(comfyuiWorkflowVersionId),
  };
  const key = JSON.stringify(params);
  const current = response?.key === key ? response : undefined;
  const quote = current?.quote;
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

  return (
    <div className="flex min-w-0 flex-col gap-3">
      <p className="text-xs text-muted-foreground">
        {options.model} · {options.supportedDurations?.join(" / ") ??
          `${options.minDuration ?? "—"} 至 ${options.maxDuration ?? "—"}`} 秒
        {comfyuiWorkflowVersionId != null && ` · 工作流 v${options.comfyuiWorkflowVersionNo ?? "—"}（#${comfyuiWorkflowVersionId}）`}
      </p>
      <div className="grid min-w-0 grid-cols-2 gap-3">
        <Choice label="输入方式" items={modes} value={mode} onChange={setMode} />
        <Choice label="同镜衔接画面" value={guides} onChange={setGuides}
          items={[
            { value: "both", label: "前后可用帧" }, { value: "before", label: "仅前一帧" },
            { value: "after", label: "仅后一帧" }, { value: "none", label: "不使用" },
          ]} />
        {!!options.supportedResolutions?.length && (
          <Choice label="分辨率" value={resolution} onChange={setResolution}
            items={options.supportedResolutions.map((value) => ({ value, label: value }))} />
        )}
        {!!options.supportedAspectRatios?.length && (
          <Choice label="画幅" value={ratio} onChange={setRatio}
            items={options.supportedAspectRatios.map((value) => ({ value, label: value }))} />
        )}
        {options.supportSeed && (
          <label className="flex min-w-0 flex-col gap-2 text-xs text-muted-foreground">
            随机种子
            <Input type="number" min={-1} max={2147483647} value={seed} placeholder="预检时确定"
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
                    aria-label={`参考图 ${i + 1}`} onClick={() => setOrder(position < 0 ? [...order, i] : order.filter((n) => n !== i))}>
                    {position < 0 ? "选入" : `图 ${position + 1}`}
                  </Button>
                </div>
              );
            })}
          </div>
        </div>
      )}
      {current?.error && <p role="alert" className="text-destructive">{current.error}</p>}
      {quote ? (
        <div className="flex min-w-0 flex-col gap-2 rounded-lg border border-border/20 bg-background/70 p-3">
          {quote.takes.map((take) => (
            <div key={take.target.start} className="text-xs leading-5">
              <p className="whitespace-pre-wrap break-words text-sm">{take.prompt}</p>
              <p>{displaySpan(take.target)} · {take.target.end - take.target.start} 帧 · 衔接帧 {take.guides.join("、") || "无"}</p>
              <p>{take.model} · {take.resolution ?? "—"} · {take.ratio ?? "—"} · 种子 {take.seed ?? "模型默认"} · {take.seconds} 秒</p>
            </div>
          ))}
          {quote.noSaving && <p role="alert">请求时长已达到整段时长，无法减少生成量。</p>}
          <Button variant="video" disabled={disabled} onClick={() => void write("GENERATE", {
            ...params, confirmation: quote.confirmation,
          })}>
            确认补拍 {quote.takes.length} 条 · 共 {quote.totalSeconds} 秒
          </Button>
        </div>
      ) : (
        <Button variant="outline" disabled={disabled || pending || !prompt.trim()} onClick={() => void plan()}>
          {pending ? "预检中…" : "查看补拍方案"}
        </Button>
      )}
    </div>
  );
}
