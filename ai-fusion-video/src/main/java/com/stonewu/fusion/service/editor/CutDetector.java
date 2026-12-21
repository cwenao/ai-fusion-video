package com.stonewu.fusion.service.editor;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Port of HBAI-Ltd Toonflow 2112d7c, frameAnalysisNode/src/sceneDetector.ts.
 * MIT license in editor/Toonflow.LICENSE. One detector per stream, adaptive mode.
 */
final class CutDetector {
    static final int FRAME_BYTES = 96 * 54 * 3;
    private static final double MIN_SECONDS = 0.35;

    private record Frame(byte[] rgb, float[] histogram) {
        static Frame of(byte[] rgb) {
            float[] histogram = new float[48];
            for (int i = 0; i < rgb.length; i++) {
                double position = (rgb[i] & 255) * 15.0 / 255;
                int bin = (int) position;
                double fraction = position - bin;
                int offset = (i % 3) * 16 + bin;
                histogram[offset] += (float) ((1 - fraction) / (rgb.length / 3));
                if (bin < 15) {
                    histogram[offset + 1] += (float) (fraction / (rgb.length / 3));
                }
            }
            return new Frame(rgb, histogram);
        }

        double distance(Frame next) {
            int spatial = 0;
            for (int i = 0; i < rgb.length; i += 3) {
                int maximum = 0;
                for (int j = i; j < i + 3; j++) {
                    maximum = Math.max(maximum, Math.abs((rgb[j] & 255) - (next.rgb[j] & 255)));
                }
                spatial += maximum;
            }
            double difference = 0;
            for (int i = 0; i < histogram.length; i++) {
                difference += Math.abs(histogram[i] - next.histogram[i]);
            }
            return Math.min(100, 75.0 * spatial / (rgb.length / 3 * 255) + 25 * difference / 6);
        }
    }

    private record Score(long time, double value) {
    }

    private record Edge(int frame, Frame before, long time, double score, boolean candidate, boolean weakPeak) {
        boolean isPeak() {
            return candidate || weakPeak;
        }

        boolean confirmedBy(double nextScore) {
            return candidate ? score >= nextScore : weakPeak && score >= 3 * nextScore;
        }

        boolean flash(Frame current, long at, double unit) {
            return isPeak() && (at - time) * unit <= 0.12 && before.distance(current) < score * 0.3;
        }
    }

    private final List<Score> recent = new ArrayList<>();
    private final List<Integer> cuts = new ArrayList<>();
    private long last;
    private Edge pending;
    private Edge previous;

    private void flush(long at, double unit) {
        if (pending != null && (at - pending.time) * unit >= MIN_SECONDS) {
            cuts.add(pending.frame);
            last = pending.time;
            pending = null;
        }
    }

    private void consider(Edge edge, double unit) {
        if ((edge.time - last) * unit < MIN_SECONDS) {
            return;
        }
        flush(edge.time, unit);
        if (pending == null || edge.score > pending.score) {
            pending = edge;
        }
    }

    private void push(int frame, long time, double unit, Frame before, Frame after) {
        boolean flash = pending != null && pending.flash(after, time, unit);
        if (flash) {
            pending = null;
        }
        if (flash || (previous != null && previous.flash(after, time, unit))) {
            // 闪帧的进入和恢复都不参与运动基线，也不能压制恢复后的第一个真实切点。
            recent.removeIf(item -> (time - item.time) * unit <= 0.12);
            previous = null;
            flush(time, unit);
            return;
        }
        double score = before.distance(after);
        if (previous != null && previous.confirmedBy(score)) {
            consider(previous, unit);
        }
        flush(time, unit);
        recent.removeIf(item -> (time - item.time) * unit > 1.2);
        double[] scores = recent.stream().mapToDouble(Score::value).sorted().toArray();
        double median = scores.length == 0 ? 0 : scores[scores.length / 2];
        double threshold = Math.max(4, median) * 3;
        double previousScore = previous == null ? 0 : previous.score;
        // 低反差切点须显著高于近期运动和前后两帧差值，避免连续运动触发。
        boolean weakPeak = score < threshold && scores.length >= 3
                && score >= Math.max(9, 6 * median) && score >= 3 * previousScore;
        previous = new Edge(frame, before, time, score, score >= threshold && score > previousScore, weakPeak);
        recent.add(new Score(time, score));
        if (recent.size() > 180) {
            recent.removeFirst();
        }
    }

    List<Integer> detect(InputStream input, List<Long> pts, double unit) throws IOException {
        // 只有 PTS 的序列必须全程等间隔才能确定末帧周期。变帧率序列只计已知的展示时间。
        long interval = pts.size() > 1 ? Math.subtractExact(pts.get(1), pts.getFirst()) : 0;
        for (int i = 2; i < pts.size(); i++) {
            if (Math.subtractExact(pts.get(i), pts.get(i - 1)) != interval) {
                interval = 0;
                break;
            }
        }
        return detect(input, pts, unit, interval);
    }

    List<Integer> detect(InputStream input, List<Long> pts, double unit, long lastFrameDuration) throws IOException {
        Frame prior = null;
        for (int i = 0; i < pts.size(); i++) {
            byte[] rgb = input.readNBytes(FRAME_BYTES);
            if (rgb.length != FRAME_BYTES) {
                throw new IOException("解码帧数少于时间戳数量");
            }
            var frame = Frame.of(rgb);
            if (prior != null) {
                if (pts.get(i) <= pts.get(i - 1)) {
                    throw new IOException("原片时间戳没有严格递增");
                }
                push(i, Math.subtractExact(pts.get(i), pts.getFirst()), unit, prior, frame);
            }
            prior = frame;
        }
        if (prior == null || input.read() != -1) {
            throw new IOException("原片帧与时间戳无法一一对应");
        }
        // 末帧没有后继帧。若自身已稳定展示满最短时长，其入点仍按相同的间距和峰值规则参与筛选。
        if (previous != null && previous.isPeak() && lastFrameDuration * unit >= MIN_SECONDS) {
            consider(previous, unit);
        }
        long lastStart = Math.subtractExact(pts.getLast(), pts.getFirst());
        flush(Math.addExact(lastStart, lastFrameDuration), unit);
        return List.copyOf(cuts);
    }
}
