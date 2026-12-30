"use client";

import { useState } from "react";
import { ManagedAudio } from "@/components/media/managed-audio";
import { ManagedVideo } from "@/components/media/managed-video";
import { SafeImage } from "@/components/media/managed-image";
import { Button } from "@/components/ui/button";
import { Sheet, SheetContent, SheetHeader, SheetTitle } from "@/components/ui/sheet";
import { directorApi, type DecisionLink, type Round } from "@/lib/api/supervision-director";

const reasons: Record<string, string> = {
  PROMOTED: "已采纳", RETRY_ALLOWED: "未通过，允许重试", NEIGHBOR_REGRESSION: "邻镜复验未通过",
  COMMON_CAUSE: "同因熔断", HUMAN_REVIEW: "转人工复核", NO_IMPROVEMENT: "改善不足",
  REVIEWING: "复验中", LIMIT_REACHED: "已达尝试上限", REVIEW_TIMEOUT: "复验超时",
};

export function DecisionEvidence({ project, row }: { project: number; row: DecisionLink }) {
  const group = row.evidence?.group;
  const renders = group && typeof group === "object" && "renders" in group ? group.renders : undefined;
  const [open, setOpen] = useState(false);
  const [rounds, setRounds] = useState<Round[]>();
  const [error, setError] = useState(false);
  async function history() {
    setOpen(true);
    setError(false);
    setRounds(undefined);
    try {
      setRounds(await directorApi(project).history(row.targetId));
    } catch {
      setError(true);
    }
  }
  return <div className="flex w-full min-w-0 flex-col gap-2 break-words">
    {row.summary && <p>{row.summary}</p>}
    <div className="flex flex-wrap items-center gap-2">
      {row.thumbnailUrl && <SafeImage width={144} height={81} alt="决策缩略图"
        src={row.thumbnailUrl.replace(/^\/api\/media-content\//, "media://")} />}
      {row.evidenceGrade && <strong className="rounded-full bg-muted px-2">{row.evidenceGrade}</strong>}
      {row.risk && <span>影响 {row.risk.affectedCount} 镜 · 风险 {row.risk.costImpact} 点</span>}
      {row.recommendedTab && <span>建议查看 · {({ review: "验成片", decisions: "做决定", charges: "核销台",
        compliance: "合规复核", delivery: "交付快照" } as Record<string, string>)[row.recommendedTab] ?? row.recommendedTab}</span>}
      {row.targetKind === "shot" && <Button variant="outline" onClick={history}>自愈回放</Button>}
    </div>
    {row.overrides?.map(g => <p key={g.allowedAction + g.expiresAt}>{g.allowedAction} · {g.status} · {g.expiresAt}</p>)}
    {row.targetKind === "SEASON_NODE" && row.evidence?.artifacts && typeof row.evidence.artifacts === "object" ? (
      <details>
        <summary className="cursor-pointer">查看定调与预演</summary>
        {renders && typeof renders === "object" && "audio" in renders && "animatic" in renders
          && typeof renders.audio === "string" && typeof renders.animatic === "string" ? (
          <div className="flex max-w-xl flex-col gap-2 p-1">
            整集听审
            <ManagedAudio controls preload="none" className="w-full" src={`media://${renders.audio}`} />
            有声动态预演
            <ManagedVideo controls preload="none" className="w-full rounded-lg" src={`media://${renders.animatic}`} />
          </div>
        ) : null}
        <ol className="flex flex-col gap-3 p-1">
          {Object.entries(row.evidence.artifacts).map(([id, value]) => (
            <li className="flex flex-col gap-2" key={id}>
              镜头 #{id}
              {value.preview ? <ManagedVideo controls preload="none" className="w-full max-w-xl rounded-lg"
                src={`media://${value.preview}`} /> : <div className="flex flex-wrap gap-2">
                <SafeImage width={240} height={135} alt="定调首帧" src={`media://${value.first}`} />
                <SafeImage width={240} height={135} alt="定调尾帧" src={`media://${value.last}`} />
              </div>}
            </li>
          ))}
        </ol>
      </details>
    ) : row.evidence && <details>
      <summary className="cursor-pointer">审阅证据</summary>
      <pre className="whitespace-pre-wrap break-all text-xs">{JSON.stringify(row.evidence, null, 2)}</pre>
    </details>}
    <Sheet open={open} onOpenChange={setOpen}>
      <SheetContent className="overflow-y-auto">
        <SheetHeader><SheetTitle>镜头 #{row.targetId} · 自愈回放</SheetTitle></SheetHeader>
        <ol className="flex flex-col gap-4 p-4 text-sm">
          {error ? <li role="alert">回放读取失败，请重试</li> : !rounds ? <li>正在读取…</li>
            : !rounds.length ? <li>暂无自愈记录</li> : rounds.map(r => <li key={r.id}
              className="flex min-w-0 flex-col gap-2 break-all border-b border-border/20 pb-3">
              <strong>{r.attempt ? "第 " + r.attempt + " 轮" : "尝试前检查"} · {reasons[r.status] ?? r.status}</strong>
              <p>缺陷 {r.faultCode} · {r.evidenceGrade}</p>
              <p>缺陷区间 {r.timecodeStartMs}–{r.timecodeEndMs} 毫秒</p>
              <p>参数调整 {JSON.stringify(r.strategy)}</p>
              <p>前镜 {r.comparison.checks?.previous ?? "—"} · 后镜 {r.comparison.checks?.next ?? "—"}</p>
              <p>复验 {r.comparison.beforeScore ?? "—"} → {r.comparison.afterScore ?? "—"}</p>
              <p>本轮 {r.costUnits} 点 · 累计 {r.cumulativeUnits} 点</p>
            </li>)}
        </ol>
      </SheetContent>
    </Sheet>
  </div>;
}
