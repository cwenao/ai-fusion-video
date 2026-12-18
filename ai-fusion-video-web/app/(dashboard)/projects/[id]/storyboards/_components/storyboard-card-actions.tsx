"use client";
import type { VideoUpdateHandler } from "../storyboard-types";

import { PencilLine, Video } from "lucide-react";
import { CopyMediaLinksButton } from "@/components/media/copy-media-links-button";
import { Button } from "@/components/ui/button";
import type { StoryboardItem } from "@/lib/api/storyboard";
import { storyboardImageSource, storyboardVideoSource } from "../storyboard-data";
import { StoryboardVideoActions } from "./storyboard-video-actions";
import { StoryboardVideoToolLink } from "./storyboard-video-tool-link";

export function StoryboardCardActions({
  projectId,
  item,
  onEditPrompt,
  onVideoGen,
  onUpdateVideo,
}: {
  projectId: number;
  item: StoryboardItem;
  onEditPrompt: (item: StoryboardItem) => void;
  onVideoGen?: (itemId: number) => void;
  onUpdateVideo: VideoUpdateHandler;
}) {
  const image = storyboardImageSource(item);
  const video = storyboardVideoSource(item);

  return (
    <div className="flex flex-wrap items-center justify-between gap-2 px-3 pt-3">
      <div className="flex items-center gap-2">
        <Button
          type="button"
          variant="ghost"
          size="icon-xs"
          aria-label="编辑分镜提示词"
          onClick={(event) => {
            event.stopPropagation();
            onEditPrompt(item);
          }}
        >
          <PencilLine />
        </Button>
        <StoryboardVideoToolLink projectId={projectId} item={item} compact />
        {(image || item.lastFrameImageUrl) && (
          <CopyMediaLinksButton
            sources={[image, item.lastFrameImageUrl, video].filter((source) => typeof source === "string")}
            label="复制镜头媒体链接"
          />
        )}
        {onVideoGen && !(image && video) && (
          <Button
            type="button"
            variant="secondary"
            size="icon-xs"
            aria-label="生成视频"
            title="生成视频"
            onClick={(event) => {
              event.stopPropagation();
              onVideoGen(item.id);
            }}
          >
            <Video />
          </Button>
        )}
      </div>
      {video && <StoryboardVideoActions projectId={projectId} item={item} source={video} onUpdateVideo={onUpdateVideo} />}
    </div>
  );
}
