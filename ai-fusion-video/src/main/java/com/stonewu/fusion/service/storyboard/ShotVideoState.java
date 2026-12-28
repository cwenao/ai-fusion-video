package com.stonewu.fusion.service.storyboard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.canvas.model.CanvasErrorCode;
import com.stonewu.fusion.service.canvas.model.CanvasException;
import com.stonewu.fusion.service.resource.StoryboardFields;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 保护镜头绑定的视频。审核结论仅对当前版本的成片有效。 */
public final class ShotVideoState {
    public static final String REVIEW = "videoReviewStatus";
    public static final String LOCKED = "videoLocked";
    public static final String PENDING = "PENDING";
    public static final Set<String> STATUSES = Set.of(PENDING, "IN_REVIEW", "APPROVED");

    private ShotVideoState() {
    }

    public static String videoField(JsonNode shot) {
        return shot.path("generatedVideoUrl").asText("").isBlank() ? "videoUrl" : "generatedVideoUrl";
    }

    public static boolean sameVideo(JsonNode first, JsonNode second) {
        return Objects.equals(first.path("videoUrl").textValue(), second.path("videoUrl").textValue())
                && Objects.equals(first.path("generatedVideoUrl").textValue(), second.path("generatedVideoUrl").textValue());
    }

    public static boolean hasVideo(JsonNode shot) {
        return !shot.path(videoField(shot)).asText("").isBlank();
    }

    public static void requireEditable(JsonNode shot) {
        if (shot.path(LOCKED).asBoolean()) {
            throw locked(shot.path("id").longValue(), shot.hasNonNull("version") ? shot.get("version").asInt() : null);
        }
    }

    public static CanvasException locked(long shotId) {
        return locked(shotId, null);
    }

    static CanvasException locked(long shotId, Integer version) {
        return new CanvasException(409, CanvasErrorCode.VIDEO_LOCKED,
                "镜头 #" + shotId + " 的视频已锁定，请先解锁", version == null ? Map.of("shotId", shotId)
                        : Map.of("shotId", shotId, "lockedVersion", version));
    }

    /** 调用方持有镜头行锁。换片与复审必须和内容写入共用同一个版本。 */
    public static Map<String, Object> preparePatch(ObjectNode current, Map<String, Object> fields) {
        boolean replaced = changed(current, fields, "videoUrl") || changed(current, fields, "generatedVideoUrl");
        // 删除须与整棵树一同按治理锁序验权，由 GovernanceMutationObserver 校验删除前的底片锁。
        if (replaced) {
            requireEditable(current);
        }
        if (fields.containsKey(REVIEW) || fields.containsKey(LOCKED)) {
            if (replaced) {
                throw StoryboardFields.invalid("请先保存视频，再审核或锁定");
            }
            if (!hasVideo(current)) {
                throw StoryboardFields.invalid("请先为镜头添加视频");
            }
        }
        if (replaced && !PENDING.equals(current.path(REVIEW).asText())) {
            var reset = new LinkedHashMap<>(fields);
            reset.put(REVIEW, PENDING);
            return reset;
        }
        return fields;
    }

    private static boolean changed(ObjectNode current, Map<String, Object> fields, String key) {
        return fields.containsKey(key) && !Objects.equals(current.path(key).textValue(), fields.get(key));
    }
}
