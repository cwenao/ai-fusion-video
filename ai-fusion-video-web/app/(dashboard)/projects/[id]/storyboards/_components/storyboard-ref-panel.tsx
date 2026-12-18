"use client";

import { SafeImage } from "@/components/media/managed-image";
import type { Asset, AssetItem } from "@/lib/api/asset";
import { resolveMediaUrl } from "@/lib/api/client";
import type { Project } from "@/lib/api/project";
import type {
  Storyboard,
  StoryboardFrameType,
  StoryboardItem,
} from "@/lib/api/storyboard";
import { X } from "lucide-react";
import { useCallback, useState } from "react";
import { ItemDetail } from "./storyboard-reference/item-detail";
import {
  BatchFrameGenerateHandler,
  FrameGenerateHandler,
  SceneWithItems,
} from "./storyboard-reference/reference-shared";
import { SceneAssetPanel } from "./storyboard-reference/scene-asset-panel";
import { StoryboardPromptCards } from "./storyboard-prompt-cards";
import { StoryboardOverview } from "./storyboard-reference/storyboard-overview";
import { StoryboardVideoToolLink } from "./storyboard-video-tool-link";
import type { VideoGenerateHandler } from "../storyboard-types";

// ========== 主面板 ==========

export function StoryboardRefPanel({
  storyboard,
  items,
  selectedItem,
  activeSceneGroup,
  projectId,
  project,
  assetLookup,
  onUpdateFrame,
  onGenerateFrame,
  onBatchGenerateFrames,
  onGenerateVideos,
  showPromptCards,
  onUpdateItemField,
  onEditAssets,
}: {
  storyboard: Storyboard;
  items: StoryboardItem[];
  selectedItem: StoryboardItem | null;
  activeSceneGroup?: SceneWithItems | null;
  projectId: number;
  project?: Project | null;
  assetLookup?: Record<number, { item: AssetItem; asset: Asset }>;
  onUpdateFrame?: (
    item: StoryboardItem,
    frameType: StoryboardFrameType,
    imageUrl: string | null,
  ) => Promise<void> | void;
  onGenerateFrame?: FrameGenerateHandler;
  onBatchGenerateFrames?: BatchFrameGenerateHandler;
  onGenerateVideos: VideoGenerateHandler;
  showPromptCards: boolean;
  onUpdateItemField: (
    item: StoryboardItem,
    field: "content" | "videoPrompt" | "firstFramePrompt" | "lastFramePrompt",
    value: string | null,
  ) => Promise<void>;
  onEditAssets?: (item: StoryboardItem) => void;
}) {
  const [previewImageUrl, setPreviewImageUrl] = useState<string | null>(null);
  const [previewImageTitle, setPreviewImageTitle] = useState<string>("");

  const handlePreviewImage = useCallback((url: string, title: string) => {
    setPreviewImageUrl(url);
    setPreviewImageTitle(title);
  }, []);

  const showShot = selectedItem;

  return (
    <div className="relative flex h-full min-h-0 w-full shrink-0 flex-col overflow-y-auto border-l border-border/20 bg-card/20">
      {showShot ? (
        <>
          <div className="p-4">
            <StoryboardVideoToolLink projectId={projectId} item={selectedItem} className="w-full" />
          </div>
          {showPromptCards && <StoryboardPromptCards key={selectedItem.id} item={selectedItem} projectId={projectId}
            project={project} scene={activeSceneGroup?.scene} onSave={onUpdateItemField} />}
          <ItemDetail
            item={selectedItem}
            projectId={projectId}
            project={project}
            assetLookup={assetLookup}
            onSaveContent={(value) => onUpdateItemField(selectedItem, "content", value)}
            onUpdateFrame={onUpdateFrame}
            onGenerateFrame={onGenerateFrame}
            onEditAssets={() => onEditAssets?.(selectedItem)}
            onPreviewImage={handlePreviewImage}
          />
          {activeSceneGroup && (
            <>
              <div className="mx-4 border-t border-border/30" />
              <SceneAssetPanel
                sceneGroup={activeSceneGroup}
                projectId={projectId}
                onBatchGenerateFrames={onBatchGenerateFrames}
                onGenerateVideos={onGenerateVideos}
                onPreviewImage={handlePreviewImage}
              />
            </>
          )}
        </>
      ) : activeSceneGroup ? (
        <SceneAssetPanel
          sceneGroup={activeSceneGroup}
          projectId={projectId}
          onBatchGenerateFrames={onBatchGenerateFrames}
          onGenerateVideos={onGenerateVideos}
          onPreviewImage={handlePreviewImage}
        />
      ) : (
        <StoryboardOverview
          storyboard={storyboard}
          items={items}
          projectName={project?.name}
          onBatchGenerateFrames={onBatchGenerateFrames}
        />
      )}

      {/* 图片大图预览灯箱 */}
      {previewImageUrl && (
        <div
          className="modal-overlay fixed inset-0 z-[9999] flex items-center justify-center p-4 animate-in fade-in duration-200"
          onClick={() => setPreviewImageUrl(null)}
        >
          <div
            className="relative max-w-[90vw] max-h-[90vh] flex flex-col items-center gap-3"
            onClick={(e) => e.stopPropagation()}
          >
            <button
              onClick={() => setPreviewImageUrl(null)}
              className="absolute -top-12 right-0 rounded-full border border-border/40 bg-background/80 p-1.5 text-foreground shadow-xl backdrop-blur-xl transition-colors hover:bg-background"
              type="button"
            >
              <X className="h-5 w-5" />
            </button>
            <SafeImage
              src={resolveMediaUrl(previewImageUrl)}
              alt={previewImageTitle}
              fallbackType="image"
              className="max-w-full max-h-[80vh] rounded-lg object-contain shadow-2xl border border-border/40 select-none pointer-events-none"
            />
            <p className="rounded-full border border-border/40 bg-background/80 px-3 py-1.5 text-xs font-medium text-foreground shadow-xl backdrop-blur-xl">
              {previewImageTitle}
            </p>
          </div>
        </div>
      )}
    </div>
  );
}

export { BatchFrameGenerateControl } from "./storyboard-reference/batch-frame-generate";
export type {
  BatchFrameGenerateHandler,
  BatchFrameGeneratePayload,
  SceneWithItems,
} from "./storyboard-reference/reference-shared";
