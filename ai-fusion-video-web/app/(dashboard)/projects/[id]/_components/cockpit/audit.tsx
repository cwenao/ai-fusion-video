import { useRef, useState } from "react";
import { toast } from "sonner";
import { ManagedVideo } from "@/components/media/managed-video";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import type { Action, Audit, CockpitApi, Episode, EpisodeAudit } from "@/lib/api/season-cockpit";
import { actions, downloadJson, field, heading, hint, useTask } from "./shared";
import { reviewLabel } from "./pulse";

function minutes(ms: number | null) {
  return ms == null ? "—" : (ms / 60000).toFixed(2);
}
function Review({ api, row, refresh }: { api: CockpitApi; row: EpisodeAudit; refresh: () => void }) {
  const { run, busy, errorNode } = useTask();
  const player = useRef<HTMLVideoElement>(null);
  const [ready, setReady] = useState(false);
  const [started, setStarted] = useState(false);
  const [finished, setFinished] = useState(false);
  const [playing, setPlaying] = useState(false);
  const { review: r } = row;
  const pending = r.status === "PENDING" && r.qcPassed && !!r.digest && !!r.jobId;
  async function play() {
    const video = player.current!;
    video.playbackRate = 1;
    await video.play();
  }
  function send(action: Action) {
    void run(async () => {
      await api.event(row, action);
      refresh();
      if (action === "BLIND_START") {
        setStarted(true);
        setFinished(false);
        player.current!.currentTime = 0;
        await play();
      } else if (action === "BLIND_ABORT" || action === "BLIND_SIGN") {
        player.current?.pause();
        setStarted(false);
        setFinished(false);
        toast.success(action === "BLIND_ABORT" ? "已放弃盲审，审看占用已释放" : "已签署盲审");
      } else {
        toast.success(action === "ACTIVE_START" ? "已开始计时" : "已停止计时");
      }
    });
  }
  return (
    <div className="flex min-w-0 flex-col gap-3">
      <div className={actions}>
        <Button variant="outline" disabled={busy} onClick={() => send("ACTIVE_START")}>
          开始计时
        </Button>
        <Button variant="outline" disabled={busy} onClick={() => send("ACTIVE_STOP")}>
          停止计时
        </Button>
      </div>
      <p className="break-all text-sm">
        {reviewLabel(row)} · {r.durationMs == null ? "—" : r.durationMs / 1000 + " 秒"} · {r.digest ?? "—"}
      </p>
      {r.mediaId && (
        <ManagedVideo
          ref={player}
          playsInline
          controls={false}
          onCanPlay={() => setReady(true)}
          onError={() => setReady(false)}
          disablePictureInPicture
          className="max-h-96 w-full rounded-lg bg-muted"
          src={"media://" + r.mediaId}
          onRateChange={(e) => {
            if (e.currentTarget.playbackRate !== 1) {
              e.currentTarget.pause();
              e.currentTarget.playbackRate = 1;
              setStarted(false);
              setFinished(false);
            }
          }}
          onSeeking={(e) => {
            if (e.currentTarget.currentTime > 0) {
              e.currentTarget.pause();
              setStarted(false);
              setFinished(false);
            }
          }}
          onPlay={() => setPlaying(true)}
          onPause={() => setPlaying(false)}
          onEnded={() => setFinished(started)}
        />
      )}
      <div className={actions}>
        <Button
          disabled={busy || !pending || !r.mediaId || !ready || started}
          onClick={() => send("BLIND_START")}
        >
          原速盲审 · 1.0×
        </Button>
        {started && !finished && (
          <Button
            variant="outline"
            disabled={busy}
            onClick={() => {
              if (playing) {
                player.current?.pause();
              } else {
                void run(play);
              }
            }}
          >
            {playing ? "暂停" : "继续"}
          </Button>
        )}
        <Button variant="outline" disabled={busy || !pending || !finished} onClick={() => send("BLIND_SIGN")}>
          签署盲审
        </Button>
        <Button variant="destructive-ghost" disabled={busy || !pending} onClick={() => send("BLIND_ABORT")}>
          放弃盲审
        </Button>
      </div>
      {errorNode}
    </div>
  );
}

