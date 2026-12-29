"use client";

import { useCallback, useEffect, useRef, useState, type ReactNode } from "react";
import { useSearchParams } from "next/navigation";
import { Activity, Clapperboard, Inbox, RefreshCw, SlidersHorizontal } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Sheet, SheetContent, SheetDescription, SheetHeader, SheetTitle } from "@/components/ui/sheet";
import { SUPERVISION_GROUPS, type SupervisionGroupKey, type SupervisionTabKey } from "@/lib/supervision-navigation";
import { directorApi, type Snapshot } from "@/lib/api/supervision-director";
import { initialTask, tasks, type Task } from "@/lib/supervision-director";
import { toastApiError } from "@/lib/api/toast-api-error";
import { useProject } from "../../project-context";
import { useSupervisionEventStream } from "./use-supervision-event-stream";
import { Decisions, ProgressPanel } from "./director-panels";
import { ChargeReconciliationPanel } from "./charge-reconciliation-panel";
import { ReviewPanel } from "./director-review";
import { AttentionTriageCanvasRedlinePanel } from "./AttentionTriageCanvasRedlinePanel";
import { PolicyCalibration } from "./policy-calibration";

interface Props {
  projectId: number;
  activeTab: SupervisionTabKey;
  activeGroup: SupervisionGroupKey;
  onSelectTab: (tab: SupervisionTabKey) => void;
  onSelectGroup: (group: SupervisionGroupKey) => void;
  loadTools: () => Promise<void>;
  children: ReactNode;
}

function Tools({ projectId, activeTab, activeGroup, onSelectTab, onSelectGroup, loadTools, children, data, reload, draft }: Props & {
  data?: Snapshot;
  reload: () => Promise<void>;
  draft: (id: number) => void;
}) {
  const [open, setOpen] = useState(false);
  const [policy, setPolicy] = useState(false);
  function toggle(value: boolean) {
    setOpen(value);
  }
  useEffect(() => {
    if (open && !policy) {
      void loadTools();
    }
  }, [open, policy, loadTools]);
  return (
    <Sheet open={open} onOpenChange={toggle}>
      <Button variant="outline" onClick={() => toggle(true)} aria-expanded={open}>
        <SlidersHorizontal />工具与诊断
      </Button>
      <SheetContent className="overflow-y-auto data-[side=right]:w-full data-[side=right]:sm:max-w-6xl">
        <SheetHeader>
          <SheetTitle>工具与诊断</SheetTitle>
          <SheetDescription>Agent 运行态深潜检查器 · 按工序查看配置和执行记录</SheetDescription>
        </SheetHeader>
        <div className="grid min-w-0 gap-4 p-4 lg:grid-cols-[14rem_minmax(0,1fr)]">
          <nav aria-label="工具目录" className="flex min-w-0 flex-col gap-2">
            <Button variant={policy ? "secondary" : "outline"} aria-pressed={policy} onClick={() => setPolicy(true)}>
              模型策略与盲标校准
            </Button>
            {SUPERVISION_GROUPS.map(group => (
              <details key={group.key} open={activeGroup === group.key}>
                <summary className="cursor-pointer rounded-lg p-2 text-sm font-semibold focus-visible:ring-2 focus-visible:ring-ring">
                  {group.label}
                </summary>
                <div className="flex flex-col gap-2 p-1">
                  {group.tabs.map(tab => (
                    <Button key={tab.key} className="w-full justify-start"
                      variant={!policy && tab.key === activeTab ? "secondary" : "ghost"}
                      aria-pressed={!policy && tab.key === activeTab}
                      onClick={() => {
                        setPolicy(false);
                        onSelectGroup(group.key);
                        onSelectTab(tab.key);
                      }}>
                      {tab.label}
                    </Button>
                  ))}
                </div>
              </details>
            ))}
          </nav>
          <div className="flex min-w-0 flex-col gap-4 p-1">
            {policy ? <PolicyCalibration projectId={projectId} /> : activeTab === "phase5b-attention-triage"
              ? data && <AttentionTriageCanvasRedlinePanel projectId={projectId} overview={data.overview}
                episodeId={data.episode} onDecision={reload} onDraft={id => {
                  setOpen(false);
                  draft(id);
                }} /> : children}
          </div>
        </div>
      </SheetContent>
    </Sheet>
  );
}

const icons = { progress: Activity, decide: Inbox, review: Clapperboard };

