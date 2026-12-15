package com.stonewu.fusion.service.storyboard.retake;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.*;

/** H3 的秒区间只提供计划位置。实际分段和衔接帧始终取用户保存的切点。 */
final class RetakeShots {
    private static final Pattern SECONDS = Pattern.compile("([0-9]+(?:[.][0-9]+)?)–([0-9]+(?:[.][0-9]+)?)");

    private RetakeShots() {
    }

    static List<Range> planned(JsonNode data, Index index) {
        var shots = data.path("customData").path("h3Shots");
        if (!shots.isArray()) {
            return List.of();
        }
        var ranges = new ArrayList<Range>();
        Rate rate = index.format().rate();
        for (var shot : shots) {
            var span = SECONDS.matcher(shot.path("seconds").asText());
            if (!span.matches()) {
                return List.of();
            }
            var start = frame(span.group(1), rate);
            var end = frame(span.group(2), rate);
            if (start.compareTo(end) >= 0 || end.compareTo(BigDecimal.valueOf(index.frames())) > 0
                    || !ranges.isEmpty() && ranges.getLast().end() != start.intValue()) {
                return List.of();
            }
            ranges.add(new Range(start.intValue(), end.intValue()));
        }
        return List.copyOf(ranges);
    }

    private static BigDecimal frame(String seconds, Rate rate) {
        return new BigDecimal(seconds).multiply(BigDecimal.valueOf(rate.numerator()))
                .divide(BigDecimal.valueOf(rate.denominator()), 0, RoundingMode.HALF_UP);
    }

    static String prompt(JsonNode data, RetakeDraft draft, Range target, String action) {
        var lines = new ArrayList<String>();
        var shots = data.path("customData").path("h3Shots");
        if (shots.isArray() && !shots.isEmpty()) {
            // 仅在同一工作区间已按实测切点逐镜对应时继承本镜机位，不能将整场运镜串入短片。
            var plan = planned(data, draft.index);
            if (plan.size() == draft.cuts.size() + 1 && plan.getFirst().start() == draft.work.start()
                    && plan.getLast().end() == draft.work.end()) {
                int ordinal = (int) draft.cuts.stream().filter(cut -> cut <= target.start()).count();
                append(lines, shots.get(ordinal), List.of("cameraAngle", "cameraMovement"));
            }
        } else {
            append(lines, data, List.of("sceneExpectation", "cameraAngle", "cameraMovement"));
        }
        lines.add(action.strip());
        return String.join("\n", lines);
    }

    private static void append(List<String> lines, JsonNode data, List<String> keys) {
        for (String key : keys) {
            String value = data.path(key).asText("");
            if (!value.isBlank()) {
                lines.add(value);
            }
        }
    }
}
