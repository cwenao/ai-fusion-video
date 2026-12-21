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

    private record Score(double time, double value) {
    }

    private record Edge(int frame, Frame before, double time, double score, boolean candidate, boolean weakPeak) {
        boolean confirmedBy(double nextScore) {
            return candidate ? score >= nextScore : weakPeak && score >= 3 * nextScore;
        }

        boolean flash(Frame current, double at) {
            return at - time <= 0.12 && before.distance(current) < score * 0.3;
        }
    }

    private final List<Score> recent = new ArrayList<>();
    private final List<Integer> cuts = new ArrayList<>();
    private double last;
    private Edge pending;
    private Edge previous;

    private void flush(double at) {
        if (pending != null && at - pending.time >= MIN_SECONDS) {
            cuts.add(pending.frame);
            last = pending.time;
            pending = null;
        }
    }

    private void push(int frame, double time, Frame before, Frame after) {
        double score = before.distance(after);
        recent.removeIf(item -> item.time < time - 1.2);
        double[] scores = recent.stream().mapToDouble(Score::value).sorted().toArray();
        double median = scores.length == 0 ? 0 : scores[scores.length / 2];
        double threshold = Math.max(4, median) * 3;
        boolean flash = pending != null && pending.flash(after, time);
        if (flash) {
            pending = null;
        }
        if (previous != null && previous.candidate && previous.flash(after, time)) {
            flash = true;
        }
        if (!flash && previous != null && previous.confirmedBy(score)
                && previous.time - last >= MIN_SECONDS) {
            flush(previous.time);
            if (pending == null || previous.score > pending.score) {
                pending = previous;
            }
        }
        flush(time);
        // 低反差切点须显著高于近期运动和前后两帧差值，避免连续运动触发。
        boolean weakPeak = !flash && score < threshold && scores.length >= 3
                && score >= Math.max(9, 6 * median) && score >= 3 * previous.score;
        previous = new Edge(frame, before, time, score, !flash && score >= threshold
                && (previous == null || score > previous.score), weakPeak);
        // 成对闪帧的进入、退出分数都不代表背景运动，否则会抬高后续真实切点阈值。
        if (flash) {
            recent.removeIf(item -> time - item.time <= 0.12);
        } else {
            recent.add(new Score(time, score));
        }
        if (recent.size() > 180) {
            recent.removeFirst();
        }
    }

    List<Integer> detect(InputStream input, List<Long> pts, double unit) throws IOException {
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
                push(i, Math.subtractExact(pts.get(i), pts.getFirst()) * unit, prior, frame);
            }
            prior = frame;
        }
        if (prior == null || input.read() != -1) {
            throw new IOException("原片帧与时间戳无法一一对应");
        }
        return List.copyOf(cuts);
    }
}
