package com.stonewu.fusion.dto.supervision.phase5b;

import com.stonewu.fusion.entity.supervision.phase5b.RedShotZeroCostPreviewEntity;
import com.stonewu.fusion.entity.supervision.phase5b.StudioCanonLineageEntity;
import com.stonewu.fusion.service.supervision.SupervisionException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

public final class Phase5b {
    private Phase5b() {
    }

    public enum Category {
        CHARACTER_ANCHOR_MATRIX, SCENE_ACOUSTIC_RIG, ACTION_MANGA_PRESET, PROVEN_SHOT_RECIPE
    }

    public enum Defect {
        IDENTITY_BLEED, EXTRA_DIGITS_LIMB, TRAILING_LIP_FLAP, MOMENTUM_REVERSE, SAFE_ZONE_OCCLUSION
    }

    public enum Decision {
        SIGN_OFF_GREEN, ADOPT_ZERO_COST_PREVIEW, AUTHORIZE_PAID_L15, DISMISS
    }

    public record Build(Long episodeId) {
    }

    public record Decide(Long episodeId, String revision, Decision decision, Long previewId, Boolean humanAction) {
    }

    public record Redline(Long episodeId, Long previewId, Long frameTimeMs, List<Double> box, Defect defect) {
    }

    public record Promote(Category assetCategory, Long sourceAssetId, String vaultCode, String title,
                          List<String> genreTags) {
    }

    public record Fork(Long vaultItemId, Long targetId, Long voiceShotId, List<Long> targetShotIds) {
    }

    public record Handover(Long sourceProjectId, Long sourceFinalEpisodeId, Long targetEntryEpisodeId,
                           Map<String, String> targetBindings) {
    }

    public record Shot(long shotId, String mediaId, int version, long durationMs, String color,
                       List<String> reasons, boolean hero, String evidence,
                       String videoUrlDigest, String generatedVideoUrlDigest, String dependencyDigest) {
    }

    public record Triage(long episodeId, String revision, List<Shot> shots, String greenContactStripMediaId,
                         boolean greenBatchSignedOff, String amberHighlightReelMediaId,
                         Integer amberReelDurationMs, List<RedShotZeroCostPreviewEntity> previews) {
    }

    public record VaultItem(long id, int ownerType, long ownerId, long sourceProjectId, String vaultCode, String assetCategory, String title,
                            List<String> genreTags, BigDecimal provenRetentionScore, int forkCount) {
    }

    public record Episode(long id, int number, String title) {
    }

    public record RedlineTarget(String targetKind, long targetId, int targetVersion) {
    }

    public record RedlineProtection(boolean episodeLocked, List<Long> lockedShotIds,
                                    Map<Long, List<RedlineTarget>> targetsByShot) {
    }

    public record Overview(List<Episode> episodes, Triage triage, List<VaultItem> vault,
                           List<StudioCanonLineageEntity> lineage, boolean canManage, boolean canEdit,
                           boolean vaultAvailable, RedlineProtection redlineProtection) {
    }

    public static long id(Long value) {
        if (value == null || value <= 0) {
            throw bad("请选择有效的项目、分集或资产");
        }
        return value;
    }

    public static SupervisionException bad(String message) {
        return new SupervisionException(400, "BAD_REQUEST", message, Map.of());
    }

    public static SupervisionException denied() {
        return new SupervisionException(403, "ACCESS_DENIED", "无权访问该项目或资产", Map.of());
    }

    public static SupervisionException humanRequired() {
        return new SupervisionException(403, "HUMAN_APPROVAL_REQUIRED", "请由项目管理员亲自确认", Map.of());
    }

    public static SupervisionException conflict(String message) {
        return new SupervisionException(409, "STATE_CONFLICT", message, Map.of());
    }
}
