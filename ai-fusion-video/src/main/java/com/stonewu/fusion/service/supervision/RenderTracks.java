package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import java.util.List;
import java.util.Map;
import java.util.Locale;

public final class RenderTracks {
    public static final String CLOUD = "CLOUD_SYNC_VIDEO";
    public static final String LOCAL = "B_TIER_LAYERED_25D";

    private RenderTracks() {
    }

    public static boolean voiceOver(StoryboardItem shot) {
        return (shot.getShotType() + " " + shot.getCameraAngle()).matches("(?s).*(旁白|画外音|内心独白|反应镜).*");
    }

    public static boolean closeDialogue(StoryboardItem item) {
        if (item.getDialogue() == null || item.getDialogue().isBlank()) {
            return false;
        }
        String framing = (item.getShotType() + " " + item.getCameraAngle()).toUpperCase(Locale.ROOT);
        return !voiceOver(item)
                && framing.matches("(?s).*(近景|特写|CLOSE[ _-]?UP|\\b(MCU|CU|ECU|BCU)\\b).*");
    }

    public static void requireCloud(StoryboardItem item) {
        if (closeDialogue(item)) {
            throw new SupervisionException(409, "LIPSYNC_REQUIRED", "近景对白请选用音画同步视频模型", Map.of());
        }
    }

    public static Map<String, Object> summarize(List<Map<String, Object>> targets) {
        long local = 0;
        long total = 0;
        for (var target : targets) {
            long frames = ((Number) target.get("targetFrames")).longValue();
            total += frames;
            if (LOCAL.equals(target.get("renderTrackType"))) {
                local += frames;
            }
        }
        long duration = Math.round(total * 1000.0 / 24);
        long localMs = Math.round(local * 1000.0 / 24);
        return Map.of("cloudVideoDurationMs", duration - localMs, "bTier25dDurationMs", localMs,
                "cloudVideoRatio", (total - local) / (double) total, "bTier25dRatio", local / (double) total);
    }
}
