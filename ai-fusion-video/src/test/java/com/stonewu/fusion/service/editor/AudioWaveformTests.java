package com.stonewu.fusion.service.editor;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AudioWaveformTests {
    // 首个静音窗口、负峰值和不足 20ms 的尾音都要留下，避免对白在波形上提前或消失。
    @Test
    void retainsLeadingSilenceAndLastTransient() throws IOException {
        var pcm = ByteBuffer.allocate(1284).order(ByteOrder.LITTLE_ENDIAN);
        pcm.putShort(640, Short.MIN_VALUE);
        pcm.putShort(642, Short.MAX_VALUE);
        pcm.putShort(1282, (short) 512);
        assertThat(AudioWaveform.peaks(new ByteArrayInputStream(pcm.array()))).containsExactly(0, 32768, 512);
        assertThatThrownBy(() -> AudioWaveform.peaks(new ByteArrayInputStream(pcm.array(), 0, 1282)))
                .isInstanceOf(IOException.class);
    }
}
