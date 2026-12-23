"use client";

import { useState, type FormEvent } from "react";
import { Button } from "@/components/ui/button";
import {
  supervisionPhase5aApi as api, type Gateway, type Health, type Review, type RunDeltaReviewPacket,
} from "@/lib/api/supervision-phase5a";
import { WORKBENCH_STAGE_LABELS } from "@/lib/supervision-phase4b-helpers";
import { outcomeLabels, percent, targetKeys, verdictLabels } from "@/lib/supervision-phase5a-helpers";
import { Choice, Field, formValues, type usePhase5a } from "./Phase5aControls";

type State = ReturnType<typeof usePhase5a>;

function DeltaReviewForm({ projectId, state }: { projectId: number; state: State }) {
  const [packet, setPacket] = useState<RunDeltaReviewPacket>();
  const [round, setRound] = useState("0");

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const { number, value, optional } = formValues(event.currentTarget);
    void state.run(async () => {
      const result = await api.compileDeltaReview(projectId, {
        runId: number("run"), workbenchSessionId: optional("workbench"),
        pinnedReviewerSessionId: value("reviewer"), resetReviewer: value("reset") === "yes",
        stageCode: value("stage"), roundNo: number("round"),
        targetKeys: targetKeys(value("keys")), reviewVerdict: value("verdict") as Review["reviewVerdict"],
      });
      setPacket(result);
      if (result.reviewVerdict === "REJECTED" && result.roundNo < 5) {
        setRound(String(result.roundNo + 1));
      }
    });
  }

  return (
    <details className="border-t border-border/20 pt-4">
      <summary className="cursor-pointer text-sm font-medium">增量复审</summary>
      <form onSubmit={submit} className="py-3">
        <fieldset className="grid min-w-0 gap-3 p-1 sm:grid-cols-2 lg:grid-cols-3" disabled={state.busy}>
          <Field label="生产运行编号" type="number" min={1} name="run" />
          <Field label="工作台会话编号（可选）" type="number" min={1} name="workbench" required={false} />
          <Field label="评审会话" name="reviewer" maxLength={128} />
          <Choice name="stage" label="工序" options={WORKBENCH_STAGE_LABELS} initial="SCRIPT" />
          <Field label="轮次（0 为初稿）" type="number" min={0} max={5} name="round"
            value={round} onChange={(event) => setRound(event.target.value)} />
          <Choice name="verdict" label="评审结论" initial="PENDING" options={{
            PENDING: "待评审", PASSED: "通过", REJECTED: "退回",
          }} />
          <div className="sm:col-span-2">
            <Field label="本轮全部目标" name="keys" placeholder="SHOT:12, ASSET:8" />
          </div>
          <div className="flex items-end">
            <Button type="submit" className="w-full">生成复审包</Button>
          </div>
          <label className="flex items-center gap-2 text-sm text-muted-foreground sm:col-span-2">
            <input type="checkbox" name="reset" value="yes" />
            重置本次生产的评审会话（仅管理员）
          </label>
        </fieldset>
      </form>
      {packet && (
        <div className="flex flex-col gap-2 p-1 text-sm" role="status">
          <strong>{verdictLabels[packet.reviewVerdict]} · 第 {packet.roundNo} 轮</strong>
          <p>预计用量 {packet.fullPayloadTokenEstimate} → {packet.deltaPayloadTokenEstimate} 令牌
            {packet.roundNo === 0 ? " · 初稿基线" : " · 降噪 " + percent(packet.noiseReductionRatio)}</p>
          <p>变更 {Object.keys(JSON.parse(packet.changedTargetsDiffJson)).length} 项 ·
            沿用 {Object.keys(JSON.parse(packet.unchangedPassedDigestsJson)).length} 项 ·
            待处理 {JSON.parse(packet.unresolvedBlockersJson).length} 项</p>
          <Button type="button" variant="outline" onClick={() => {
            const file = new Blob([JSON.stringify(packet, null, 2)], { type: "application/json" });
            const url = URL.createObjectURL(file);
            const link = document.createElement("a");
            link.href = url;
            link.download = "review-" + packet.id + ".json";
            link.click();
            URL.revokeObjectURL(url);
          }}>下载证据包</Button>
        </div>
      )}
      <div className="flex flex-wrap gap-2 p-1">
        {state.data?.reviews.length === 0 && <p className="text-sm text-muted-foreground">尚无复审记录</p>}
        {state.data?.reviews.map((review) => (
          <Button key={review.id} variant="secondary" aria-pressed={packet?.id === review.id}
            onClick={() => setPacket(review)}>
            #{review.runId} · {review.stageCode} · 第 {review.roundNo} 轮
          </Button>
        ))}
      </div>
    </details>
  );
}

