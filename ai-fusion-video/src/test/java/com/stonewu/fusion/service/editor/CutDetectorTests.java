package com.stonewu.fusion.service.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.*;

class CutDetectorTests {
    // 闪帧的退出边缘可能强于紧随其后的真实换镜，但它本身不能成为切点。
    @Test
    void detectsTheCutImmediatelyAfterFlashRecovery() throws IOException {
        var values = new int[50];
        values[24] = 255;
        var pts = LongStream.range(0, values.length).boxed().toList();
        assertThat(new CutDetector().detect(frames(values), pts, 1.0 / 24)).isEmpty();
        Arrays.fill(values, 26, values.length, 180);
        assertThat(new CutDetector().detect(frames(values), pts, 1.0 / 24)).containsExactly(26);
    }

    // 尾镜按完整展示区间判定，刚好 350 ms 也算持续换镜。
    @ParameterizedTest
    @CsvSource({"24,8,false", "24,9,true", "30,10,false", "30,11,true", "20,7,true",
            "2,1,true", "2,2,true", "3,1,false"})
    void countsTheLastFrameTowardsMinimumDuration(int fps, int tail, boolean accepted) throws IOException {
        var values = new int[24 + tail];
        Arrays.fill(values, 24, values.length, 180);
        var pts = LongStream.range(0, values.length).boxed().toList();
        var cuts = new CutDetector().detect(frames(values), pts, 1.0 / fps);
        assertThat(cuts).isEqualTo(accepted ? List.of(24) : List.of());
    }

    // 末帧没有后继帧。单帧换镜须按实际展示时长确认，短闪、未知尾长和没有画面变化都不能报切点。
    @Test
    void confirmsASingleHeldLastFrameOnlyWhenItsDurationIsSufficient() throws IOException {
        var pts = List.of(7100L, 7220L, 7510L);
        assertThat(new CutDetector().detect(frames(0, 0, 180), pts, 0.001, 350)).containsExactly(2);
        assertThat(new CutDetector().detect(frames(0, 0, 180), pts, 0.001, 349)).isEmpty();
        assertThat(new CutDetector().detect(frames(0, 0, 180), pts, 0.001)).isEmpty();
        assertThat(new CutDetector().detect(frames(0, 0, 0), pts, 0.001, 500)).isEmpty();
    }

    // 相邻切点过近时只保留较强的有效变化。片尾短闪不能挤掉先前的切点。
    @Test
    void comparesAHeldLastFrameWithNearbyCandidates() throws IOException {
        var pts = List.of(0L, 100L, 200L, 300L, 400L, 500L, 600L);
        assertThat(new CutDetector().detect(frames(0, 0, 0, 0, 180, 180, 80), pts, 0.001, 500)).containsExactly(4);
        assertThat(new CutDetector().detect(frames(0, 0, 0, 0, 90, 90, 255), pts, 0.001, 500)).containsExactly(6);
        assertThat(new CutDetector().detect(frames(0, 0, 0, 0, 90, 90, 255), pts, 0.001, 200)).containsExactly(4);
    }

    // VFR 尾镜前两帧合计 240 ms，不能把前一帧的 160 ms 当成末帧时长。
    @Test
    void usesTheDisplayedVfrEndWithoutChangingFrameNumbers() throws IOException {
        var pts = List.of(7100L, 7220L, 7450L, 7530L, 7690L);
        var values = new int[] {0, 0, 180, 180, 180};
        assertThat(new CutDetector().detect(frames(values), pts, 0.001, 109)).isEmpty();
        assertThat(new CutDetector().detect(frames(values), pts, 0.001, 110)).containsExactly(2);
        assertThat(new CutDetector().detect(frames(values), pts, 0.001)).isEmpty();
    }

    // 非零起始 PTS 和不均匀帧间隔下，帧号按原片顺序，最短持续时间按实测时间。
    @Test
    void findsTwoPersistentCutsButRejectsASingleFlash() throws IOException {
        var stamps = List.of(200L, 290L, 320L, 330L, 340L, 355L, 390L, 420L, 470L, 480L, 510L);
        var cuts = new CutDetector().detect(frames(0, 0, 255, 0, 0, 140, 140, 140, 10, 10, 10), stamps, 0.01);
        assertThat(cuts).containsExactly(5, 8);
        assertThat(new CutDetector().detect(frames(0, 0, 0), List.of(0L, 1L, 2L), 1)).isEmpty();
    }

    // 暗场换机位可能只有明暗区域交换，直方图不变。短暂遮挡和持续横移不能算作换镜。
    @Test
    void detectsIsolatedLowContrastCutButRejectsFlashAndContinuousMotion() throws IOException {
        assertThat(detectPan(0, 0, 0, 0, 0, 0, 48, 48, 48, 48, 48)).containsExactly(6);
        assertThat(detectPan(0, 0, 0, 0, 0, 0, 48, 0, 0, 0, 0)).isEmpty();
        assertThat(detectPan(0, 0, 0, 0, 0, 0, 48, 96, 144, 192, 240)).isEmpty();
    }

    private List<Integer> detectPan(int... offsets) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var pts = new ArrayList<Long>();
        for (int offset : offsets) {
            pts.add((long) pts.size());
            for (int pixel = 0; pixel < CutDetector.FRAME_BYTES / 3; pixel++) {
                int value = (pixel + offset) % 96 < 48 ? 0 : 34;
                bytes.write(value);
                bytes.write(value);
                bytes.write(value);
            }
        }
        return new CutDetector().detect(new ByteArrayInputStream(bytes.toByteArray()), pts, 0.1);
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
