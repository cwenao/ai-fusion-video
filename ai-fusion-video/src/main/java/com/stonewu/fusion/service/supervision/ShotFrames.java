package com.stonewu.fusion.service.supervision;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Locale;

public record ShotFrames(int frames, int fps) {
    public ShotFrames {
        if (frames <= 0 || fps <= 0 || fps > 120) {
            throw SupervisionException.invalid("请检查镜头帧数与帧率");
        }
    }

    public static ShotFrames of(double seconds, int fps) {
        if (!Double.isFinite(seconds) || seconds <= 0 || seconds * fps > Integer.MAX_VALUE) {
            throw SupervisionException.invalid("请检查镜头时长");
        }
        return new ShotFrames(BigDecimal.valueOf(seconds).multiply(BigDecimal.valueOf(fps))
                .setScale(0, RoundingMode.HALF_UP).intValueExact(), fps);
    }

    public int purchase(List<Integer> supported) {
        if (supported.isEmpty() || supported.stream().anyMatch(s -> s == null || s <= 0)) {
            throw SupervisionException.invalid("请配置有效的模型时长");
        }
        return supported.stream().mapToInt(Integer::intValue).filter(s -> (long) s * fps >= frames)
                .min().orElseThrow(() -> new SupervisionException(409, "ROUTING_DURATION_UNSUPPORTED",
                        "模型无法覆盖镜头时长，请拆分镜头或切换模型", Map.of("frames", frames, "fps", fps)));
    }

    public static List<Integer> defaults(String model) {
        String code = model.toLowerCase(Locale.ROOT);
        if (code.startsWith("veo")) {
            return List.of(4, 6, 8);
        }
        if (code.startsWith("kling")) {
            return List.of(5, 10);
        }
        if (code.startsWith("hailuo") || code.startsWith("minimax")) {
            return List.of(6, 10);
        }
        return List.of(1, 2, 3, 4, 5, 6, 8, 10, 12, 15);
    }

    public static int purchased(JsonNode quote, String model) {
        if (!quote.has("targetFrames")) {
            return of(quote.path("duration").asDouble(), 24).purchase(defaults(model));
        }
        var target = new ShotFrames(quote.path("targetFrames").asInt(), quote.path("targetFps").asInt());
        return target.purchase(List.of(quote.path("purchasedSeconds").asInt()));
    }

    public static String anchor(String current, String legacy, boolean first) {
        if (current == null || current.isBlank()) {
            return legacy == null || legacy.isBlank() ? null : legacy;
        }
        if (legacy != null && !legacy.isBlank() && !current.equals(legacy)) {
            throw new SupervisionException(409, first ? "FIRST_FRAME_FIELD_CONFLICT" : "LAST_FRAME_FIELD_CONFLICT",
                    first ? "首帧素材不一致，请重新确认" : "尾帧素材不一致，请重新确认", Map.of());
        }
        return current;
    }

    public static String anchor(JsonNode refs, String side) {
        return anchor(refs.path(side + "FrameMediaId").textValue(),
                refs.path(side + "KeyframeMediaId").textValue(), "first".equals(side));
    }
}