export function ShowrunnerTriModeShell(props: Props) {
  const { projectId } = props;
  const { project } = useProject();
  const search = useSearchParams();
  const query = new URLSearchParams(search.toString());
  const episode = Number(query.get("episodeId")) || undefined;
  const runId = Number(query.get("runId")) || undefined;
  const [data, setData] = useState<Snapshot>();
  const [landing, setLanding] = useState<Task>();
  const [failed, setFailed] = useState(false);
  const [busy, setBusy] = useState(false);
  const route = search.toString();
  const resolved = useRef<{ route: string; episode?: number } | null>(null);
  const queue = useRef(Promise.resolve());
  const reload = useCallback(() => {
    const next = queue.current.then(async () => {
      try {
        const previous = resolved.current;
        const selected = previous?.route === route ? previous.episode : episode;
        const location = new URLSearchParams(route);
        const locate = location.get("task") === "review" || !route ? location : undefined;
        const snapshot = await directorApi(projectId).snapshot(selected, runId, locate);
        resolved.current = { route, episode: snapshot.episode };
        setLanding(current => current ?? initialTask(snapshot, new URLSearchParams()));
        setData(snapshot);
        setFailed(false);
      } catch (error) {
        setFailed(true);
        throw error;
      }
    });
    queue.current = next.catch(() => setFailed(true));
    return next;
  }, [projectId, episode, runId, route]);
  useEffect(() => {
    void reload().catch(error => toastApiError(error, "导演台读取失败"));
  }, [reload]);
  const stream = useSupervisionEventStream(projectId, reload);
  const task = data ? (query.size ? initialTask(data, query) : landing) : null;
  const highlighted = query.toString();
  const bar = useRef<HTMLElement>(null);
  useEffect(() => {
    const selected = bar.current?.querySelector('[aria-pressed="true"]');
    if (selected && bar.current) {
      bar.current.scrollLeft = selected.getBoundingClientRect().left - bar.current.getBoundingClientRect().left
        + bar.current.scrollLeft + (selected.clientWidth - bar.current.clientWidth) / 2;
    }
  }, [task]);

  function navigate(task: Task, fields: Record<string, string> = {}) {
    const params = new URLSearchParams({ task, ...fields });
    if (data?.episode && !fields.targetId && !params.has("episodeId")) {
      params.set("episodeId", String(data.episode));
    }
    if (runId) {
      params.set("runId", String(runId));
    }
    window.history.pushState(null, "", "?" + params);
  }
  const refresh = () => {
    setBusy(true);
    void reload().catch(error => toastApiError(error, "刷新失败")).finally(() => setBusy(false));
  };
  const loading = !data || (episode && episode !== data.episode) || (runId && runId !== data.progress.runId);
  return (
    <div className="flex min-w-0 flex-col gap-4">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <p className="text-sm text-muted-foreground">{project?.name ?? `项目 #${projectId}`}</p>
          <h1 className="text-2xl font-semibold tracking-tight">总导演台</h1>
        </div>
        <div className="flex gap-2">
          <Button aria-label="刷新导演台" size="icon" variant="outline" disabled={busy} onClick={refresh}>
            <RefreshCw className={busy ? "animate-spin" : ""} />
          </Button>
          <Tools {...props} data={data} reload={reload} draft={id => navigate("review", { annotation: String(id) })} />
        </div>
      </header>
      <nav ref={bar} className="flex min-w-0 gap-2 overflow-x-auto p-1" aria-label="导演任务">
        {(Object.keys(tasks) as Task[]).map(key => {
          const Icon = icons[key];
          return <Button key={key} variant={task === key ? "default" : "ghost"} aria-pressed={key === task}
            onClick={() => navigate(key)}>
            <Icon />{tasks[key]}{key === "decide" && data?.cards.length ? ` · ${data.cards.length}` : ""}
          </Button>;
        })}
      </nav>
      {failed && <p role="alert" className="text-destructive">导演台同步失败，请刷新后再操作。</p>}
      {loading && !failed && <p role="status">正在读取任务…</p>}
      {!loading && data && (
        <>
          {task === "progress" && <ProgressPanel progress={data.progress} stream={stream} />}
          {(task === "decide" || task === "review") && (
            <p className="text-sm text-muted-foreground">内部双签不替代法定广告审查</p>
          )}
          {task === "decide" && <Decisions key={highlighted} projectId={projectId} data={data} query={query}
            navigate={navigate} reload={reload} />}
          {task === "decide" && (
            <ChargeReconciliationPanel key={projectId} projectId={projectId} manage={data.overview.canManage} reload={reload} />
          )}
          {task === "review" && <ReviewPanel key={highlighted} projectId={projectId} data={data} query={query}
            navigate={navigate} reload={reload} />}
        </>
      )}
    </div>
  );
}
