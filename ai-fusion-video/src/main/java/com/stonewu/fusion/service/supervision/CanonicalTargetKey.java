package com.stonewu.fusion.service.supervision;

import java.util.Locale;

/**
 * 规范化带类型复合目标引用键（如 ASSET:12、ASSET_ITEM:5、STORYBOARD_SCENE:1、SCENE_RIG:8、CHARACTER_VARIANT:3），
 * 用于杜绝跨表自增主键在集合匹配与跨集熔断判定中发生碰撞。
 */
public final class CanonicalTargetKey {
    public static final String CHARACTER_VARIANT = "characterVariant";
    public static final String SCENE_RIG = "sceneRig";

    private CanonicalTargetKey() {
    }

    public record DirtyTargetRef(String targetKind, Long targetId) {
        public DirtyTargetRef {
            targetKind = normalizeKind(targetKind);
            if (targetId == null || targetId <= 0) {
                throw SupervisionException.invalid("目标 ID 必须为正整数");
            }
        }

        public String canonicalKey() {
            return format(targetKind, targetId);
        }
    }

    public static String normalizeKind(String raw) {
        if (raw == null || raw.isBlank()) {
            throw SupervisionException.invalid("目标类型不能为空");
        }
        String trimmed = raw.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if ("charactervariant".equals(lower) || "character_variant".equals(lower)
                || "biblecharactervariant".equals(lower) || "bible_character_variant".equals(lower)) {
            return CHARACTER_VARIANT;
        }
        if ("scenerig".equals(lower) || "scene_rig".equals(lower)
                || "biblescenerig".equals(lower) || "bible_scene_rig".equals(lower)) {
            return SCENE_RIG;
        }
        return TargetKinds.normalize(trimmed);
    }

    public static String format(String targetKind, Long targetId) {
        if (targetId == null || targetId <= 0) {
            throw SupervisionException.invalid("目标 ID 必须为正整数");
        }
        String normalized = normalizeKind(targetKind);
        String prefix = switch (normalized) {
            case TargetKinds.SCRIPT -> "SCRIPT";
            case TargetKinds.SCRIPT_EPISODE -> "SCRIPT_EPISODE";
            case TargetKinds.SCRIPT_SCENE -> "SCRIPT_SCENE";
            case TargetKinds.ASSET -> "ASSET";
            case TargetKinds.ASSET_ITEM -> "ASSET_ITEM";
            case TargetKinds.STORYBOARD -> "STORYBOARD";
            case TargetKinds.STORYBOARD_EPISODE -> "STORYBOARD_EPISODE";
            case TargetKinds.STORYBOARD_SCENE -> "STORYBOARD_SCENE";
            case TargetKinds.SHOT -> "SHOT";
            case CHARACTER_VARIANT -> "CHARACTER_VARIANT";
            case SCENE_RIG -> "SCENE_RIG";
            default -> throw SupervisionException.invalid("不支持的目标类型: " + targetKind);
        };
        return prefix + ":" + targetId;
    }

    public static DirtyTargetRef parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw SupervisionException.invalid("目标引用键不能为空");
        }
        String trimmed = raw.trim();
        int sep = trimmed.indexOf(':');
        if (sep <= 0 || sep >= trimmed.length() - 1) {
            throw SupervisionException.invalid("目标引用键格式无效（必须为 <TYPE>:<ID>）: " + raw);
        }
        String kindPart = trimmed.substring(0, sep).trim();
        String idPart = trimmed.substring(sep + 1).trim();
        long id;
        try {
            id = Long.parseLong(idPart);
        } catch (NumberFormatException ex) {
            throw SupervisionException.invalid("目标引用键 ID 无效: " + raw);
        }
        return new DirtyTargetRef(kindPart, id);
    }

    /** 道具列表同时包含自由文本和资产引用。只规范化资产键，保留普通道具名称的大小写。 */
    public static String normalizeProp(String raw) {
        String item = raw.trim();
        if (!item.regionMatches(true, 0, "ASSET:", 0, 6)) {
            return item;
        }
        String canonical = parse(item).canonicalKey();
        if (!canonical.equalsIgnoreCase(item)) {
            throw SupervisionException.invalid("请核对道具的资产编号");
        }
        return canonical;
    }

    public static boolean isCrossEpisodeTrackableKind(String targetKind) {
        String normalized = normalizeKind(targetKind);
        return TargetKinds.ASSET.equals(normalized)
                || TargetKinds.ASSET_ITEM.equals(normalized)
                || TargetKinds.SCRIPT_SCENE.equals(normalized)
                || TargetKinds.STORYBOARD_SCENE.equals(normalized)
                || SCENE_RIG.equals(normalized)
                || CHARACTER_VARIANT.equals(normalized);
    }
}
