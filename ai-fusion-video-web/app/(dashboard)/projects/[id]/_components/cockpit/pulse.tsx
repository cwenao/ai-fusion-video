import type { Pulse, Audit, Finding, Modality, EpisodeAudit } from "@/lib/api/season-cockpit";
import { Activity, AlertTriangle, CircleCheck, CircleDashed } from "lucide-react";
import { heading, panel, hint } from "./shared";

function ratio(value: number | null) {
  return value == null ? "—" : (value * 100).toFixed(1) + "%";
}
function Mix({ data: m }: { data: Modality }) {
  return (
    <div className="flex flex-col gap-1 text-sm">
      <div className="flex h-2 overflow-hidden rounded-lg bg-muted" aria-label="已核验时长构成">
        <div
          className="bg-primary"
          style={{ width: m.cloudVideoRatio == null ? 0 : ratio(m.cloudVideoRatio) }}
        />
        <div
          className="bg-muted-foreground"
          style={{ width: m.bTier25dRatio == null ? 0 : ratio(m.bTier25dRatio) }}
        />
      </div>
      <p>
        纯云视频占比 {ratio(m.cloudVideoRatio)} · {m.cloudVideoShots} 镜 / {m.cloudVideoSeconds.toFixed(2)} 秒
      </p>
      <p>
        B 档 2.5D 占比 {ratio(m.bTier25dRatio)} · {m.bTier25dShots} 镜 / {m.bTier25dSeconds.toFixed(2)} 秒
      </p>
      {m.unverifiedShots > 0 ? (
        <p role="alert" className="flex items-center gap-1 text-destructive">
          <AlertTriangle className="size-4" />
          未核验 {m.unverifiedShots} 镜，未计入占比
        </p>
      ) : (
        <p className={hint}>未核验 0 镜</p>
      )}
    </div>
  );
}
export function reviewLabel(row?: EpisodeAudit) {
  if (!row) {
    return "质检与盲审 —";
  }
  return {
    MISSING: "缺少成片",
    STALE: "版本已过期",
    QC_FAILED: "质检未通过",
    PENDING: "质检通过 · 待盲审",
    VERIFIED: "质检通过 · 已盲审",
  }[row.review.status];
}
export function PulseBar({
  pulse,
  audit,
  findings,
  select,
}: {
  pulse: Pulse;
  audit?: Audit;
  findings?: Finding[];
  select: (id: number) => void;
}) {
  const { billing: b, hourlyBurn: h } = pulse;
  return (
    <section aria-label="全季脉冲" className={panel + " tabular-nums"}>
      <div className="flex items-center gap-2">
        <Activity className="size-5 text-primary" />
        <h2 className={heading}>全季脉冲 · {pulse.episodes.length} 集</h2>
      </div>
      <div className="grid min-w-0 gap-4 text-sm lg:grid-cols-3">
        <div className="flex flex-col gap-1">
          <p className={hint}>账单实扣 · SETTLED</p>
          <strong className="text-2xl">{b.watermark.SETTLED}</strong>
          <p className="break-all text-muted-foreground">应计待对账 · ACCRUED_PENDING_RECONCILE</p>
          <strong>{b.watermark.ACCRUED_PENDING_RECONCILE}</strong>
        </div>
        <div className="flex flex-col gap-1">
          <p className={hint}>小时消耗 · BurnRateBreaker</p>
          <strong className="text-2xl">
            {h.projectUnits} / {h.projectLimit ?? "—"}
          </strong>
          {h.tripped ? (
            <strong role="alert" className="text-destructive">
              小时消耗已熔断
            </strong>
          ) : (
            <p>未熔断 · 全局上限 {h.globalLimit ?? "—"}</p>
          )}
          <p>
            分集已用 {b.spent} / 配额 {b.allocated} · 余 {b.remaining}
          </p>
          {!b.conserved && <p className="text-destructive">子钱包尚未核平</p>}
        </div>
        <Mix data={pulse.modality} />
      </div>
      {pulse.episodes.length === 0 ? (
        <p className={hint}>暂无分集，可在高级菜单中创建分镜。</p>
      ) : (
        <ol className="flex gap-2 overflow-x-auto p-1 xl:grid xl:grid-cols-5">
          {pulse.episodes.map((ep) => {
            const row = audit?.episodes.find((item) => item.episodeId === ep.episodeId);
            const red = findings?.filter(
              (f) => f.episodeId === ep.episodeId && f.severity === "HARD_RED",
            ).length;
            const yellow = findings?.filter(
              (f) => f.episodeId === ep.episodeId && f.severity === "SOFT_YELLOW",
            ).length;
            const Icon = row?.review.status === "VERIFIED" ? CircleCheck : CircleDashed;
            const w = ep.wallet;
            return (
              <li key={ep.episodeId} className="w-48 shrink-0 xl:w-auto xl:min-w-0">
                <button
                  type="button"
                  onClick={() => select(ep.episodeId)}
                  className="flex h-full w-full flex-col gap-1.5 rounded-lg border border-border/40 bg-background/70 p-3 text-left text-xs hover:bg-muted focus-visible:ring-2 focus-visible:ring-ring"
                >
                  <span className="w-full truncate text-sm font-semibold" title={ep.title}>
                    第 {ep.episodeNumber} 集 · {ep.title}
                  </span>
                  <span className="break-all">
                    {ep.phase === "UNSCHEDULED" ? "未排程" : ep.phase} · {ep.completed}/{ep.total}
                  </span>
                  {ep.total > 0 && (
                    <span className="h-1 w-full overflow-hidden rounded-lg bg-muted">
                      <span
                        className="block h-full bg-primary"
                        style={{ width: ratio(ep.completed / ep.total) }}
                      />
                    </span>
                  )}
                  <span className="flex items-center gap-1">
                    <Icon className="size-4" />
                    {reviewLabel(row)}
                  </span>
                  <span className="flex gap-3">
                    <span className="text-destructive">红 {red ?? "—"}</span>
                    <span>黄 {yellow ?? "—"}</span>
                  </span>
                  <span className="text-muted-foreground">
                    {w ? `已用 ${w.spent} / ${w.allocated} · 余 ${w.remaining}` : "未分配子钱包"}
                  </span>
                </button>
              </li>
            );
          })}
        </ol>
      )}
    </section>
  );
}
