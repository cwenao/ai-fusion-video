"use client";

import { useCallback, useEffect, useState } from "react";
import { RefreshCw, ShieldAlert } from "lucide-react";
import Link from "next/link";
import { MainContentFrame } from "@/components/dashboard/main-content-frame";
import { Button } from "@/components/ui/button";
import { fleetApi, type Fleet } from "@/lib/api/supervision-fleet";
import { useAuthStore } from "@/lib/store/auth-store";
import { RiskQueue, BudgetLine, slack } from "./_components/risk-queue";
import { GlobalLimit } from "./_components/global-limit";

export default function FleetPage() {
  const admin = useAuthStore(state => state.user?.roles?.includes("admin"));
  const [data, setData] = useState<Fleet>();
  const [error, setError] = useState(false);
  const [busy, setBusy] = useState(true);
  const reload = useCallback(async () => {
    setBusy(true);
    try {
      setData(await fleetApi.overview());
      setError(false);
    } catch {
      setError(true);
    } finally {
      setBusy(false);
    }
  }, []);
  useEffect(() => {
    void reload();
  }, [reload]);
  const high = data?.groups.filter(g => g.risk.tier < 4).reduce((n, group) => n + group.count, 0);
  return <MainContentFrame contentClassName="flex flex-col gap-6">
    <header className="flex items-center gap-3">
      <div className="mr-auto flex flex-col gap-1">
        <h1 className="text-2xl font-semibold">组合监督台</h1>
        {data && <p className="text-sm text-muted-foreground">{data.projects.length} 个活跃项目 · {data.groups.length} 组待办</p>}
      </div>
      <Button variant="outline" disabled={busy} onClick={reload}><RefreshCw />刷新</Button>
    </header>
    {error && <p role="alert">项目读取失败，请刷新重试。</p>}
    {!data && busy && <p role="status">正在读取项目…</p>}
    {data && <>
      {(!!high || data.globalBudget?.stopped) && <div role="alert"
        className="flex items-center gap-2 rounded-xl border border-destructive/40 bg-card p-4 text-destructive">
        <ShieldAlert />{data.globalBudget?.stopped && "全局预算已用完，已停新单。"}{high} 项高危待办
      </div>}
      <div className="grid min-w-0 gap-6 lg:grid-cols-[minmax(0,2fr)_minmax(18rem,1fr)]">
        <RiskQueue groups={data.groups} />
        <aside className="flex min-w-0 flex-col gap-4">
          {admin && data.globalBudget && <GlobalLimit value={data.globalBudget} reload={reload} />}
          <h2 className="text-lg font-semibold">项目预算与交期</h2>
          {!data.projects.length && <p>暂无活跃项目</p>}
          {data.projects.map(row => <article key={row.projectId}
            className="flex min-w-0 flex-col gap-2 border-b border-border/20 pb-4">
            <Link className="break-words font-medium underline underline-offset-4" href={`/projects/${row.projectId}/supervision`}>
              {row.name}
            </Link>
            <BudgetLine pool={row.budget} />
            <span className="text-sm text-muted-foreground">{row.status ?? "未开拍"} · {slack(row.slackSeconds)}</span>
            {admin && <Button variant="outline" nativeButton={false}
              render={<Link href={`/supervision/fleet/${row.projectId}/external-approvals`} />}>审批渠道</Button>}
          </article>)}
        </aside>
      </div>
    </>}
  </MainContentFrame>;
}
