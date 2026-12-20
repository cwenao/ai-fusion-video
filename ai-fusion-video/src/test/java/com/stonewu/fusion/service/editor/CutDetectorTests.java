package com.stonewu.fusion.service.editor;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

class CutDetectorTests {
    // 非零起始 PTS 和不均匀帧间隔下，帧号按原片顺序，最短持续时间按实测时间。
    @Test
    void findsTwoPersistentCutsButRejectsASingleFlash() throws IOException {
        var stamps = List.of(200L, 290L, 320L, 330L, 340L, 355L, 390L, 420L, 470L, 480L, 510L);
        var cuts = new CutDetector().detect(frames(0, 0, 255, 0, 0, 140, 140, 140, 10, 10, 10), stamps, 0.01);
        assertThat(cuts).containsExactly(5, 8);
        assertThat(new CutDetector().detect(frames(0, 0, 0), List.of(0L, 1L, 2L), 1)).isEmpty();
    }

    // 缺帧、多帧和重复时间戳都不能给出貌似有效的建议。
    @Test
    void rejectsBrokenMapping() {
        assertThatThrownBy(() -> new CutDetector().detect(frames(0, 0), List.of(1L, 1L), 1))
                .isInstanceOf(IOException.class);
        assertThatThrownBy(() -> new CutDetector().detect(frames(0), List.of(1L, 2L), 1))
                .isInstanceOf(IOException.class);
        assertThatThrownBy(() -> new CutDetector().detect(frames(0, 0), List.of(1L), 1))
                .isInstanceOf(IOException.class);
    }

    private ByteArrayInputStream frames(int... values) {
        var bytes = new ByteArrayOutputStream();
        for (int value : values) {
            var frame = new byte[CutDetector.FRAME_BYTES];
            Arrays.fill(frame, (byte) value);
            bytes.writeBytes(frame);
        }
        return new ByteArrayInputStream(bytes.toByteArray());
    }
}
