import { useRef, useState, type PointerEvent } from "react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { ManagedVideo } from "@/components/media/managed-video";
import type { CockpitApi, Target } from "@/lib/api/season-cockpit";
import type { Triage, Box, Defect, RedPreview } from "@/lib/api/supervision-phase5b";
import { normalizedBox, defectLabels, type Point } from "@/lib/supervision-phase5b-helpers";
import { Modal, Picker, actions, useTask, field, hint } from "./shared";

function point(e: PointerEvent<HTMLCanvasElement>) {
  const { top, left, width, height } = e.currentTarget.getBoundingClientRect();
  return { x: (e.clientX - left) / width, y: (e.clientY - top) / height };
}
export function targetedPreview(triage: Triage, target: Target) {
  const shot = triage.shots.find((s) => s.shotId === target.shotId);
  if (triage.episodeId !== target.episodeId || !shot || shot.version !== target.version) {
    throw new Error("镜头已变化，请刷新后重新选择。");
  }
  const red = triage.previews.find((p) => p.shotId === shot.shotId && p.humanDecision === "PENDING");
  if (!red) {
    throw new Error("本镜头没有可画框的红色预览，请核对质检与审片结果。");
  }
  return { triage, shot, red };
}

export function Repair({
  api,
  target,
  close,
  refresh,
}: {
  api: CockpitApi;
  target: Target;
  close: () => void;
  refresh: () => void;
}) {
  const [view, setView] = useState<ReturnType<typeof targetedPreview>>();
  const [compiled, setCompiled] = useState<RedPreview>();
  const [ready, setReady] = useState(false);
  const [frame, setFrame] = useState<number>();
  const [box, setBox] = useState<Box | null>(null);
  const [defect, setDefect] = useState<Defect>("IDENTITY_BLEED");
  const [authorized, setAuthorized] = useState(false);
  const video = useRef<HTMLVideoElement>(null);
  const origin = useRef<Point | null>(null);
  const { busy, run, errorNode } = useTask();
  const red = compiled ?? view?.red;
  function drag(e: PointerEvent<HTMLCanvasElement>) {
    if (origin.current) {
      setBox(normalizedBox(origin.current, point(e)));
    }
  }
  return (
    <Modal
      title={`画框返修 · 镜头 #${target.shotId}`}
      description={`分集 #${target.episodeId} · 版本 ${target.version ?? "—"} · 重新生成会替换本集审片单`}
      busy={busy}
      close={close}
    >
      {!view && (
        <Button
          disabled={busy}
          onClick={() =>
            run(async () => {
              setView(targetedPreview(await api.preview(target.episodeId), target));
            })
          }
        >
          {busy ? "正在生成…" : "生成审片预览"}
        </Button>
      )}
      {view && red && (
        <>
          <div className="grid gap-4 md:grid-cols-2">
            <div className={field}>
              原片 · 定位问题帧
              <div className="relative">
                <ManagedVideo
                  ref={video}
                  className="block w-full rounded-lg"
                  playsInline
                  controls={frame === undefined}
                  src={"media://" + view.shot.mediaId}
                  onLoadedMetadata={(e) => {
                    e.currentTarget.currentTime = red.defectWindowStartMs / 1000;
                  }}
                  onLoadedData={() => setReady(true)}
                  onSeeking={() => setReady(false)}
                  onSeeked={() => setReady(true)}
                />
                {frame !== undefined && (
                  <canvas
                    aria-label="拖动画框"
                    className="absolute inset-0 size-full touch-none cursor-crosshair"
                    onPointerDown={(e) => {
                      e.currentTarget.setPointerCapture(e.pointerId);
                      origin.current = point(e);
                      setBox(null);
                    }}
                    onPointerMove={drag}
                    onPointerUp={(e) => {
                      drag(e);
                      origin.current = null;
                    }}
                    onPointerCancel={() => {
                      origin.current = null;
                      setBox(null);
                    }}
                  />
                )}
                {box && (
                  <span
                    className="pointer-events-none absolute border-2 border-destructive bg-destructive/10"
                    style={{
                      left: box[0] * 100 + "%",
                      top: box[1] * 100 + "%",
                      width: box[2] * 100 + "%",
                      height: box[3] * 100 + "%",
                    }}
                  />
                )}
              </div>
            </div>
            <div className={field}>
              预修效果 · {red.paidCreditCost} 积分
              <ManagedVideo
                className="w-full rounded-lg"
                controls
                playsInline
                src={"media://" + red.previewMediaId}
              />
            </div>
          </div>
          {!red.linkedAnnotationId ? (
            <>
              <div className={actions}>
                <Button
                  variant="outline"
                  disabled={busy || !ready}
                  onClick={() => {
                    const player = video.current!;
                    player.pause();
                    setFrame(frame === undefined ? Math.round(player.currentTime * 1000) : undefined);
                    setBox(null);
                  }}
                >
                  {frame === undefined ? "暂停并画框" : "重新定位"}
                </Button>
                {frame !== undefined && <span className={hint}>第 {frame} 毫秒 · 在原片上拖动框选</span>}
              </div>
              <Picker
                title="缺陷类型"
                value={defect}
                change={(value) => setDefect(value as Defect)}
                items={Object.entries(defectLabels).map(([value, label]) => ({ value, label }))}
              />
              <Button
                disabled={busy || !box || frame === undefined}
                onClick={() =>
                  run(async () => {
                    const result = await api.redline(target.episodeId, red.id, frame!, box!, defect);
                    if (
                      result.id !== red.id ||
                      result.shotId !== target.shotId ||
                      !result.linkedAnnotationId
                    ) {
                      throw new Error("处方与所选预览不符，请重新检查镜头。");
                    }
                    setCompiled(result);
                    setFrame(undefined);
                  })
                }
              >
                提交画框处方
              </Button>
            </>
          ) : (
            <>
              <p>
                批注 #{red.linkedAnnotationId} · 计划 {red.compiledL15PlanId ?? "—"}
              </p>
              <label className={actions}>
                <input
                  type="checkbox"
                  checked={authorized}
                  disabled={busy}
                  onChange={(e) => setAuthorized(e.target.checked)}
                />
                确认授权本次 L1.5 付费返修，可能产生云端费用
              </label>
              <Button
                disabled={busy || !authorized}
                onClick={() =>
                  run(async () => {
                    await api.submit(view.triage, red.id);
                    toast.success("已提交返修，请等待复验");
                    refresh();
                    close();
                  })
                }
              >
                授权并派发返修
              </Button>
            </>
          )}
        </>
      )}
      {errorNode}
    </Modal>
  );
}
