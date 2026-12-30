"use client";

import { useEffect, useRef, useState, type PointerEvent } from "react";
import { Check, CircleAlert, Clapperboard, Pencil, ShieldCheck } from "lucide-react";
import { SafeImage } from "@/components/media/managed-image";
import { ManagedVideo } from "@/components/media/managed-video";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { supervisionPhase5bApi as api, type Box, type Decision, type Defect, type Overview, type RedPreview, type ReviewShot } from "@/lib/api/supervision-phase5b";
import { decisionLabels, defectLabels, normalizedBox, redlineLocked, strategyLabels, type Point } from "@/lib/supervision-phase5b-helpers";
import { directorApi, type DecisionLink, type Target, type ImpactPreview } from "@/lib/api/supervision-director";
import { toastApiError } from "@/lib/api/toast-api-error";
import { StudioPicker, useStudioOverview } from "./phase5b-controls";

function point(event: PointerEvent<HTMLCanvasElement>): Point {
  const rect = event.currentTarget.getBoundingClientRect();
  return { x: (event.clientX - rect.left) / rect.width, y: (event.clientY - rect.top) / rect.height };
}

function RedlinePlayer({ shot, preview, disabled, locked, compile, projectId, targets, canManage, pending }: {
  shot: ReviewShot;
  preview: RedPreview;
  disabled: boolean;
  locked: boolean;
  canManage: boolean;
  projectId: number;
  targets: Target[];
  pending?: DecisionLink;
  compile: (frameTimeMs: number, box: Box, defect: Defect, token?: string) => void;
}) {
  const token = useRef<string | undefined>(undefined);
  const [expires, setExpires] = useState(0);
  const [seconds, setSeconds] = useState(0);
  const [issuing, setIssuing] = useState(false);
  const [impact, setImpact] = useState<ImpactPreview>();
  const [requested, setRequested] = useState(false);
  const mounted = useRef(false);
  const blocked = locked && !seconds;
  const target = targets[0];
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      token.current = undefined;
    };
  }, []);
  useEffect(() => {
    if (!expires) {
      return;
    }
    const timer = window.setInterval(() => {
      const remaining = Math.max(0, Math.ceil((expires - Date.now()) / 1000));
      setSeconds(remaining);
      if (!remaining) {
        token.current = undefined;
        setExpires(0);
      }
    }, 1000);
    return () => clearInterval(timer);
  }, [expires]);

  async function issue() {
    const deadline = Date.now() + 299000;
    setIssuing(true);
    try {
      const existing = pending?.targetKind === target.targetKind && pending.targetId === target.targetId
        && pending.targetVersion === target.targetVersion ? pending : undefined;
      if (!canManage) {
        await directorApi(projectId).requestOverride(target);
        setRequested(true);
        return;
      }
      const request = { ...target, decisionId: existing?.decisionId, decisionVersion: existing?.decisionVersion };
      if (!impact) {
        setImpact(await directorApi(projectId).preview(request));
        return;
      }
      const { overrideGrantId: grant } = await directorApi(projectId).confirm(request, impact.previewDigest);
      setImpact(undefined);
      if (mounted.current && deadline > Date.now()) {
        token.current = grant;
        setExpires(deadline);
        setSeconds(Math.ceil((deadline - Date.now()) / 1000));
      }
    } catch (error) {
      setImpact(undefined);
      toastApiError(error, "签发失败，请刷新后重试");
    } finally {
      setIssuing(false);
    }
  }

  const video = useRef<HTMLVideoElement>(null);
  const origin = useRef<Point | null>(null);
  const [time, setTime] = useState<number>();
  const [box, setBox] = useState<Box | null>(null);
  const [defect, setDefect] = useState<Defect>("IDENTITY_BLEED");
  const [frame, setFrame] = useState<{ width: number; height: number }>();
  const [ready, setReady] = useState(false);
  const active = time !== undefined;

  function draw(event: PointerEvent<HTMLCanvasElement>) {
    if (!origin.current) {
      return;
    }
    const canvas = event.currentTarget;
    const bounds = normalizedBox(origin.current, point(event));
    const context = canvas.getContext("2d");
    context?.clearRect(0, 0, canvas.width, canvas.height);
    if (bounds && context) {
      context.strokeStyle = "#ff3434";
      context.lineWidth = 3;
      context.strokeRect(bounds[0] * canvas.width, bounds[1] * canvas.height,
        bounds[2] * canvas.width, bounds[3] * canvas.height);
    }
    setBox(bounds);
  }

  return (
    <div className="flex min-w-0 flex-col gap-3">
      {impact && <section className="flex flex-col gap-2 break-all rounded-lg border border-border/20 bg-background/70 p-3 text-sm">
        <strong>最小重拍集 · {impact.affectedShots.map(row => "#" + row.shotId).join("、") || "无"}</strong>
        <p>失效签名 · {impact.invalidatedSignatures.join("、") || "无"}</p>
        <p>增量 {impact.incrementalUnits} 点 · 预计交付 {impact.projectedCompletionAt ?? "—"}</p>
        <p>依赖摘要 {impact.dependencyDigest}</p>
        <p>试算摘要 {impact.previewDigest}</p>
      </section>}
      <div className="grid min-w-0 gap-3 md:grid-cols-2">
        <figure className="flex min-w-0 flex-col gap-2">
          <figcaption className="text-sm">原片 · 镜头 #{shot.shotId}</figcaption>
          <div className="relative">
            <ManagedVideo
              ref={video}
              controls={!active}
              playsInline
              className="block w-full rounded-lg"
              src={`media://${shot.mediaId}`}
              onLoadedMetadata={(event) => {
                setFrame({ width: event.currentTarget.videoWidth, height: event.currentTarget.videoHeight });
                event.currentTarget.currentTime = preview.defectWindowStartMs / 1000;
              }}
              onSeeking={() => setReady(false)}
              onSeeked={() => setReady(true)}
              onLoadedData={() => setReady(true)}
            />
            {active && frame && (
              <canvas
                aria-label="在原片上拖动框选问题区域"
                width={frame.width}
                height={frame.height}
                className="absolute inset-0 size-full touch-none cursor-crosshair"
                onPointerDown={(event) => {
                  event.currentTarget.setPointerCapture(event.pointerId);
                  origin.current = point(event);
                  draw(event);
                }}
                onPointerMove={draw}
                onPointerUp={(event) => {
                  draw(event);
                  origin.current = null;
                }}
                onPointerCancel={() => {
                  origin.current = null;
                  setBox(null);
                }}
              />
            )}
          </div>
        </figure>
        <figure className="flex min-w-0 flex-col gap-2">
          <figcaption className="text-sm">{strategyLabels[preview.zeroCostStrategy]} · {preview.paidCreditCost} 积分</figcaption>
          <ManagedVideo controls playsInline src={`media://${preview.previewMediaId}`} className="w-full rounded-lg" />
        </figure>
      </div>
      {preview.linkedAnnotationId ? (
        <p role="status" className="text-sm">
          批注 #{preview.linkedAnnotationId} · {preview.compiledL15PlanId
            ? `L1.5 计划 #${preview.compiledL15PlanId}` : `动效层 #${preview.compiledMangaFxId}`}
        </p>
      ) : preview.humanDecision === "PENDING" && (
        <div className="flex flex-wrap items-center gap-2">
          {locked && (
            <div className="flex w-full flex-wrap items-center gap-2 rounded-lg border border-border/20 bg-muted p-3 text-sm">
              {targets.map(t => <span key={t.targetKind}>{t.targetKind} #{t.targetId} · v{t.targetVersion}</span>)}
              <span>已锁稿 · 画框微创 · 单次有效</span>
              {targets.length > 1 ? <span>存在多层锁稿，请先在工具与诊断中处理关联锁稿。</span>
                : !canManage && !disabled && !requested && !pending ?
                  <Button variant="outline" disabled={issuing} onClick={issue}>申请单次覆写令</Button>
                : !canManage ? <span>请由管理员或总导演签发并提交。</span>
                : seconds > 0 ? <span role="timer">剩余 {seconds} 秒</span>
                : <Button variant="outline" disabled={issuing || disabled} onClick={issue}>
                  {issuing ? "处理中…" : impact ? "确认单次破锁" : "试算破锁影响"}
                </Button>}
            </div>
          )}
          <Button
            variant="outline"
            disabled={disabled || blocked || !ready}
            onClick={() => {
              const player = video.current;
              if (!player) {
                return;
              }
              player.pause();
              setBox(null);
              setTime(active ? undefined : Math.min(shot.durationMs - 1, Math.floor(player.currentTime * 1000)));
            }}
          >
            <Pencil />{active ? "退出画框" : "暂停画框"}
          </Button>
          {active && (
            <>
              <span className="text-sm tabular-nums">{time} ms</span>
              <div className="min-w-0">
                <StudioPicker
                  value={defect}
                  items={(Object.keys(defectLabels) as Defect[]).map((value) => ({ value, label: defectLabels[value] }))}
                  onChange={setDefect}
                  label="问题类型"
                />
              </div>
            </>
          )}
          {(active || locked) && (
            <Button
              variant="outline"
              disabled={disabled || blocked || !box}
              onClick={() => {
                if (!active || !box || (locked && (!token.current || expires <= Date.now()))) {
                  return;
                }
                const once = token.current;
                token.current = undefined;
                setSeconds(0);
                setExpires(0);
                compile(time, box, defect, once);
              }}
            >
              生成处方
            </Button>
          )}
          {active && !box && <span className="text-sm text-muted-foreground">在原片上拖动框选问题区域</span>}
        </div>
      )}
    </div>
  );
}

