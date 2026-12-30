"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { directorApi, type Comparison, type Impact } from "@/lib/api/supervision-director";
import { selectedItem } from "@/lib/supervision-director";
import { toastApiError } from "@/lib/api/toast-api-error";
import { StudioPicker } from "./phase5b-controls";
import { Schedule, type PanelProps } from "./director-panels";
import { SynchronizedTrial } from "./synchronized-trial";

const sources = [
  { value: "global", label: "全项目" }, { value: "voice", label: "角色声线" },
  { value: "anchor", label: "视觉锚点" }, { value: "directive", label: "导演手令" },
];

const variants = [
  { value: "WARM,COOL", label: "冷暖调 · 2 路" },
  { value: "LOW,HIGH", label: "低声 / 高声 · 2 路" },
  { value: "LOW,HIGH,WARM", label: "声线与暖调 · 3 路" },
  { value: "LOW,HIGH,WARM,COOL", label: "声线与冷暖调 · 4 路" },
];

export function ImpactTrial({ projectId, data, query, reload }: PanelProps) {
  const { progress, review, overview } = data;
  const [kind, setKind] = useState("global");
  const [source, setSource] = useState("");
  const [impact, setImpact] = useState<Impact>();
  const [representative, setRepresentative] = useState<number>();
  const [real, setReal] = useState(false);
  const [samples, setSamples] = useState([{ videoUrl: "", audioUrl: "" }, { videoUrl: "", audioUrl: "" }]);
  const [busy, setBusy] = useState(false);
  const [choice, setChoice] = useState(variants[0].value);
  const [comparison, setComparison] = useState<Comparison>();
  const [error, setError] = useState(false);
  const linked = selectedItem(data.cards, query);
  const target = Number(query.get("sessionId")) || linked?.sessionId;
  const [session, setSession] = useState<number | undefined>(target ?? undefined);
  const ref = useRef<HTMLElement>(null);
  useEffect(() => {
    if (session && session === target) {
      ref.current?.focus();
    }
  }, [session, target]);
  const api = directorApi(projectId);
  const row = data.cards.flatMap(card => card.items).find(item => item.sessionId === session);
  const version = row?.decisionVersion;
  const load = useCallback(async (id: number) => directorApi(projectId).compare(id), [projectId]);
  useEffect(() => {
    if (!session) {
      return;
    }
    let active = true;
    void load(session).then(value => {
      if (active) {
        setComparison(value);
        setError(false);

      }
    }).catch(reason => {
      if (active) {
        setError(true);
        toastApiError(reason, "试制对比加载失败");
      }
    });
    return () => {
      active = false;
    };
  }, [session, load, version, row?.targetId]);
  async function run(action: () => Promise<void>) {
    setBusy(true);
    try {
      await action();
    } catch (reason) {
      toastApiError(reason);
    } finally {
      setBusy(false);
    }
  }

  const shot = impact?.affectedShots.find(item => item.shotId === representative);
  const request = useRef<{ key: string; id: string } | null>(null);
  async function trial() {
    if (!shot || !impact) {
      return;
    }
    const body = {
      source: impact.source, representativeShotId: shot.shotId,
      targetVersion: shot.targetVersion, dependencyDigest: shot.dependencyDigest,
      ...(real ? { trialMode: "REAL_TRIAL", samples } : { trialMode: "LOCAL_PREVIEW", variants: choice.split(",") }),
    };
    const key = JSON.stringify(body);
    if (request.current?.key !== key) {
      request.current = { key, id: crypto.randomUUID() };
    }
    const value = await api.trial({ ...body, requestId: request.current.id });
    setComparison(value);
    setSession(value.sessionId);
    setError(false);
    await reload();
  }
  const current = comparison?.sessionId === session ? comparison : undefined;
  const stale = session === target && current && (
    (query.has("targetKind") && query.get("targetKind") !== "shot")
    || (query.has("targetId") && Number(query.get("targetId")) !== current.representativeShotId)
    || (query.has("targetVersion") && Number(query.get("targetVersion")) !== current.targetVersion));
  const global = kind === "global";
  return (
    <section tabIndex={-1} ref={ref} className="flex min-w-0 flex-col gap-4 rounded-xl border border-border/30 bg-card p-4 focus-visible:ring-2 focus-visible:ring-ring">
      <h2 className="font-semibold">改动影响与代表镜</h2>
      {progress.runId && progress.runEpoch ? <div className="flex flex-wrap items-center gap-2">
        <StudioPicker label="改动来源" value={kind} items={sources} disabled={busy} onChange={next => {
          setKind(next);
          setImpact(undefined);
          setSource("");
        }} />
        {!global && <Input aria-label="来源编号" placeholder="来源编号" type="number" min={1} disabled={busy}
          value={source} className="w-36" onChange={event => {
            setSource(event.target.value);
            setImpact(undefined);
          }} />}
        {overview.canEdit && <span className="text-sm text-muted-foreground">超出直拍上限时需先确认代表镜。</span>}
        <Button variant="outline" disabled={busy || !global && (!Number.isSafeInteger(+source) || +source < 1)}
          onClick={() => run(async () => {
            const result = await api.impact({ sourceKind: kind, sourceId: global ? projectId : +source,
              runId: progress.runId!, runEpoch: progress.runEpoch! });
            setImpact(result);
            setRepresentative(result.affectedShots[0]?.shotId);
            setChoice(kind === "voice" ? "LOW,HIGH" : "WARM,COOL");
          })}>预估影响</Button>
      </div> : <span className="text-sm text-muted-foreground">启动运行后可预估改动影响</span>}
      {impact && <div className="flex min-w-0 flex-col gap-3 text-sm">
        <p>影响 {impact.affectedShots.length} 镜 · 已实付 {impact.spentActualUnits} · 增量 {impact.estimatedIncrementalMinUnits}
          –{impact.estimatedIncrementalMaxUnits} 单元（最坏上界）</p>
        <Schedule timing={impact} />
        {impact.representativeRequired && !(current?.status === "APPROVED" && current.scopeDigest === impact.scopeDigest) &&
          <p role="alert" className="text-destructive">请先选择代表镜，选优并确认后再放量。</p>}
        {impact.representativeRequired && overview.canManage && <Button variant="outline" disabled={busy}
          onClick={() => run(async () => {
            await api.commitScope(impact);
            await reload();
          })}>确认范围并暂停整批重拍</Button>}
        <ul className="flex flex-wrap gap-2">
          {impact.affectedShots.map(item => <li key={item.shotId}>
            <Button variant="secondary" aria-pressed={representative === item.shotId} disabled={busy}
              onClick={() => setRepresentative(item.shotId)}>
              {representative === item.shotId && "代表镜 · "}{item.shotNumber} · v{item.targetVersion} · {item.minUnits}–{item.maxUnits}
            </Button>
          </li>)}
        </ul>
        {shot && overview.canEdit && <div className="flex flex-wrap items-center gap-2">
          <Button variant="secondary" aria-pressed={real} disabled={busy} onClick={() => setReal(!real)}>
            {real ? "切换本地预演" : "使用真实小样"}
          </Button>
          {real ? samples.map((sample, index) => <div key={index} className="flex min-w-0 flex-wrap gap-2 p-1">
            {(["videoUrl", "audioUrl"] as const).map(key => <label key={key} className="flex min-w-0 flex-col gap-2">
              小样 {index + 1} · {key === "audioUrl" ? "独立音轨" : "视频"}素材编号
              <Input value={sample[key]} disabled={busy} onChange={event =>
                setSamples(samples.map((item, i) => i === index ? { ...item, [key]: event.target.value } : item))} />
            </label>)}
          </div>) : <StudioPicker label="试制方案" value={choice} disabled={busy} onChange={setChoice} items={variants} />}
          <span>{real ? "复用已生成素材，不重复计费" : "本地预演 · 0 点"}</span>
          <Button disabled={busy || impact.source.runEpoch !== progress.runEpoch} onClick={() => run(trial)}>
            {busy ? "处理中…" : real ? "对比真实小样" : "本地预演"}
          </Button>
        </div>}
      </div>}
      {!!review?.sessionIds.length && <StudioPicker label="试制记录" value={session ?? null} disabled={busy}
        items={review.sessionIds.map(value => ({ value, label: `代表镜对比 #${value}` }))}
        onChange={setSession} />}
      {error && <p role="alert">对比加载失败，请刷新任务。</p>}
      {stale && <p role="alert">链接与试制版本不一致，请重新选择记录。</p>}
      {current && !stale && !error && <>
        <h3 className="font-medium">镜头 #{current.representativeShotId} · v{current.targetVersion} · {current.status}</h3>
        <SynchronizedTrial key={current.sessionId} comparison={current}
          disabled={!overview.canManage || busy || version == null || row?.decisionId !== current.decisionId}
          choose={winnerCandidateId => run(async () => {
            await api.decide(current.decisionId!, version!, "SELECT_WINNER", row!, { winnerCandidateId });
            setComparison(await load(current.sessionId));
            await reload();
          })} />
        {current.status === "SELECTED" && overview.canManage && <Button disabled={busy} onClick={() => run(async () => {
          const updated = await api.approve(current);
          setImpact(updated);
          setComparison(await load(current.sessionId));
          await reload();
        })}>确认代表镜并解锁整批重拍</Button>}
        {current.status === "APPROVED" && <p role="status">代表镜已确认 · 放量前将复核片源与排期</p>}
      </>}
    </section>
  );
}
