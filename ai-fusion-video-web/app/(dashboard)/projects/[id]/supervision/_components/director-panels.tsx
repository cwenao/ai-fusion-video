"use client";

import { useEffect, useRef, useState } from "react";
import { toast } from "sonner";
import { Input } from "@/components/ui/input";
import { Button } from "@/components/ui/button";
import { directorApi, type Card, type Progress, type Snapshot, type Timing } from "@/lib/api/supervision-director";
import { matchLink, selectedItem, type Task } from "@/lib/supervision-director";
import { toastApiError } from "@/lib/api/toast-api-error";
import { approvalDifference } from "@/lib/approval-evidence";
import { FreezeDelivery, SnapshotSignoff } from "./snapshot-signoff";
import { DecisionEvidence } from "./decision-evidence";
import { RuleReplay } from "./rule-replay";

export interface PanelProps {
  projectId: number;
  data: Snapshot;
  query: URLSearchParams;
  navigate: (task: Task, fields?: Record<string, string>) => void;
  reload: () => Promise<void>;
}

export function Schedule({ timing }: { timing: Timing }) {
  return (
    <div className="flex flex-col gap-2 text-sm">
      <h3 className="font-medium">联合排期 · 预计交付 {timing.projectedCompletionAt?.replace("T", " ") ?? "—"}</h3>
      {timing.deadlineBreach === true && <p role="alert" className="text-destructive">预计逾期，请调整排期后再放量。</p>}
      <dl className="flex flex-wrap gap-4 text-muted-foreground">
        {Object.entries(timing.latestStartAt).map(([key, date]) =>
          <div key={key}><dt>{key} 最迟开工</dt><dd className="text-foreground">{date.replace("T", " ")}</dd></div>
        )}
      </dl>
    </div>
  );
}

export function ProgressPanel({ progress, stream }: {
  progress: Progress; stream: { state: string; cursor: string };
}) {
  const { budget } = progress;
  return (
    <section className="flex flex-col gap-6 rounded-xl border border-border/30 bg-card p-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-xl font-semibold">
          {progress.runId ? `运行 #${progress.runId} · 第 ${progress.runEpoch} 代 · ${progress.status}` : "暂无运行"}
        </h2>
        <span role="status" className="text-sm text-muted-foreground">
          事件流 {stream.state} · 游标 {stream.cursor} / {progress.latestEventCursor}
        </span>
      </div>
      <dl className="flex flex-wrap gap-6">
        {Object.entries({ 跨媒体实付: budget.spentActualUnits, 已预占: budget.reservedUnits, 未知扣费冻结单: budget.frozenCount })
          .map(([key, count]) => <div key={key}>
            <dt className="text-sm text-muted-foreground">{key}</dt>
            <dd className="text-2xl font-semibold tabular-nums">{count}</dd>
          </div>)}
      </dl>
      {budget.frozenCount > 0 && <p className="text-destructive">扣费待核实，请先核对原订单，暂停重复提交。</p>}
      <Schedule timing={progress} />
    </section>
  );
}

const bridge: Record<string, string> = {
  ESCALATED: "投递耗尽，请站内处理", UNCONFIGURED: "未配置", PENDING: "待投递", DISABLED: "已停用", DELIVERED: "已送达", FAILED: "投递失败", SENDING: "投递中",
};

