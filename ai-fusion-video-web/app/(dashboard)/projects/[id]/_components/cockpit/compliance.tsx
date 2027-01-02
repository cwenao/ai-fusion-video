import { useState } from "react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import type { CockpitApi, Compliance, BatchResult, Ruling } from "@/lib/api/season-cockpit";
import type { DecisionView } from "@/lib/api/supervision";
import { inboxProof } from "@/lib/approval-evidence";
import { actions, heading, hint, useTask } from "./shared";

export function downgradeLocked(c: Compliance) {
  return (
    c.complianceTrack === "ENTERPRISE_COMPLIANCE" &&
    (c.autoEscalated || c.csoVetoActive || c.csoStatus !== "NOT_REQUIRED" || !c.rulePackMissing)
  );
}
export function approvalBlock(c: Compliance) {
  if (c.csoVetoActive) {
    return "BioFood-CSO 已否决，普通签署无法覆盖。请修订内容并申请复核。";
  }
  if (c.rulePackMissing) {
    return "缺少企业合规规则包，请先配置后再签署。";
  }
  if (c.csoStatus === "PENDING" || c.csoStatus === "STALE") {
    return "请先完成当前版本的 BioFood-CSO 复核。";
  }
  return null;
}
interface Props {
  api: CockpitApi;
  data: Compliance;
  refresh: () => void;
}
export function CompliancePanel({ api, data: c, refresh }: Props) {
  const { busy, run, errorNode } = useTask();
  const solo = c.complianceTrack === "SOLO_CREATOR";
  const locked = downgradeLocked(c);
  const evidence = c.escalation;
  const bound = c.boundDecision;
  function decide(value: Ruling) {
    const label = value === "VETO" ? "否决" : "放行";
    if (!window.confirm(`以 BioFood-CSO 身份${label}版本 ${c.targetVersion}？`)) {
      return;
    }
    void run(async () => {
      await api.rule(value, c);
      toast.success("裁决已记录");
      refresh();
    });
  }
  return (
    <>
      <div className={actions}>
        <h2 className={heading}>
          {solo ? "个人创作" : "企业合规"} · {c.complianceTrack}
        </h2>
        {c.autoEscalated && <strong>已自动升级</strong>}
        <Button
          className="ml-auto"
          variant="outline"
          disabled={busy || locked}
          onClick={() =>
            run(async () => {
              await api.track(solo ? "ENTERPRISE_COMPLIANCE" : "SOLO_CREATOR");
              refresh();
            })
          }
        >
          {solo ? "切换至企业合规" : "切换至个人创作"}
        </Button>
      </div>
      {locked && <p className={hint}>存在强制复核要求或生效规则包，无法降级。</p>}
      <p>
        规则包 · {solo ? "无需配置" : c.rulePackMissing ? "未配置" : "已启用"}　签署人 ·{" "}
        {c.requiredGates.join("、")}
      </p>
      {evidence && (
        <div className="flex flex-col gap-2 break-all rounded-lg border border-border/20 bg-background/70 p-3">
          <p>
            {evidence.source} · {evidence.timestamp}
          </p>
          <p>命中词 · {evidence.matchedTerms.join("、")}</p>
          <p className={hint}>证据摘要 {evidence.evidenceDigest}</p>
        </div>
      )}
      <h3 className={heading}>BioFood-CSO · {c.csoStatus}</h3>
      <div className="flex flex-col gap-2 break-all text-sm">
        <p>
          当前版本 {c.targetVersion} · 依赖摘要 {c.dependencyDigest}
        </p>
        <p>内容摘要 {c.contentDigest}</p>
        {bound && (
          <p>
            最近裁决 {bound.decision} · 复核人 #{c.reviewer} · 版本 {bound.targetVersion} ·{" "}
            {bound.dependencyDigest}
          </p>
        )}
      </div>
      {c.csoStatus !== "NOT_REQUIRED" && (
        <div className={actions}>
          <Button disabled={busy} onClick={() => decide("CLEAR")}>
            复核放行
          </Button>
          <Button variant="destructive" disabled={busy} onClick={() => decide("VETO")}>
            否决版本
          </Button>
        </div>
      )}
      {errorNode}
    </>
  );
}

