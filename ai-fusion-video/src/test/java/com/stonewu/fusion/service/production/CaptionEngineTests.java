package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.production.CaptionEngine.Cue;
import com.stonewu.fusion.service.production.CaptionEngine.Line;
import com.stonewu.fusion.service.production.PixelRepair.Key;
import com.stonewu.fusion.service.production.ProductionProtocol.Version;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.IntSummaryStatistics;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CaptionEngineTests {
    // 单行识别器可能对纯色图也返回单字。移动选区中的空白必须断开相同字幕，画面外侧的纹理不能干扰。
    @Test
    void blankSamplesSeparateRealSingleCharacterCuesInAMovingRegion() throws IOException {
        var keys = List.of(new Key(10, 4, 6), new Key(16, 28, 6));
        var request = new RegionTracking.Request(new Version("cuts", 1), "A", 10, 17, 20, 16, keys,
                new RegionTracking.Recognition("a".repeat(64), 2));
        var work = new RegionTracking.Work(request, null, 64, 32, null);
        var frames = new byte[7 * 64 * 32];
        for (int i = 0; i < 7; i++) {
            int left = 4 + 4 * i;
            for (int y = 6; y < 22; y++) {
                int start = (i * 32 + y) * 64 + left;
                Arrays.fill(frames, start, start + 20, (byte) 38);
                if (i != 2) {
                    frames[start + 8] = (byte) 255;
                }
            }
        }
        try (var input = new DataInputStream(new ByteArrayInputStream(frames))) {
            var scan = CaptionEngine.sample(input, work, () -> {
            }, line -> "和");
            assertThat(scan.cues()).containsExactly(new Cue(10, 12, "和"), new Cue(14, 17, "和"));
        }
    }

    // 大字过高时 OCR 会混淆相似笔画。缩放须保持比例，并通过面积平均保留单像素细笔画。
    @Test
    void reducesTallGlyphsWithoutDroppingThinStrokes() {
        var frame = new byte[200 * 100];
        for (int y = 20; y < 80; y++) {
            frame[y * 200 + 70] = (byte) 255;
            frame[y * 200 + 129] = (byte) 255;
        }
        var line = Line.prepare(frame, 200, new Key(0, 20, 10), 160, 80).orElseThrow();
        // 原字形宽高均为 60 像素。选区上下留白比左右窄，须比较笔画覆盖范围。
        var x = new IntSummaryStatistics();
        var y = new IntSummaryStatistics();
        for (int i = 0; i < line.gray().length; i++) {
            int value = line.gray()[i] & 255;
            if (value != 0) {
                assertThat(value).isBetween(1, 254);
                x.accept(i % line.width());
                y.accept(i / line.width());
            }
        }
        int height = y.getMax() - y.getMin() + 1;
        assertThat(height).isBetween(24, 40);
        assertThat(x.getMax() - x.getMin() + 1).isEqualTo(height);
        assertThat(x.getCount()).isEqualTo(2L * height);
    }

    // 同样大的选框中，留白多的小字和低反差文字仍须按原尺寸送识别，避免缩成背景。
    @Test
    void preservesSmallLowContrastTextAndSkipsFlatBackgrounds() {
        var frame = new byte[160 * 120];
        Arrays.fill(frame, (byte) 220);
        var position = new Key(0, 0, 0);
        assertThat(Line.prepare(frame, 160, position, 160, 120)).isEmpty();
        for (int y = 50; y < 70; y++) {
            frame[y * 160 + 80] = (byte) 200;
        }
        var line = Line.prepare(frame, 160, position, 160, 120).orElseThrow();
        assertThat(line.width()).isLessThan(160);
        assertThat(line.height()).isLessThan(120);
        assertThat(line.gray()).containsOnly((byte) 220, (byte) 200);
        int strokes = 0;
        for (byte value : line.gray()) {
            if ((value & 255) == 200) {
                strokes++;
            }
        }
        assertThat(strokes).isEqualTo(20);
    }
}
