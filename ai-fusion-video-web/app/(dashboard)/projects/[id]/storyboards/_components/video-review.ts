import type { ShotVideoChange, VideoReviewStatus } from "@/lib/api/storyboard";

export const reviewLabels = {
  PENDING: "待审核",
  IN_REVIEW: "审核中",
  APPROVED: "审核通过",
} satisfies Record<VideoReviewStatus, string>;

export const reviewOptions = Object.keys(reviewLabels) as VideoReviewStatus[];

export const actorLabels = {
  user: "用户",
  mcp: "MCP",
  agent: "智能体",
  system: "系统",
} satisfies Record<ShotVideoChange["origin"], string>;

export function describeChange(change: ShotVideoChange) {
  const details: string[] = [];
  if (change.videoChanged) {
    details.push("更新视频");
  }
  if (change.previousReviewStatus !== change.videoReviewStatus) {
    details.push(`${reviewLabels[change.previousReviewStatus]} → ${reviewLabels[change.videoReviewStatus]}`);
  }
  if (change.previouslyLocked !== change.videoLocked) {
    details.push(change.videoLocked ? "锁定视频" : "解锁视频");
  }
  return details.join(" · ");
}
