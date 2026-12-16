"use client";

import { useState } from "react";
import { Lock, Scissors } from "lucide-react";
import { Button } from "@/components/ui/button";
import { RetakeDialog } from "./retake/retake-dialog";
import { CopyMediaLinksButton } from "@/components/media/copy-media-links-button";
import { DeleteMediaButton } from "@/components/media/delete-media-button";
import type { StoryboardItem } from "@/lib/api/storyboard";
import type { VideoUpdateHandler } from "../storyboard-types";
import { VideoReviewDialog } from "./video-review-dialog";
import { reviewLabels } from "./video-review";

export function StoryboardVideoActions({
  projectId,
  item,
  source,
  compact,
  onUpdateVideo,
}: {
  projectId: number;
  item: StoryboardItem;
  source: string;
  compact?: boolean;
  onUpdateVideo: VideoUpdateHandler;
}) {
  const [open, setOpen] = useState<"review" | "retake" | null>(null);
  const number = item.shotNumber || item.autoShotNumber;
  const shot = number ? `镜头「${number}」` : "该镜头";
  const videos = item.videoUrl && item.generatedVideoUrl && item.videoUrl !== item.generatedVideoUrl
    ? "原视频和生成视频"
    : "视频";
  const label = reviewLabels[item.videoReviewStatus];

  return (
    <div className={compact ? "flex flex-col gap-2" : "flex flex-wrap items-center gap-2"}>
      <Button
        variant={item.videoLocked ? "secondary" : "outline"}
        size="xs"
        aria-label={`视频审核，${label}，${item.videoLocked ? "已锁定" : "未锁定"}`}
        title="审核、锁定与操作记录"
        onClick={(event) => {
          event.stopPropagation();
          setOpen("review");
        }}
      >
        {item.videoLocked && <Lock />}
        {label}
      </Button>
      <div className="flex items-center gap-2">
        <Button variant="outline" size={compact ? "icon-xs" : "xs"} aria-label="局部修订"
          title={item.videoLocked ? "请先解锁视频" : "局部修订"}
          disabled={item.videoLocked}
          onClick={(event) => {
            event.stopPropagation();
            setOpen("retake");
          }}>
          <Scissors />
          {!compact && "局部修订"}
        </Button>
        <CopyMediaLinksButton sources={[source]} label="复制视频链接" />
        <DeleteMediaButton
          media="视频"
          size={compact ? "icon-xs" : "xs"}
          disabled={item.videoLocked}
          description={`确定删除${shot}的${videos}吗？镜头、首尾帧、提示词和原文件会保留。`}
          onDelete={() => onUpdateVideo({
            id: item.id,
            version: item.version,
            generatedVideoUrl: null,
            videoUrl: null,
            customDataChanges: item.customData?.videoPosterUrl ? { videoPosterUrl: null } : undefined,
          })}
        />
      </div>
      {open === "review" && (
        <VideoReviewDialog item={item} source={source} onUpdate={onUpdateVideo} onClose={() => setOpen(null)} />
      )}
      {open === "retake" && !item.videoLocked && (
        <RetakeDialog item={item} projectId={projectId} onClose={() => setOpen(null)} />
      )}
    </div>
  );
}