function CauseCard({ card, projectId, navigate, query, data, reload }: PanelProps & { card: Card }) {
  const { causeGroupKey: group, items } = card;
  const category = group.split(":")[0];
  const focused = items.find(item => matchLink(query, item, group));
  const isFocused = !!focused;
  const node = useRef<HTMLElement>(null);
  const [busy, setBusy] = useState(false);
  const [replay, setReplay] = useState<number>();
  useEffect(() => {
    if (isFocused) {
      node.current?.focus();
    }
  }, [isFocused]);
  const api = directorApi(projectId);
  const [units, setUnits] = useState("");
  const budget = category === "BUDGET_EXCEEDED";
  const schedule = category === "SCHEDULE_DEADLINE_BREACH";
  const simple = items.every(row => row.decisionId != null) && !["LOCKED_OVERRIDE", "TOURNAMENT_SELECTION", "RULE", "TRIAL", "FREEZE_DELIVERY", "CSO_REVIEW", "COMPLIANCE_REVIEW", "DELIVERY_SNAPSHOT"].includes(category);
  const unpriced = items.some(row => !(Number(row.requestedBudgetUnits) > 0));
  const topUp = (amount: number | null) => amount && amount > 0 ? amount : Number(units);
  const total = items.reduce((sum, row) => sum + topUp(row.requestedBudgetUnits), 0);
  const priced = !unpriced || (/^[1-9]\d*$/.test(units) && total <= 2147483647);
  const season = category === "SEASON_REVIEW";
  const paused = items.find(item => item.evidence?.paused === true);
  async function seasonAction(action: string) {
    setBusy(true);
    try {
      const selected = action === "RESUME" && paused ? [paused] : action === "PAUSE" ? [items[0]] : items;
      const results = await api.decideSeason(action, selected);
      const failed = results.filter(row => !["APPROVED_LOCKED", "REJECTED", "PENDING"].includes(row.status));
      if (failed.length) {
        const names = selected.filter(item => failed.some(row => row.id === String(item.decisionId)));
        toast.error(`${names.map(row => row.title).join("、")}未处理，请核对最新审阅证据`);
      } else {
        toast.success(action === "PAUSE" ? "整季已暂停" : action === "RESUME" ? "整季已恢复" : "已提交审阅结果");
      }
      await reload();
    } catch (error) {
      toastApiError(error);
    } finally {
      setBusy(false);
    }
  }
  async function resolve(reject: boolean) {
    if (season) {
      return seasonAction(reject ? "REJECT_WITH_INSTRUCTIONS" : "APPROVE_AND_LOCK");
    }
    setBusy(true);
    try {
      const results = await Promise.allSettled(items.map(row => {
        const action = reject ? "REJECT_WITH_INSTRUCTIONS" : budget ? "APPROVE_BUDGET_TOPUP"
          : schedule ? "APPROVE_SCHEDULE" : "APPROVE_AND_LOCK";
        return api.decide(row.decisionId!, row.decisionVersion!, action, row,
          budget && !reject ? { approvedBudgetUnits: topUp(row.requestedBudgetUnits) } : { note: reject ? "请复核同因问题并整改" : "导演确认" });
      }));
      const failures = results.filter(row => row.status === "rejected");
      const stale = failures.map(result => approvalDifference(result.reason)).find(Boolean);
      if (stale) {
        toast.error(stale);
      } else if (failures.length) {
        toast.error(`${failures.length} 项未完成，请核对最新版本后重试`);
      } else {
        toast.success("已处理本组决策");
      }
      await reload();
    } catch (error) {
      toastApiError(error);
    } finally {
      setBusy(false);
    }
  }
  return (
    <article tabIndex={-1} ref={node} data-selected={!!focused}
      className="flex min-w-0 flex-col gap-3 rounded-xl border border-border/30 bg-card p-4 focus-visible:ring-2 focus-visible:ring-ring data-[selected=true]:border-primary">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="break-words font-semibold">{items.some(row => row.risk && row.risk.tier < 4) && "高危 · "}{items[0].title} · {items.length} 项</h2>
        {simple && data.overview.canManage && <div className="flex flex-wrap gap-2">
          {budget && unpriced && <label className="flex min-w-0 flex-col gap-2 text-sm">
            每项未报价待办追加单元
            <Input className="w-40" type="number" min={1} value={units} disabled={busy}
              aria-invalid={!!units && !priced} onChange={event => setUnits(event.target.value)} />
          </label>}
          {season && <Button variant="outline" disabled={busy} onClick={() => seasonAction(paused ? "RESUME" : "PAUSE")}>
            {paused ? "恢复整季" : "暂停整季"}
          </Button>}
          {!schedule && <Button variant="outline" disabled={busy || !!paused} onClick={() => resolve(true)}>整组打回</Button>}
          <Button disabled={busy || !!paused || (budget && !priced)} onClick={() => resolve(false)}>
            {budget ? priced ? `批准追加 ${total} 单元` : "待核定额度" : schedule ? "确认排期" : season ? "整组签收" : "整组批准并锁稿"}
          </Button>
        </div>}
      </div>
      <details open={!!focused || !simple || items.length === 1}>
        <summary className="cursor-pointer rounded-lg text-sm text-muted-foreground focus-visible:ring-2 focus-visible:ring-ring">
          同因明细 · {items[0].orcaStatus ? "Orca L3 " + bridge[items[0].orcaStatus] : "站内处理"}
        </summary>
        {items.map(row => {
          const fields: Record<string, string> = { group, targetKind: row.targetKind, targetId: String(row.targetId) };
          if (row.targetVersion != null) {
            fields.targetVersion = String(row.targetVersion);
          }
          if (row.decisionId) {
            fields.decisionId = String(row.decisionId);
          }
          if (row.sessionId) {
            fields.sessionId = String(row.sessionId);
          }
          return <div key={row.decisionId ?? row.targetId} aria-current={row === focused}
            className="flex flex-wrap items-center gap-2 rounded-lg p-2 text-sm aria-current:bg-muted">
            <a className="break-all rounded-lg underline underline-offset-4 focus-visible:ring-2 focus-visible:ring-ring"
              href={`?task=decide&${new URLSearchParams(fields)}`}>
              {row.title} · {row.targetKind} #{row.targetId} · v{row.targetVersion ?? "—"}
            </a>
            <span title={row.dependencyDigest ?? undefined}>{row.dependencyDigest?.slice(0, 12) ?? "—"}</span>
            <DecisionEvidence row={row} project={projectId} />
            {row.targetKind === "deliverySnapshot" && <SnapshotSignoff project={projectId} row={row}
              reload={reload} manage={data.overview.canManage} compliance={category === "COMPLIANCE_REVIEW"} />}
            {row.orcaStatus && <span>Orca L3 · {bridge[row.orcaStatus]}</span>}
            {row.sessionId && <Button variant="outline" onClick={() => navigate("review", fields)}>对比代表镜</Button>}
            {category === "LOCKED_OVERRIDE" && <Button variant="outline" onClick={() => navigate("review", fields)}>查看锁稿目标</Button>}
            {row.targetKind === "rule" && <Button variant="outline" onClick={() => setReplay(row.targetId)}>查看回放</Button>}
          </div>;
        })}
      </details>
      {category === "RULE" && (replay || focused) && <RuleReplay projectId={projectId} id={replay ?? focused!.targetId}
        canManage={data.overview.canManage} reload={reload} />}
    </article>
  );
}

export function Decisions(props: PanelProps) {
  const { data, query } = props;
  return (
    <div className="flex min-w-0 flex-col gap-4">
      {data.overview.canManage && data.episode != null && <FreezeDelivery key={data.episode} project={props.projectId}
        episode={data.episode} reload={props.reload} pending={data.cards
          .filter(card => card.causeGroupKey.startsWith("FREEZE_DELIVERY:"))
          .flatMap(card => card.items).find(row => row.targetId === data.episode)} />}
      {!data.cards.length && <p className="text-sm text-muted-foreground">暂无待决定事项</p>}
      {(query.has("decisionId") || query.has("targetId") || query.has("group")) && !selectedItem(data.cards, query) &&
        <p role="status">目标已处理或版本已变化，请核对当前待办。</p>}
      {data.cards.map(card => <CauseCard key={card.causeGroupKey} {...props} card={card} />)}
    </div>
  );
}
