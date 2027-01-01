"use client";

import { useParams } from "next/navigation";
import { Loader2 } from "lucide-react";
import { motion, useReducedMotion } from "framer-motion";
import { MainContentFrame } from "@/components/dashboard/main-content-frame";
import { Button } from "@/components/ui/button";
import { useProjectResource } from "@/hooks/use-project-resource";
import { assetApi } from "@/lib/api/asset";
import { projectApi } from "@/lib/api/project";
import { ProjectHeader } from "../_components/project-header";
import { ProjectAssetsOverview } from "../_components/project-assets-overview";
import { ProjectWorkspace } from "../_components/project-workspace";

function recentAssets(projectId: number, signal: AbortSignal) {
  return assetApi.listAll({ projectId, page: 1, size: 6 }, signal);
}

export default function ProjectOverviewPage() {
  const projectId = Number(useParams().id);
  const reduceMotion = useReducedMotion();
  const workspace = useProjectResource(
    projectId,
    ["scripts", "storyboards"],
    projectApi.getWorkspaceOverview,
    "加载项目工作区失败",
  );
  const assets = useProjectResource(projectId, "assets", recentAssets, "加载资产数据失败");

  return (
    <MainContentFrame>
      <motion.div
        initial={reduceMotion ? false : { opacity: 0, y: 8 }}
        animate={{ opacity: 1, y: 0 }}
        transition={{ duration: 0.35, ease: [0.25, 0.46, 0.45, 0.94] }}
      >
        <div className="mb-8">
          <ProjectHeader projectId={projectId} />
        </div>
        {/* 并行取数，先确定上方工作区的高度，避免已显示的资产列表向下跳动。 */}
        {workspace.loading ? (
          <div role="status" aria-label="正在加载项目工作区" className="flex justify-center py-20">
            <Loader2 className="size-6 animate-spin text-muted-foreground" />
          </div>
        ) : (
          <>
            {workspace.data ? (
              <ProjectWorkspace
                projectId={projectId}
                data={workspace.data}
                refresh={workspace.refresh}
                replace={workspace.replace}
              />
            ) : (
              <div role="status" className="flex items-center justify-center gap-2 py-20">
                项目工作区加载失败
                <Button variant="outline" onClick={workspace.refresh}>重试</Button>
              </div>
            )}
            <div className="mt-10">
              <ProjectAssetsOverview
                projectId={projectId}
                assets={assets.data}
                loading={assets.loading}
                refresh={assets.refresh}
              />
            </div>
          </>
        )}
      </motion.div>
    </MainContentFrame>
  );
}
