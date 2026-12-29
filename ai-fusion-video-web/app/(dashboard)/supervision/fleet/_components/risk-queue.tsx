import Link from "next/link";
import type { Fleet, Pool } from "@/lib/api/supervision-fleet";

export function slack(seconds: number | null) {
  if (seconds == null) {
    return "交期未设置";
  }
  return (seconds < 0 ? "预计逾期 " : "交期余量 ") + Math.ceil(Math.abs(seconds) / 60) + " 分钟";
}

export function BudgetLine({ pool }: { pool: Pool }) {
  return <div className="flex flex-col gap-1 text-sm tabular-nums">
    <span>{pool.consumedUnits} / {pool.maxUnits ?? "未设上限"} 点
      {pool.stopped && <strong className="text-destructive"> · 已停单</strong>}</span>
    {pool.maxUnits != null && pool.maxUnits > 0 &&
      <progress aria-label="预算使用" className="h-2 w-full accent-primary" max={pool.maxUnits} value={pool.consumedUnits} />}
  </div>;
}

type ExceptionItem = Fleet["groups"][number]["items"][number];

export function riskKey({ projectId, decision }: ExceptionItem, causeGroupKey: string) {
  const scopeDigest = causeGroupKey.startsWith("TRIAL:") ? causeGroupKey.slice(6) : decision.dependencyDigest;
  const targetKey = [decision.targetKind, decision.targetId, decision.targetVersion];
  return JSON.stringify([projectId, decision.decisionId, decision.sessionId, scopeDigest, targetKey]);
}

export function RiskQueue({ groups }: Pick<Fleet, "groups">) {
  return <section className="flex min-w-0 flex-col gap-3">
    <h2 className="text-lg font-semibold">待决例外</h2>
    {!groups.length && <p>暂无待决例外</p>}
    {groups.map(group => <details key={group.causeGroupKey}
      className="rounded-xl border border-border/30 bg-card p-4">
      <summary className="cursor-pointer break-words font-medium focus-visible:ring-2 focus-visible:ring-ring">
        {["合规否决", "扣费冻结", "证据降级", "投递告警", "待复核"][group.risk.tier]} · {group.items[0].decision.title} · {group.count} 项
        <span className="block pt-2 text-sm font-normal text-muted-foreground">
          风险 {group.risk.costImpact} 点 · 影响 {group.risk.affectedCount} 镜 · {slack(group.risk.slackSeconds)}
        </span>
      </summary>
      {group.items.map(item =>
        <Link key={riskKey(item, group.causeGroupKey)} href={item.deepLink}
          className="flex flex-col gap-1 break-words border-t border-border/20 py-3 text-sm hover:underline focus-visible:ring-2 focus-visible:ring-ring">
          <strong>{item.projectName} · {item.decision.targetKind} #{item.decision.targetId} · 进入总导演台</strong>
          {item.decision.summary ?? item.decision.title}
        </Link>)}
    </details>)}
  </section>;
}
