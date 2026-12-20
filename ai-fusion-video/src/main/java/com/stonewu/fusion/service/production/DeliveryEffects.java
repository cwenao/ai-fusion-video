package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.production.ProductionProtocol.Envelope;
import com.stonewu.fusion.service.production.ProductionProtocol.Still;
import com.stonewu.fusion.service.production.ProductionTimelines.Fade;

import java.util.List;

final class DeliveryEffects {
    private DeliveryEffects() {
    }

    // 对合成后的两层画面统一运镜，首末帧分别落在运动两端。表达式仅由受限的整数和固定算式组成。
    static void camera(StringBuilder graph, Still still) {
        var move = still.move();
        String progress = "(on/" + (still.frames() - 1) + ")";
        String delta = "(" + (move.zoomPercent() - 100) + "/100)";
        String zoom = switch (move.direction()) {
            case "IN" -> "1+" + delta + "*" + progress;
            case "OUT" -> "1+" + delta + "*(1-" + progress + ")";
            case "LEFT", "RIGHT" -> "1+" + delta;
            default -> throw new IllegalArgumentException("未知运镜方式");
        };
        String x = switch (move.direction()) {
            case "LEFT" -> "(1-" + progress + ")";
            case "RIGHT" -> progress;
            default -> "0.5";
        };
        graph.append(",scale=2560:1440,format=yuv444p,zoompan=z='").append(zoom)
                .append("':x='(iw-iw/zoom)*").append(x)
                .append("':y='(ih-ih/zoom)/2':d=1:s=1280x720:fps=24");
    }

    static void transitions(StringBuilder graph, List<Fade> fades) {
        graph.append("[sequence]null");
        if (fades != null) {
            for (var fade : fades) {
                int cut = fade.cutFrame();
                int length = fade.frames();
                graph.append(",fade=t=out:s=").append(cut - length).append(":n=").append(length)
                        .append(":enable='between(n,").append(cut - length).append(",").append(cut - 1).append(")'")
                        .append(",fade=t=in:s=").append(cut).append(":n=").append(length)
                        .append(":enable='between(n,").append(cut).append(",").append(cut + length - 1).append(")'");
            }
        }
        graph.append("[video];");
    }

    static void volume(StringBuilder graph, Envelope envelope) {
        if (envelope.points() == null) {
            graph.append(",volume=").append(envelope.volumePercent()).append("/100");
            return;
        }
        long offset = 0;
        int gain = envelope.volumePercent();
        // 单声道直连立体声混音时，FFmpeg 6 的 aeval 会协商出与输入不一致的通道数。
        graph.append(",aformat=channel_layouts=stereo,aeval=exprs='val(ch)*(").append(gain);
        for (var point : envelope.points()) {
            graph.append("+(").append(point.volumePercent() - gain).append(")*clip((n-")
                    .append(offset).append(")/").append(point.offset() - offset).append(",0,1)");
            offset = point.offset();
            gain = point.volumePercent();
        }
        graph.append(")/100':c=stereo");
    }
}
