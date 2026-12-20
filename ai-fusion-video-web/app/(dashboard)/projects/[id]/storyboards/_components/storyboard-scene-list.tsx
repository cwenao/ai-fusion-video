"use client";
import { useMemo } from "react";
import { Camera, Loader2 } from "lucide-react";
import { useState } from "react";
import { SceneActions } from "@/components/editor-host/scene-actions";
import { CopyMediaLinksButton } from "@/components/media/copy-media-links-button";
import { cn } from "@/lib/utils";
import { storyboardVideoSource } from "../storyboard-data";
import { StoryboardTableView } from "./storyboard-table-view";
import { StoryboardCardView } from "./storyboard-card-view";
import { StoryboardPromptEditor } from "./prompt-editor/storyboard-prompt-editor";
import { VideoGenDialog } from "./video-gen-dialog";
import type { useStoryboardWorkspace } from "../_hooks/use-storyboard-workspace";
import { StoryboardScrollContext } from "./use-storyboard-virtual-rows";
export function StoryboardSceneList({
  workspace,
}: {
  workspace: ReturnType<typeof useStoryboardWorkspace>;
}) {
  const {
    projectId,
    project,
    assetLookup,
    setEditAssetsOpen,
    setEditingItem,
    viewMode,
    selectedItemId,
    sceneGroups,
    loadingScenes,
    sceneRefs,
    scrollContainerRef,
    isUserScrollRef,
    activeSceneId,
    setActiveSceneId,
    handleSelectItem,
    handleAddItem,
    handleDeleteItem,
    handleUpdateVideo,
    handleUpdateItemField,
    handleOpenFrameDialog,
    handleReorderItems,
    handleVideoGen,
  } = workspace;
  const [videoItemId, setVideoItemId] = useState<number | null>(null);
  const [promptItemId, setPromptItemId] = useState<number | null>(null);
  const videoItem = sceneGroups.flatMap(({ items }) => items).find((item) => item.id === videoItemId);
  const promptGroup = promptItemId === null ? undefined
    : sceneGroups.find(({ items }) => items.some((item) => item.id === promptItemId));
  const promptItem = promptGroup?.items.find((item) => item.id === promptItemId);
  const scrollContext = useMemo(
    () => ({ scrollRef: scrollContainerRef, navigatingRef: isUserScrollRef }),
    [scrollContainerRef, isUserScrollRef],
  );
  return (
    <StoryboardScrollContext.Provider value={scrollContext}>
      <div
        ref={scrollContainerRef}
        className="min-h-0 min-w-0 flex-1 overflow-y-auto px-6 py-5 [overflow-anchor:none]"
      >
        <div data-storyboard-list-content className="space-y-8">
          {loadingScenes ? (
            <div className="flex items-center justify-center py-12">
              <Loader2 className="h-5 w-5 animate-spin text-muted-foreground" />
            </div>
          ) : sceneGroups.length === 0 ? (
            <div className="text-center py-16">
              <Camera className="h-10 w-10 text-muted-foreground/20 mx-auto mb-3" />
              <p className="text-sm text-muted-foreground">
                暂无分镜内容，请在左侧创建分集和场次，或使用顶部 AI 生成
              </p>
            </div>
          ) : (
            sceneGroups.map(({ scene, items }) => (
              <div
                key={scene.id}
                data-scene-id={scene.id}
                ref={(el) => {
                  sceneRefs.current[scene.id] = el;
                }}
                className={cn(
                  "scroll-mt-4 p-5 rounded-xl border transition-colors duration-200 motion-reduce:transition-none",
                  activeSceneId === scene.id
                    ? "bg-primary/5 border-primary/30"
                    : "border-transparent bg-transparent",
                )}
                onClick={() => setActiveSceneId(scene.id)}
              >
                {/* 场次标题：点击时亦可切换激活场次 */}
                <div 
                  className="flex flex-wrap items-center gap-2 mb-3 cursor-pointer group/title"
                  onClick={() => setActiveSceneId(scene.id)}
                >
                  <div className="flex min-w-0 items-center gap-2">
                    <Camera className={cn(
                      "size-3.5 shrink-0 transition-colors",
                      activeSceneId === scene.id ? "text-primary" : "text-primary/60 group-hover/title:text-primary"
                    )} />
                    <h3 className={cn(
                      "min-w-0 wrap-break-word text-sm font-semibold transition-colors",
                      activeSceneId === scene.id ? "text-primary" : "group-hover/title:text-primary"
                    )}>
                      {scene.sceneHeading ||
                        `场次 ${scene.sceneNumber || scene.id}`}
                    </h3>
                    <CopyMediaLinksButton
                      sources={items.map(storyboardVideoSource).filter((source) => source !== null)}
                      label="复制场次视频链接"
                      size="xs"
                    >
                      复制视频链接
                    </CopyMediaLinksButton>
                  </div>
                  <SceneActions project={projectId} scene={scene} items={items} selected={selectedItemId} />
                  {scene.location && (
                    <span className="text-[10px] px-1.5 py-0.5 rounded-md bg-muted/30 text-muted-foreground">
                      {scene.intExt && `${scene.intExt} `}
                      {scene.location}
                      {scene.timeOfDay && ` ${scene.timeOfDay}`}
                    </span>
                  )}
                  <span className="text-[10px] text-muted-foreground/50 ml-auto">
                    {items.length} 镜
                  </span>
                </div>

                {/* 场次内的镜头列表 */}
                {viewMode === "table" ? (
                  <StoryboardTableView
                    projectId={projectId}
                    items={items}
                    selectedItemId={selectedItemId}
                    onSelectItem={handleSelectItem}
                    onUpdateItemField={handleUpdateItemField}
                    onAddItem={() => handleAddItem(scene.id)}
                    onDeleteItem={handleDeleteItem}
                    onUpdateVideo={handleUpdateVideo}
                    onReorderItems={(reordered) =>
                      handleReorderItems(scene.id, reordered)
                    }
                    onVideoGen={setVideoItemId}
                    onOpenFrameDialog={handleOpenFrameDialog}
                    assetLookup={assetLookup}
                    onEditAssets={(item) => {
                      setEditingItem(item);
                      setEditAssetsOpen(true);
                    }}
                  />
                ) : (
                  <StoryboardCardView
                    projectId={projectId}
                    items={items}
                    selectedItemId={selectedItemId}
                    onSelectItem={handleSelectItem}
                    onAddItem={() => handleAddItem(scene.id)}
                    onDeleteItem={handleDeleteItem}
                    onUpdateVideo={handleUpdateVideo}
                    onReorderItems={(reordered) =>
                      handleReorderItems(scene.id, reordered)
                    }
                    onVideoGen={setVideoItemId}
                    onOpenFrameDialog={handleOpenFrameDialog}
                    onEditPrompt={(item) => setPromptItemId(item.id)}
                  />
                )}
              </div>
            ))
          )}
        </div>
      </div>
      {videoItem && (
        <VideoGenDialog
          key={videoItem.id}
          open
          items={[videoItem]}
          onClose={() => setVideoItemId(null)}
          onConfirm={handleVideoGen}
        />
      )}
      {promptItem && (
        <StoryboardPromptEditor key={promptItem.id} item={promptItem} projectId={projectId} project={project}
          scene={promptGroup?.scene} initialField="videoPrompt" onSave={handleUpdateItemField}
          onClose={() => setPromptItemId(null)} />
      )}
    </StoryboardScrollContext.Provider>
  );
}