export function AuditPanel({
  audit,
  episodes,
  api,
  refresh,
}: {
  audit: Audit;
  episodes: Episode[];
  api: CockpitApi;
  refresh: () => void;
}) {
  const [episode, setEpisode] = useState<number>();
  const current = audit.episodes.find((r) => r.episodeId === episode) ?? audit.episodes[0];
  const t = audit.timing;
  return (
    <>
      <div className={actions}>
        <h2 className={heading}>导演计时与原速盲审</h2>
        <Button className="ml-auto" variant="outline" onClick={() => downloadJson("season-audit", audit)}>
          下载审计 JSON
        </Button>
      </div>
      <div className="flex flex-wrap gap-4 text-sm tabular-nums">
        <span className={t.activeWithinLimit ? "" : "text-destructive"}>
          全季活跃 {minutes(t.activeMs)} / 300 分钟
        </span>
        <span className={t.wallWithinLimit ? "" : "text-destructive"}>
          总历时 {minutes(t.wallClockMs)} / 480 分钟
        </span>
        <span className={audit.mcpWithinLimit ? "" : "text-destructive"}>
          外部 MCP {audit.externalMcpCalls} / 80 次
        </span>
        <span className={audit.allTenReviewed ? "" : "text-destructive"}>
          盲审通过 {audit.reviewed} / 10 集
        </span>
      </div>
      <div className="grid min-w-0 gap-4 lg:grid-cols-[minmax(18rem,1fr)_2fr]">
        <ul>
          {audit.episodes.map((row) => {
            const ep = episodes.find((e) => e.episodeId === row.episodeId);
            return (
              <li key={row.episodeId}>
                <button
                  type="button"
                  aria-pressed={row === current}
                  className="flex w-full flex-wrap items-center justify-between gap-2 rounded-xl p-2 text-sm hover:bg-muted focus-visible:ring-2 focus-visible:ring-ring aria-pressed:bg-muted aria-pressed:font-semibold"
                  onClick={() => setEpisode(row.episodeId)}
                >
                  <span>
                    {ep ? "第 " + ep.episodeNumber + " 集" : "#" + row.episodeId} · {reviewLabel(row)}
                  </span>
                  <span className={row.timing.activeWithinLimit ? hint : "text-destructive"}>
                    {minutes(row.timing.activeMs)} / 30 分钟
                  </span>
                </button>
              </li>
            );
          })}
        </ul>
        {current ? (
          <Review
            api={api}
            row={current}
            refresh={refresh}
            key={current.episodeId + "-" + current.review.digest}
          />
        ) : (
          <p className={hint}>暂无分集审计记录。</p>
        )}
      </div>
    </>
  );
}

export function EvidenceExport({ api }: { api: CockpitApi }) {
  const { busy, run, errorNode } = useTask();
  return (
    <form
      className="flex min-w-0 flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        const data = new FormData(event.currentTarget);
        void run(async () => {
          const ticket = {
            deliverySnapshotId: Number(data.get("id")),
            snapshotDigest: String(data.get("digest")).trim(),
          };
          const evidence = await api.exportEvidence({ callback: String(data.get("callback")), ticket });
          downloadJson("orca-evidence-v1-" + ticket.deliverySnapshotId, evidence);
        });
      }}
    >
      <h2 className={heading}>Orca 回签取证 · v1</h2>
      <label className={field}>
        已验签回调原文
        <Textarea name="callback" required disabled={busy} />
      </label>
      <div className="grid gap-4 md:grid-cols-2">
        <label className={field}>
          交付快照编号
          <Input type="number" name="id" required min={1} disabled={busy} />
        </label>
        <label className={field}>
          快照摘要
          <Input name="digest" required disabled={busy} />
        </label>
      </div>
      <Button className="self-start" type="submit" disabled={busy}>
        下载只读证据
      </Button>
      {errorNode}
    </form>
  );
}
