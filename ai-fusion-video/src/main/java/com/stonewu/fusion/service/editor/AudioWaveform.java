package com.stonewu.fusion.service.editor;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/** 第一音轨按交错立体声逐声道取绝对峰值，反相对白不会在预览中抵消。 */
final class AudioWaveform {
    static final int RATE = 8000;
    private static final int WINDOW = RATE / 50;
    private static final int MAX_WINDOWS = 30 * 60 * 50;

    private AudioWaveform() {
    }

    static List<Integer> peaks(InputStream pcm) throws IOException {
        var result = new ArrayList<Integer>();
        byte[] buffer = new byte[WINDOW * 4];
        int size;
        while ((size = pcm.readNBytes(buffer, 0, buffer.length)) > 0) {
            if (size % 4 != 0 || result.size() == MAX_WINDOWS) {
                throw new IOException("音轨不完整或超过 30 分钟");
            }
            var samples = ByteBuffer.wrap(buffer, 0, size).order(ByteOrder.LITTLE_ENDIAN);
            int peak = 0;
            while (samples.hasRemaining()) {
                peak = Math.max(peak, Math.abs((int) samples.getShort()));
            }
            result.add(peak);
        }
        return result;
    }
}
