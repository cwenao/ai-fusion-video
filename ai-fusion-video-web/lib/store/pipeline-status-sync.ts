import {
  getPipelineStatus,
  type PipelineRunStatusResponse,
  type RunningPipelineRun,
} from "@/lib/api/ai-pipeline";
import type { PipelineTask } from "./pipeline-types";

/** 运行列表也包含助手会话。只补入任务面板缺少的运行，保留已有任务的事件游标。 */
export function collectMissingPipelineTasks(tasks: PipelineTask[], runs: RunningPipelineRun[]): PipelineTask[] {
  const knownRuns = new Set(tasks.map((task) => task.state.runId));
  const activeConversations = new Set(
    tasks.filter((task) => task.status === "running").map((task) => task.state.conversationId)
  );
  const added: PipelineTask[] = [];
  for (const run of runs) {
    if (
      run.category === "assistant"
      || knownRuns.has(run.runId)
      || activeConversations.has(run.conversationId)
    ) {
      continue;
    }
    knownRuns.add(run.runId);
    activeConversations.add(run.conversationId);
    added.push({
      id: `reconnect-${run.runId}`,
      label: run.title || "AI 任务",
      projectId: run.projectId,
      status: "running",
      state: {
        status: "running",
        reasoningText: "",
        timeline: [],
        runId: run.runId,
        lastSequence: 0,
        conversationId: run.conversationId,
        contentLoaded: false,
        contentLoading: false,
        reconnectOnSelect: true,
        runStatus: run.status,
        cancelRequested: run.status === "CANCEL_REQUESTED",
      },
      createdAt: new Date(run.startedAt).getTime(),
      cancellable: true,
      continuable: true,
    });
  }
  return added;
}

export interface PipelineStatusSyncTarget {
  taskId: string;
  runId: string;
}

interface PipelineStatusSyncOptions {
  intervalMs: number;
  listTargets: () => PipelineStatusSyncTarget[];
  applyStatus: (
    target: PipelineStatusSyncTarget,
    status: PipelineRunStatusResponse,
  ) => void;
  reportError: (target: PipelineStatusSyncTarget, error: unknown) => void;
}

/** 查询持久化运行状态，允许事件回放同时进行。 */
export class PipelineStatusSynchronizer {
  private timer: ReturnType<typeof setTimeout> | null = null;
  private polling = false;

  constructor(private readonly options: PipelineStatusSyncOptions) {}

  schedule(delayMs = this.options.intervalMs): void {
    if (this.polling || this.options.listTargets().length === 0) {
      return;
    }
    if (this.timer) {
      if (delayMs > 0) return;
      clearTimeout(this.timer);
    }
    this.timer = setTimeout(() => {
      this.timer = null;
      void this.poll();
    }, delayMs);
  }

  stop(): void {
    if (this.timer) {
      clearTimeout(this.timer);
      this.timer = null;
    }
  }

  private async poll(): Promise<void> {
    if (this.polling) return;
    this.polling = true;
    const targets = this.options.listTargets();
    try {
      await Promise.all(targets.map(async (target) => {
        try {
          const status = await getPipelineStatus({ runId: target.runId });
          if (status.runId !== target.runId) {
            throw new Error("Pipeline status returned a different runId");
          }
          this.options.applyStatus(target, status);
        } catch (error) {
          this.options.reportError(target, error);
        }
      }));
    } finally {
      this.polling = false;
      this.schedule();
    }
  }
}
