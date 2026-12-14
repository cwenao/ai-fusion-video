"use client";

import { useState } from "react";
import dynamic from "next/dynamic";
import { useRouter } from "next/navigation";
import { BookOpen, Clock, Eye, FileText, Film, RefreshCw } from "lucide-react";
import { toast } from "sonner";
import { ScriptParseAction } from "@/components/script/script-parse-action";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { useCommandRequestKey } from "@/hooks/use-command-request-key";
import { projectApi, type ProjectWorkspaceOverview } from "@/lib/api/project";
import { toastApiError } from "@/lib/api/toast-api-error";
import { usePipelineStore } from "@/lib/store/pipeline-store";
import { cn } from "@/lib/utils";
import { useProject } from "../project-context";
import { ScriptSummary } from "./script-summary";
import { WorkspaceClearAction } from "./workspace-clear-action";
import { formatTime, parsingStatusMap, storyboardStatusMap } from "./workspace-display";

const ScriptImportDialog = dynamic(() =>
  import("@/components/script/script-import-dialog").then((module) => module.ScriptImportDialog),
);

interface Props {
  projectId: number;
  data: ProjectWorkspaceOverview;
  refresh: () => Promise<void>;
  replace: (overview: ProjectWorkspaceOverview) => void;
}

export function ProjectWorkspace({ projectId, data, refresh, replace }: Props) {
  const router = useRouter();
  const { project, refresh: refreshProject } = useProject();
  const { confirm, alert } = useConfirm();
  const [showParseDialog, setShowParseDialog] = useState(false);
  const [initializingWorkspace, setInitializingWorkspace] = useState(false);

  const openScript = () => {
    router.push(`/projects/${projectId}/scripts`);
  };

  // AI 生成分镜：启动 pipeline
  const handleAiStoryboard = (scriptId: number, storyboardId: number) => {
    const { addPipeline, setPanelExpanded, setExpandedTaskId } = usePipelineStore.getState();

    const scriptDisplayTitle = project?.name?.trim() || "未命名项目";

    try {
      const pipelineId = addPipeline({
        label: `AI 生成分镜 - ${scriptDisplayTitle}`,
        projectId,
        request: {
          agentType: "script_to_storyboard",
          toolExecutionMode: "FULL_ACCESS",
          category: "pipeline",
          title: `AI 生成分镜：${scriptDisplayTitle}`,
          projectId,
          context: { scriptId, storyboardId },
        },
      });

      // 打开任务中心大面板并展开该 pipeline
      setPanelExpanded(true);
      setExpandedTaskId(pipelineId);

      // 跳转到分镜页
      router.push(`/projects/${projectId}/storyboards`);
    } catch (err) {
      console.error("生成分镜失败:", err);
      toastApiError(err, "生成分镜失败，请重试");
    }
  };

  const initializeRequest = useCommandRequestKey();
  const handleInitializeWorkspace = async () => {
    if (!project) {
      return;
    }
    const version = project.version;
    const ok = await confirm({
      title: "初始化项目工作区",
      description:
        "将只补齐缺失的剧本或分镜工作区，不会删除或覆盖任何现有数据。确定继续？",
      variant: "ai",
      confirmText: "确定初始化",
    });
    if (!ok) {
      return;
    }

    try {
      setInitializingWorkspace(true);
      const overview = await projectApi.initializeWorkspace(
        projectId,
        version,
        initializeRequest.forPayload({ projectId, version }),
      );
      initializeRequest.clear();
      replace(overview);
      await refreshProject();
      toast.success("项目工作区初始化完成");
    } catch (err) {
      console.error("初始化项目工作区失败:", err);
      toastApiError(err, "初始化项目工作区失败");
    } finally {
      setInitializingWorkspace(false);
    }
  };

  const { script, scriptEpisodeCount, scriptSceneCount, storyboard, storyboardStatistics } = data;
  const status = script
    ? parsingStatusMap[script.parsingStatus] || parsingStatusMap[0]
    : null;

  const sbStatus = storyboard
    ? storyboardStatusMap[storyboard.status] || storyboardStatusMap[0]
    : null;
  const scriptHasContent =
    Boolean(script?.rawContentLength) ||
    scriptEpisodeCount > 0 ||
    scriptSceneCount > 0;
  const storyboardHasContent =
    storyboardStatistics.episodeCount > 0 ||
    storyboardStatistics.sceneCount > 0;

  return (
    <>
      {/* 剧本区域 */}
      <div>
        <h2 className="text-xl font-semibold flex items-center gap-2 mb-5">
          <BookOpen className="h-5 w-5 text-primary" />
          总剧本
        </h2>

        {script ? (
          /* 已有剧本：展示卡片 */
          <div
            className={cn(
              "rounded-xl border border-border/30 bg-card/50 backdrop-blur-sm",
              "p-6 space-y-4",
            )}
          >
            {/* 剧本信息 */}
            <div className="flex items-start justify-between gap-4">
              <div className="flex items-center gap-4 min-w-0">
                <div className="h-12 w-12 rounded-xl bg-primary/10 flex items-center justify-center shrink-0">
                  <FileText className="h-6 w-6 text-primary" />
                </div>
                <div className="min-w-0">
                  <h3 className="text-lg font-semibold truncate">
                    {project?.name || "未命名项目"}
                  </h3>
                  <p className="text-sm text-muted-foreground mt-0.5 line-clamp-2">
                    {script.storySynopsis ||
                      script.genre ||
                      (scriptHasContent
                        ? "待生成故事梗概"
                        : "暂无分集，导入原文开始创作")}
                  </p>
                </div>
              </div>
              <span
                className={cn(
                  "text-xs px-2.5 py-1 rounded-md border font-medium shrink-0 whitespace-nowrap",
                  status?.cls,
                )}
              >
                {status?.label}
              </span>
            </div>

            <ScriptSummary summary={script.summary} />

            {/* 元信息 */}
            <div className="flex items-center gap-4 text-xs text-muted-foreground">
              <span>{scriptEpisodeCount} 集</span>
              <span>{scriptSceneCount} 场次</span>
              <span className="flex items-center gap-1">
                <Clock className="h-3 w-3" />
                {formatTime(script.updateTime)}
              </span>
            </div>

            {/* 操作按钮 */}
            <div className="flex flex-wrap items-center gap-2 pt-2 border-t border-border/20">
              <Button
                onClick={() => router.push(`/projects/${projectId}/scripts`)}
              >
                <Eye className="h-4 w-4" />
                查看剧本
              </Button>
              <Button
                variant="outline"
                onClick={() => setShowParseDialog(true)}
              >
                <RefreshCw className="h-4 w-4" />
                导入原文
              </Button>
              <ScriptParseAction
                script={script}
                disabled={scriptEpisodeCount === 0}
                onComplete={openScript}
              />
              <div className="ml-auto">
                <WorkspaceClearAction
                  kind="script"
                  id={script.id}
                  version={script.version}
                  episodeCount={scriptEpisodeCount}
                  sceneCount={scriptSceneCount}
                  disabled={
                    !scriptHasContent &&
                    !script.storySynopsis &&
                    !script.summary
                  }
                  onCleared={refresh}
                />
              </div>
            </div>
          </div>
        ) : (
          <div className="rounded-xl border border-destructive/30 bg-card p-6">
            <p className="font-medium">项目剧本工作区未初始化</p>
            <p className="mt-1 text-sm text-muted-foreground">
              可补齐缺失的剧本和分镜容器，不会删除或覆盖任何现有数据。
            </p>
            <div className="mt-4">
              <Button
                onClick={handleInitializeWorkspace}
                disabled={initializingWorkspace}
              >
                <RefreshCw
                  className={cn(
                    "h-4 w-4",
                    initializingWorkspace && "animate-spin",
                  )}
                />
                {initializingWorkspace ? "正在初始化" : "重新初始化项目"}
              </Button>
            </div>
          </div>
        )}

        {script && showParseDialog && (
          <ScriptImportDialog
            open={showParseDialog}
            scriptId={script.id}
            scriptVersion={script.version}
            hasLegacySource={!!script.rawContentLength}
            onClose={() => setShowParseDialog(false)}
            onImported={openScript}
          />
        )}
      </div>

      {/* 分镜区域 */}
      <div className="mt-10">
        <h2 className="text-xl font-semibold flex items-center gap-2 mb-5">
          <Film className="h-5 w-5 text-cyan-400" />
          分镜
        </h2>

        {storyboard ? (
          /* 已有分镜：展示卡片 */
          <div
            className={cn(
              "rounded-xl border border-border/30 bg-card/50 backdrop-blur-sm",
              "p-6 space-y-4",
            )}
          >
            {/* 分镜信息 */}
            <div className="flex items-start justify-between gap-4">
              <div className="flex items-center gap-4 min-w-0">
                <div className="h-12 w-12 rounded-xl bg-cyan-500/10 flex items-center justify-center shrink-0">
                  <Film className="h-6 w-6 text-cyan-400" />
                </div>
                <div className="min-w-0">
                  <h3 className="text-lg font-semibold truncate">
                    {project?.name || "未命名项目"}
                  </h3>
                  <p className="text-sm text-muted-foreground mt-0.5 line-clamp-2">
                    {storyboard.description ||
                      (!storyboardHasContent
                        ? "暂无分镜内容"
                        : storyboardStatistics.sceneCount === 0
                          ? "已创建分集，待添加场次"
                          : "分镜内容已建立")}
                  </p>
                </div>
              </div>
              <span
                className={cn(
                  "text-xs px-2.5 py-1 rounded-md border font-medium shrink-0 whitespace-nowrap",
                  sbStatus?.cls,
                )}
              >
                {sbStatus?.label}
              </span>
            </div>

            {/* 统计信息 */}
            <div className="flex items-center gap-4 text-xs text-muted-foreground">
              <span>{storyboardStatistics.episodeCount} 集</span>
              <span>{storyboardStatistics.sceneCount} 场次</span>
              <span>{storyboardStatistics.itemCount} 镜头</span>
              <span className="flex items-center gap-1">
                <Clock className="h-3 w-3" />
                {formatTime(storyboard.updateTime)}
              </span>
            </div>

            {/* 操作按钮 */}
            <div className="flex flex-wrap items-center gap-2 pt-2 border-t border-border/20">
              <Button
                onClick={() =>
                  router.push(`/projects/${projectId}/storyboards`)
                }
              >
                <Eye className="h-4 w-4" />
                查看分镜
              </Button>
              <Button
                variant="ai"
                onClick={async () => {
                  if (!script) {
                    await alert({
                      title: "工作区未初始化",
                      description:
                        "项目剧本工作区未初始化，请先初始化工作区。",
                      variant: "warning",
                    });
                    return;
                  }
                  const ok = await confirm({
                    title: storyboardHasContent ? "确认 AI 补全分镜？" : "确认 AI 生成分镜？",
                    description: storyboardHasContent
                      ? "AI 将补齐缺失的分镜集，不会删除已有分镜内容。确定继续？"
                      : "AI 将基于当前剧本内容，自动分析剧情并生成全套分镜与镜头结构。确定继续？",
                    variant: "ai",
                    confirmText: storyboardHasContent ? "开始 AI 补全" : "开始 AI 生成",
                  });
                  if (ok) {
                    handleAiStoryboard(script.id, storyboard.id);
                  }
                }}
              >
                <RefreshCw className="h-4 w-4" />
                {storyboardHasContent ? "AI 补全" : "AI 生成"}
              </Button>
              <div className="ml-auto">
                <WorkspaceClearAction
                  kind="storyboard"
                  id={storyboard.id}
                  version={storyboard.version}
                  episodeCount={storyboardStatistics.episodeCount}
                  sceneCount={storyboardStatistics.sceneCount}
                  itemCount={storyboardStatistics.itemCount}
                  disabled={
                    !storyboardHasContent && !storyboardStatistics.itemCount
                  }
                  onCleared={refresh}
                />
              </div>
            </div>
          </div>
        ) : (
          <div className="rounded-xl border border-destructive/30 bg-card p-6">
            <p className="font-medium">项目分镜工作区未初始化</p>
            <p className="mt-1 text-sm text-muted-foreground">
              可补齐缺失的分镜容器，不会删除或覆盖任何现有数据。
            </p>
            {script && (
              <div className="mt-4">
                <Button
                  onClick={handleInitializeWorkspace}
                  disabled={initializingWorkspace}
                >
                  <RefreshCw
                    className={cn(
                      "h-4 w-4",
                      initializingWorkspace && "animate-spin",
                    )}
                  />
                  {initializingWorkspace ? "正在初始化" : "重新初始化项目"}
                </Button>
              </div>
            )}
          </div>
        )}
      </div>
    </>
  );
}
