package com.stonewu.fusion.service.supervision;

import lombok.Getter;

import java.util.List;

/**
 * 局部签收结构化缺陷标签
 */
@Getter
public enum DefectTag {
    CHARACTER_COLLAPSE("角色崩坏", "保持角色面部、服饰与体态一致性，严禁五官漂移或比例崩坏"),
    ACTION_DISCONTINUITY("动作断连", "确保前后镜头动作衔接自然连贯，避免跳帧或位移突变"),
    LIP_SYNC_MISMATCH("口型拟音错位", "严格对齐角色口型、语音节奏与拟音时间点"),
    CAPTION_ERROR("字幕错字", "核对台词与画面字幕逐字一致，避免错别字、漏字和截断"),
    COMPOSITION_LIGHTING("构图光影问题", "遵循镜头景别、机位构图与统一光影色温规范"),
    SCRIPT_DRIFT("偏离剧本", "严格忠实于当前场次剧本对白、情节走向与场景设定");

    private final String label;
    private final String guidance;

    DefectTag(String label, String guidance) {
        this.label = label;
        this.guidance = guidance;
    }

    public static DefectTag parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw SupervisionException.invalid("缺陷标签不能为空");
        }
        try {
            return DefectTag.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException invalid) {
            throw SupervisionException.invalid("未知缺陷标签: " + raw);
        }
    }

    public static List<String> normalizeTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return List.of();
        }
        return tags.stream()
                .map(DefectTag::parse)
                .map(Enum::name)
                .distinct()
                .toList();
    }
}