function GatewayForm({ projectId, state }: { projectId: number; state: State }) {
  const [result, setResult] = useState<Health>();
  const [execute, setExecute] = useState(false);

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const { value, number } = formValues(event.currentTarget);
    void state.run(async () => {
      setResult(await api.executeOrRecord(projectId, {
        modality: value("modality") as Gateway["modality"],
        primaryProviderCode: value("provider"), primaryModelCode: value("model"),
        targetKind: value("kind") as Gateway["targetKind"], targetId: number("target"),
        attemptNo: number("attempt"), latencyMs: number("latency"),
        outcomeType: value("outcome") as Gateway["outcomeType"],
        effectiveProviderCode: value("effectiveProvider"), effectiveModelCode: value("effectiveModel"),
        retryModelId: execute ? number("retryModel") : null,
      }));
      setExecute(false);
    });
  }

  return (
    <details className="border-t border-border/20 pt-4">
      <summary className="cursor-pointer text-sm font-medium">生成通道与重试</summary>
      <div className="flex flex-col gap-2 py-3 text-sm">
        {state.data?.channels.length === 0 && <p className="text-muted-foreground">尚无通道记录</p>}
        {state.data?.channels.map(({ audit, rateLimitedRatio, safetyFalsePositiveRatio }) => (
          <p key={audit.id} className="break-words">
            <strong>{audit.primaryProviderCode} · {audit.modality}</strong>　成功 {percent(audit.rollingSuccessRate)}
            {" · "}P95 {audit.rollingP95Ms} 毫秒 · 限流 {percent(rateLimitedRatio)}
            {" · "}误拒 {percent(safetyFalsePositiveRatio)}
          </p>
        ))}
      </div>
      <form onSubmit={submit}>
        <fieldset className="grid min-w-0 gap-3 p-1 sm:grid-cols-2 lg:grid-cols-3" disabled={state.busy}>
          <Choice label="生成类型" options={{ VIDEO: "视频", IMAGE: "图像", TTS: "语音" }} name="modality" initial="VIDEO" />
          <Choice label="目标" name="kind" initial="SHOT" options={{ SHOT: "镜头", ASSET: "资产" }} />
          <Field label="目标编号" name="target" type="number" min={1} />
          <Field label="首选供应商" name="provider" maxLength={96} />
          <Field label="首选模型" name="model" maxLength={128} />
          <Field label="尝试次数" type="number" min={1} name="attempt" defaultValue={1} />
          <Field label="实际供应商" name="effectiveProvider" placeholder="如 api:12" maxLength={96} />
          <Field label="实际模型" name="effectiveModel" maxLength={128} />
          <Field label="耗时（毫秒）" name="latency" type="number" min={0} />
          <Choice label="本次结果" options={outcomeLabels} name="outcome" initial="SUCCESS" />
          {execute && <Field label="重试模型编号" name="retryModel" type="number" min={1} />}
          <label className="flex items-center gap-2 text-sm">
            <input type="checkbox" checked={execute} onChange={(event) => setExecute(event.target.checked)} />
            失败后提交重试，将消耗生成额度
          </label>
          <div className="flex items-end">
            <Button type="submit" className="w-full">{execute ? "记录并重试" : "记录结果"}</Button>
          </div>
        </fieldset>
      </form>
      {result && (
        <div className="flex flex-col gap-2 p-1 text-sm" role="status">
          <strong>{outcomeLabels[result.audit.outcomeType]} · {result.audit.effectiveModelCode}</strong>
          {result.audit.sanitizedPromptCopy && <p className="break-words">转写副本 · {result.audit.sanitizedPromptCopy}</p>}
          {result.retryTaskId && <p>重试任务 · {result.retryTaskId}</p>}
        </div>
      )}
    </details>
  );
}

export function ReviewAndGatewayForms(props: { projectId: number; state: State }) {
  return (
    <>
      <DeltaReviewForm {...props} />
      <GatewayForm {...props} />
    </>
  );
}
