"use client";

import { CopyMediaLinksButton } from "@/components/media/copy-media-links-button";
import { DeleteMediaButton } from "@/components/media/delete-media-button";
import type { StoryboardItem } from "@/lib/api/storyboard";

export function StoryboardVideoActions({
  item,
  source,
  compact,
  onDeleteVideo,
}: {
  item: StoryboardItem;
  source: string;
  compact?: boolean;
  onDeleteVideo: (item: StoryboardItem) => Promise<void>;
}) {
  const number = item.shotNumber || item.autoShotNumber;
  const shot = number ? `镜头「${number}」` : "该镜头";
  const videos = item.videoUrl && item.generatedVideoUrl && item.videoUrl !== item.generatedVideoUrl
    ? "原视频和生成视频"
    : "视频";

  return (
    <div className="flex items-center gap-2">
      <CopyMediaLinksButton sources={[source]} label="复制视频链接" />
      <DeleteMediaButton
        media="视频"
        size={compact ? "icon-xs" : "xs"}
        description={`确定删除${shot}的${videos}吗？镜头、首尾帧、提示词和原文件会保留。`}
        onDelete={() => onDeleteVideo(item)}
      />
    </div>
  );
}
