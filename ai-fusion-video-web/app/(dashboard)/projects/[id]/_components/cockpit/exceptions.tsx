import { useState } from "react";
import { Button } from "@/components/ui/button";
import { SafeImage } from "@/components/media/managed-image";
import type { Cast, Episode, Finding, Target } from "@/lib/api/season-cockpit";
import { managedPreviewReference } from "@/lib/supervision-media";
import { actions, heading, hint, Picker } from "./shared";

const grades: Record<string, string> = {
  HARD_RED_MISSING_SHOT: "缺失镜头",
  HARD_RED_BLACK_OR_SILENT: "黑屏或静音",
  HARD_RED_SUBTITLE_DEFECT: "字幕缺陷",
  HARD_RED_IDENTITY_OR_VOICE_MISMATCH: "角色或声音不符",
  HARD_RED_COMPLIANCE_VIOLATION: "合规异常",
  SOFT_YELLOW_AESTHETIC: "审美偏差",
  QC_UNVERIFIED_DEGRADED: "质检未核验",
};
const states: Record<string, string> = {
  OPEN: "待处理",
  PENDING: "待裁决",
  VETO: "已否决",
  STALE: "已过期",
  COMPLIANCE_RULE_PACK_REQUIRED: "缺少合规规则包",
  ADOPT_ZERO_COST_PREVIEW: "已采纳预修",
  AUTHORIZE_PAID_L15: "已授权返修",
  DISMISS: "已忽略",
};
function options(title: string, items: Record<string, string>) {
  return [
    { value: "all", label: title },
    ...Object.entries(items).map(([value, label]) => ({ value, label })),
  ];
}

export function Exceptions({
  episodes,
  findings,
  repair,
  episode,
  select,
  promote,
}: {
  episodes: Episode[];
  findings: Finding[];
  repair: (target: Target) => void;
  episode: string;
  select: (episode: string) => void;
  promote: () => void;
}) {
  const [severity, setSeverity] = useState("all");
  const [category, setCategory] = useState("all");
  const [status, setStatus] = useState("all");
  const names = Object.fromEntries(episodes.map((e) => [e.episodeId, `第 ${e.episodeNumber} 集`]));
  const rows = findings.filter(
    (f) =>
      (episode === "all" || episode === String(f.episodeId)) &&
      (severity === "all" || severity === f.severity) &&
      (category === "all" || category === f.category) &&
      (status === "all" || status === f.status),
  );
  return (
    <>
      <div className={actions}>
        <h2 className={heading}>跨集异常 · {rows.length} 条</h2>
        <Button className="ml-auto" variant="outline" onClick={promote}>
          跨集推广规则
        </Button>
      </div>
      <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-4">
        <Picker
          title="严重程度"
          items={options("全部等级", { HARD_RED: "红 · 硬性异常", SOFT_YELLOW: "黄 · 提醒" })}
          value={severity}
          change={setSeverity}
        />
        <Picker title="分集" items={options("全部分集", names)} value={episode} change={select} />
        <Picker title="类别" items={options("全部类别", grades)} value={category} change={setCategory} />
        <Picker
          title="处理状态"
          items={options(
            "全部状态",
            Object.fromEntries(findings.map((f) => [f.status, states[f.status] ?? f.status])),
          )}
          value={status}
          change={setStatus}
        />
      </div>
      {!rows.length && <p className={hint}>当前范围没有异常。</p>}
      <ul className="divide-y divide-border/20">
        {rows.map(({ episodeId, shotId, version, severity, category, status, startMs, endMs }) => (
          <li
            className="flex flex-wrap items-center gap-3 py-3 text-sm"
            key={[episodeId, shotId, category, status].join("-")}
          >
            {severity === "HARD_RED" ? (
              <strong className="text-destructive">红 · 阻断</strong>
            ) : (
              <strong className="text-amber-700 dark:text-amber-400">黄 · 提醒</strong>
            )}
            <span>
              {names[episodeId] ?? "分集 #" + episodeId} {shotId != null && " · 镜头 #" + shotId}
            </span>
            <span>{grades[category] ?? category}</span>
            {startMs != null && endMs != null && (
              <span className={hint}>
                {startMs / 1000} – {endMs / 1000} 秒
              </span>
            )}
            <span className="ml-auto">{states[status] ?? status}</span>
            {shotId != null && (
              <Button variant="outline" onClick={() => repair({ episodeId, shotId, version })}>
                画框返修
              </Button>
            )}
          </li>
        ))}
      </ul>
    </>
  );
}

function Frame({ src, label }: { src: string | null; label: string }) {
  return (
    src && (
      <figure className="w-24">
        <SafeImage alt={label} src={src} className="aspect-video w-full rounded-lg bg-muted object-contain" />
        <figcaption className="text-xs text-muted-foreground">{label}</figcaption>
      </figure>
    )
  );
}

export function CastWall({
  episodes,
  cast,
  repair,
}: {
  episodes: Episode[];
  cast: Cast[];
  repair: (target: Target) => void;
}) {
  return (
    <>
      <h2 className={heading}>角色与核心资产 · {cast.length} 组</h2>
      {!cast.length ? (
        <p className={hint}>暂无跨集参考帧。</p>
      ) : (
        <div className="overflow-x-auto p-1">
          <table className="text-left text-sm">
            <thead>
              <tr>
                <th className="sticky left-0 z-10 bg-card p-2">标准锚点</th>
                {episodes.map((e) => (
                  <th className="min-w-56 p-2" key={e.episodeId}>
                    第 {e.episodeNumber} 集
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {cast.map((c) => (
                <tr className="border-t border-border/20 align-top" key={c.itemId}>
                  <th className="sticky left-0 z-10 bg-card p-2">
                    {c.name} · #{c.itemId}
                    <div className="grid grid-cols-2 gap-2">
                      <Frame label="参考" src={c.reference} />
                      <Frame label="正面" src={managedPreviewReference(c.front)} />
                      <Frame label="侧面" src={managedPreviewReference(c.side)} />
                      <Frame label="背面" src={managedPreviewReference(c.back)} />
                    </div>
                  </th>
                  {episodes.map((e) => {
                    const samples = c.samples.filter((s) => s.episodeId === e.episodeId);
                    return (
                      <td key={e.episodeId} className="p-2">
                        {!samples.length && "—"}
                        {samples.map((s) => (
                          <div key={s.shotId} className="flex flex-col gap-2 py-2">
                            <div className="grid grid-cols-2 gap-2">
                              <Frame src={s.firstFrame} label="首帧" />
                              <Frame src={s.lastFrame} label="尾帧" />
                              <Frame src={managedPreviewReference(s.renderedFrame)} label="成片采样" />
                              <Frame src={managedPreviewReference(s.contactSheet)} label="采样拼图" />
                            </div>
                            <span>一致性 {s.consistencyScore ?? "—"}</span>
                            {s.warnings.map((w) => (
                              <span className="rounded-full bg-muted px-2 text-xs" key={w}>
                                {grades[w] ?? w}
                              </span>
                            ))}
                            <Button variant="outline" onClick={() => repair(s)}>
                              返修镜头 #{s.shotId}
                            </Button>
                          </div>
                        ))}
                      </td>
                    );
                  })}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </>
  );
}
