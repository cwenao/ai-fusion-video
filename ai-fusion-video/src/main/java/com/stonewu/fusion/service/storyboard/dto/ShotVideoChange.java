package com.stonewu.fusion.service.storyboard.dto;

/** 仅公开状态变化，不返回原始媒体或命令内容。 */
public record ShotVideoChange(int version, String actorUserId, String origin, String changedAt,
                              String previousReviewStatus, String videoReviewStatus,
                              boolean previouslyLocked, boolean videoLocked, boolean videoChanged, String videoLockReason) {
}
