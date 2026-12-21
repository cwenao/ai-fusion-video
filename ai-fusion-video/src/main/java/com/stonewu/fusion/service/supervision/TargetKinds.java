package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.canvas.model.CanvasValueType;

import java.util.Set;

/**
 * 统一规范跨模块与 MCP 的创作目标类型编码
 */
public final class TargetKinds {
    public static final String SCRIPT = "script";
    public static final String SCRIPT_EPISODE = "scriptEpisode";
    public static final String SCRIPT_SCENE = "scriptScene";
    public static final String ASSET = "asset";
    public static final String ASSET_ITEM = "assetItem";
    public static final String STORYBOARD = "storyboard";
    public static final String STORYBOARD_EPISODE = "storyboardEpisode";
    public static final String STORYBOARD_SCENE = "storyboardScene";
    public static final String SHOT = "shot";

    public static final Set<String> ALL = Set.of(
            SCRIPT, SCRIPT_EPISODE, SCRIPT_SCENE,
            ASSET, ASSET_ITEM,
            STORYBOARD, STORYBOARD_EPISODE, STORYBOARD_SCENE, SHOT);

    private TargetKinds() {
    }

    public static String from(CanvasValueType type) {
        if (type == null) {
            throw SupervisionException.invalid("目标类型不能为空");
        }
        return switch (type) {
            case SCRIPT -> SCRIPT;
            case SCRIPT_EPISODE -> SCRIPT_EPISODE;
            case SCRIPT_SCENE -> SCRIPT_SCENE;
            case ASSET -> ASSET;
            case ASSET_ITEM -> ASSET_ITEM;
            case STORYBOARD -> STORYBOARD;
            case STORYBOARD_EPISODE -> STORYBOARD_EPISODE;
            case STORYBOARD_SCENE -> STORYBOARD_SCENE;
            case SHOT -> SHOT;
            default -> type.code();
        };
    }

    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            throw SupervisionException.invalid("目标类型不能为空");
        }
        String trimmed = raw.trim();
        if (ALL.contains(trimmed)) {
            return trimmed;
        }
        return switch (trimmed.toLowerCase()) {
            case "script" -> SCRIPT;
            case "script_episode", "scriptepisode" -> SCRIPT_EPISODE;
            case "script_scene", "scriptscene" -> SCRIPT_SCENE;
            case "asset" -> ASSET;
            case "asset_item", "assetitem" -> ASSET_ITEM;
            case "storyboard" -> STORYBOARD;
            case "storyboard_episode", "storyboardepisode" -> STORYBOARD_EPISODE;
            case "storyboard_scene", "storyboardscene" -> STORYBOARD_SCENE;
            case "shot", "storyboard_item", "storyboarditem" -> SHOT;
            default -> throw SupervisionException.invalid("不支持的目标类型: " + raw);
        };
    }
}