export function eligible(row: DecisionView, freeze: boolean) {
  const proof = inboxProof(row.evidence);
  return (
    row.status === "PENDING" &&
    (row.category === "FREEZE_DELIVERY") === freeze &&
    !["TOURNAMENT_SELECTION", "SCHEDULE_DEADLINE_BREACH"].includes(row.category) &&
    String(row.decisionType) !== "SNAPSHOT_SIGNOFF" &&
    proof.targetVersion != null &&
    !!proof.dependencyDigest
  );
}
const issues: Record<string, string> = {
  APPROVAL_EVIDENCE_STALE: "审批依据已变化，请刷新后核对",
  DELIVERY_SNAPSHOT_STALE: "交付快照已过期，请重新送审",
  VERSION_CONFLICT: "版本已变化，请刷新",
  COMPLIANCE_RULE_PACK_REQUIRED: "请先配置规则包",
  ACCESS_DENIED: "需要管理员权限",
  HUMAN_APPROVAL_REQUIRED: "请由真人管理员签署",
  ACTION_REJECTED: "操作被拒绝，请检查签署条件",
  ALREADY_DECIDED: "已处理，请刷新",
  APPROVED: "已通过",
  LOCKED: "已锁定",
  FROZEN: "已冻结",
};
export function BatchPanel({ api, data, refresh, rows }: Props & { rows: DecisionView[] }) {
  const [freeze, setFreeze] = useState(false);
  const [selected, setSelected] = useState<DecisionView[]>([]);
  const [results, setResults] = useState<BatchResult[]>([]);
  const { busy, run, errorNode } = useTask();
  const blocked = approvalBlock(data);
  const options = rows.filter((row) => eligible(row, freeze));
  const chosen = selected.filter((row) => options.includes(row));
  const disabled = busy || !!blocked;
  return (
    <>
      <div className={actions}>
        <h2 className={heading}>批量签署</h2>
        <label className={actions}>
          <input
            type="checkbox"
            checked={freeze}
            disabled={disabled}
            onChange={(e) => {
              setSelected([]);
              setResults([]);
              setFreeze(e.target.checked);
            }}
          />
          冻结交付
        </label>
      </div>
      {blocked && (
        <p role="alert" className="text-destructive">
          {blocked}
        </p>
      )}
      {!options.length && <p className={hint}>当前没有可{freeze ? "冻结" : "签署"}的待办。</p>}
      {options.map((row) => {
        const proof = inboxProof(row.evidence);
        const checked = chosen.includes(row);
        return (
          <label key={row.id} className="flex min-w-0 items-start gap-2 text-sm">
            <input
              type="checkbox"
              disabled={disabled || (!checked && chosen.length >= 50)}
              checked={checked}
              onChange={() => setSelected(checked ? chosen.filter((v) => v !== row) : [...chosen, row])}
            />
            <span className="break-all">
              #{row.id} · {row.title} · {row.targetKind} #{row.targetId}
              <span className="block text-muted-foreground">
                决策 v{row.version} / 目标 v{proof.targetVersion} · {proof.dependencyDigest}
              </span>
            </span>
          </label>
        );
      })}
      <div className={actions}>
        <Button
          disabled={disabled || !chosen.length}
          onClick={() => {
            if (
              !window.confirm(
                `确认${freeze ? "冻结交付" : "签署并锁定"} ${chosen.length} 项？各项将单独生效。`,
              )
            ) {
              return;
            }
            void run(async () => {
              setResults(await api.batch(chosen, freeze));
              setSelected([]);
              refresh();
            });
          }}
        >
          {freeze ? "冻结所选" : "签署并锁定"}（{chosen.length}）
        </Button>
      </div>
      {errorNode}
      <ul aria-live="polite">
        {results.map((r) => (
          <li key={r.id}>
            #{r.id} · {issues[r.status] ?? r.status}
          </li>
        ))}
      </ul>
    </>
  );
}