export function AttentionTriageCanvasRedlinePanel({ projectId, onDecision, episodeId, target, linkedShot, onDraft, overview }: {
  episodeId?: number;
  overview?: Overview;
  target?: DecisionLink;
  linkedShot?: number;
  onDraft?: (annotation: number) => void;
  projectId: number; onDecision: () => Promise<void>;
}) {
  const { data, episode, busy, run, reload, status } = useStudioOverview(projectId, true, episodeId, overview);
  const [selected, setSelected] = useState<number>();
  const [authorize, setAuthorize] = useState(false);
  const triage = data?.triage;
  const linked = triage?.previews.find(p => p.shotId === linkedShot ||
    data?.redlineProtection?.targetsByShot[p.shotId]?.some(t => t.targetKind === target?.targetKind &&
      t.targetId === target?.targetId && t.targetVersion === target?.targetVersion));
  const red = triage?.previews.find((p) => p.id === selected) ?? linked ?? triage?.previews[0];
  const linkedId = linked?.id;
  const focus = useRef<HTMLElement>(null);
  useEffect(() => {
    if (linkedId) {
      focus.current?.focus();
    }
  }, [linkedId]);
  const original = triage?.shots.find((s) => s.shotId === red?.shotId);
  const locked = Boolean(red && data && redlineLocked(data.redlineProtection, red.shotId));
  const targets = red ? data?.redlineProtection?.targetsByShot[red.shotId] ?? [] : [];
  const greens = triage?.shots.filter((shot) => shot.color === "GREEN").length;
  const amber = triage?.shots.filter((shot) => shot.color === "AMBER") ?? [];

  function decide(decision: Decision, previewId?: number) {
    if (!triage) {
      return;
    }
    setAuthorize(false);
    void run(async () => {
      await api.decide(projectId, { episodeId: triage.episodeId, revision: triage.revision, decision, previewId });
      await onDecision();
    }, "审片决定已保存");
  }

  if (!data) {
    return status;
  }
  if (!episode) {
    return <p className="text-sm text-muted-foreground">还没有分集，请先创建分镜。</p>;
  }
  return (
    <section className="flex min-w-0 flex-col gap-4 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
      <div className="flex flex-wrap items-center gap-2">
        <h2 className="mr-auto font-semibold">三色审片</h2>
        {!episodeId && <div className="min-w-0 max-w-full">
          <StudioPicker
            label="选择分集"
            disabled={busy}
            value={episode}
            items={data.episodes.map((e) => ({ value: e.id, label: `第 ${e.number} 集 · ${e.title}` }))}
            onChange={reload}
          />
        </div>}
        <Button
          variant={triage ? "outline" : "default"}
          disabled={busy || !data.canEdit || data.redlineProtection?.episodeLocked}
          onClick={() => run(async () => {
            await api.build(projectId, episode);
            await onDecision();
          }, "审片已生成")}
        >
          {busy ? "处理中…" : triage ? "重新生成" : "生成审片"}
        </Button>
      </div>
      {!red && data.redlineProtection?.episodeLocked && (
        <p role="status" className="text-sm text-muted-foreground">当前分集已锁稿，请先在监督决策台解锁后再生成审片。</p>
      )}
      {triage && (
        <>
          <div className="flex flex-wrap items-center gap-3 text-sm">
            <span>共 {triage.shots.length} 镜</span>
            <Badge variant="secondary"><Check className="text-emerald-600 dark:text-emerald-400" />绿灯 {greens}</Badge>
            <Badge variant="outline"><Clapperboard className="text-amber-600 dark:text-amber-400" />黄灯 {amber.length}</Badge>
            <Badge variant="destructive"><CircleAlert />红灯 {triage.previews.length}</Badge>
          </div>
          {red && original && (
            <section ref={focus} tabIndex={-1} data-selected={red.id === linkedId}
              className="flex min-w-0 flex-col gap-3 rounded-lg border border-border/20 bg-background/70 p-3 focus-visible:ring-2 focus-visible:ring-ring data-[selected=true]:border-primary">
              <div className="flex flex-wrap items-center gap-2">
                <h3 className="font-medium text-destructive">红灯 · 预修对比</h3>
                <div className="min-w-0">
                  <StudioPicker
                    label="问题镜头"
                    disabled={busy}
                    value={red.id}
                    onChange={setSelected}
                    items={triage.previews.map((p) => ({ value: p.id, label: `#${p.shotId} · ${decisionLabels[p.humanDecision]}` }))}
                  />
                </div>
                <span className="text-sm text-muted-foreground">
                  {red.defectWindowStartMs}–{red.defectWindowEndMs} ms · {original.reasons.join("、")}
                </span>
              </div>
              {!locked && red.defectWindowStartMs === 0 && red.defectWindowEndMs === original.durationMs && (
                <p className="text-sm text-muted-foreground">尚未定位局部瑕疵，当前展示整镜。请暂停原片，在首帧之后画框指定返修切点。</p>
              )}
              <RedlinePlayer
                key={`${red.id}-${triage.revision}-${JSON.stringify(targets)}-${data.canManage}`}
                projectId={projectId}
                canManage={data.canManage}
                targets={targets}
                pending={linkedId === red.id ? target : undefined}
                shot={original}
                preview={red}
                disabled={busy || !data.canEdit}
                locked={locked}
                compile={(frameTimeMs, box, defect, token) => run(
                  async () => {
                    await api.compile(projectId, { episodeId: episode, previewId: red.id, frameTimeMs, box, defect }, token);
                    await onDecision();
                  },
                  "画框处方已生成",
                )}
              />
              {red.linkedAnnotationId && onDraft && data.canEdit && <Button variant="outline"
                onClick={() => onDraft(red.linkedAnnotationId!)}>草拟为规则</Button>}
              {red.humanDecision === "PENDING" && data.canManage && (
                <div className="flex flex-wrap gap-2">
                  <Button disabled={busy || locked} onClick={() => decide("ADOPT_ZERO_COST_PREVIEW", red.id)}>采纳预修并替换原片</Button>
                  <Button variant="outline" disabled={busy || locked || (!red.compiledL15PlanId && red.defectWindowStartMs === 0)} onClick={() => setAuthorize(true)}>授权付费 L1.5</Button>
                  <Button variant="ghost" disabled={busy || locked} onClick={() => decide("DISMISS", red.id)}>忽略</Button>
                </div>
              )}
              <Dialog open={authorize} onOpenChange={setAuthorize}>
                <DialogContent>
                  <DialogHeader>
                    <DialogTitle>授权镜头 #{red.shotId} 付费返修</DialogTitle>
                    <DialogDescription>本次确认仅授权 L1.5 计划。执行生成时将按所选模型消耗积分。</DialogDescription>
                  </DialogHeader>
                  <DialogFooter>
                    <Button variant="outline" onClick={() => setAuthorize(false)}>取消</Button>
                    <Button disabled={busy || locked || !data.canManage} onClick={() => decide("AUTHORIZE_PAID_L15", red.id)}>确认授权</Button>
                  </DialogFooter>
                </DialogContent>
              </Dialog>
            </section>
          )}
          {triage.amberHighlightReelMediaId && (
            <section className="flex flex-col gap-2">
              <h3 className="font-medium text-amber-700 dark:text-amber-400">
                黄灯 · 接缝与主戏精华带 · {Number(triage.amberReelDurationMs) / 1000} 秒
              </h3>
              <ManagedVideo controls playsInline preload="metadata" src={`media://${triage.amberHighlightReelMediaId}`} className="mx-auto w-full max-w-3xl rounded-lg" />
              <details className="text-sm text-muted-foreground">
                <summary className="cursor-pointer">查看复核原因</summary>
                {amber.map((shot) => <p key={shot.shotId}>#{shot.shotId} · {shot.reasons.join("、")}</p>)}
              </details>
            </section>
          )}
          {triage.greenContactStripMediaId && (
            <section className="flex flex-col gap-2">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <h3 className="font-medium text-emerald-700 dark:text-emerald-400">绿灯 · 首中尾三帧胶片墙</h3>
                <Button
                  variant="outline"
                  disabled={busy || !data.canManage || data.redlineProtection?.episodeLocked || triage.greenBatchSignedOff}
                  onClick={() => decide("SIGN_OFF_GREEN")}
                >
                  <ShieldCheck />{triage.greenBatchSignedOff ? "已签收锁定" : `签收并锁定 ${greens} 镜`}
                </Button>
              </div>
              <SafeImage alt="绿灯镜头首帧、中帧与尾帧" src={`media://${triage.greenContactStripMediaId}`} className="mx-auto w-full max-w-5xl rounded-lg" />
            </section>
          )}
          {!data.canManage && <p className="text-sm text-muted-foreground">请由项目管理员确认审片决定。</p>}
        </>
      )}
    </section>
  );
}
