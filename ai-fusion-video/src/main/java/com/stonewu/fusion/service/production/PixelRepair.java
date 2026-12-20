package com.stonewu.fusion.service.production;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.stonewu.fusion.service.production.TakeRepairs.FrameNumber;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.util.Arrays;
import java.util.List;

import static com.stonewu.fusion.service.editor.EditorProtocol.invalid;

/** 受控的 8 位 YUV 4:2:0 局部处理。偶数像素边界保证相邻的色度采样不会被改动。 */
public record PixelRepair(@NotNull @Pattern(regexp = "MOSAIC|PATCH") String mode,
                          @JsonDeserialize(using = FrameNumber.class) @NotNull Integer width,
                          @JsonDeserialize(using = FrameNumber.class) @NotNull Integer height,
                          @NotEmpty @Size(max = 32) List<@NotNull @Valid Key> keys,
                          @JsonDeserialize(using = FrameNumber.class) Integer reference) {
    public record Key(@JsonDeserialize(using = FrameNumber.class) @NotNull Integer frame,
                      @JsonDeserialize(using = FrameNumber.class) @NotNull Integer x,
                      @JsonDeserialize(using = FrameNumber.class) @NotNull Integer y) {
    }

    void validate(int w, int h, int start, int end, ProductionProtocol.Region region) {
        if (w % 2 != 0 || h % 2 != 0 || width < 4 || width > w || height < 4 || height > h
                || width % 2 != 0 || height % 2 != 0) {
            throw invalid("修补区域须在原片内，宽高为至少 4 像素的偶数");
        }
        if (end - start > 240 || (long) w * h * (end - start) > 170000000L) {
            throw invalid("修补区间过长，请缩短至 240 帧和 1.7 亿像素以内");
        }
        if (mode.equals("PATCH") != (reference != null) || reference != null &&
                (reference < region.inFrame() || reference >= region.outFrame() || reference >= start && reference < end)) {
            throw invalid("请从同一片段、修补区间以外选择干净帧");
        }
        int previous = start - 1;
        for (var key : keys) {
            if (key.frame() <= previous || key.frame() >= end || key.x() < 0 || key.y() < 0
                    || key.x() > w - width || key.y() > h - height || key.x() % 2 != 0 || key.y() % 2 != 0) {
                throw invalid("请按帧号递增设置位置，坐标须为画面内的偶数像素");
            }
            previous = key.frame();
        }
        if (keys.getFirst().frame() != start) {
            throw invalid("请先设置修补入帧的位置");
        }
    }

    private int interpolate(int a, int b, int offset, int length) {
        return 2 * (int) Math.round((a + (b - a) * (double) offset / length) / 2);
    }

    Key at(int frame) {
        var a = keys.getFirst();
        for (int i = 1; i < keys.size(); i++) {
            var b = keys.get(i);
            if (frame < b.frame()) {
                int length = b.frame() - a.frame();
                return new Key(frame, interpolate(a.x(), b.x(), frame - a.frame(), length),
                        interpolate(a.y(), b.y(), frame - a.frame(), length));
            }
            a = b;
        }
        return new Key(frame, a.x(), a.y());
    }

    public void apply(byte[] frame, int w, int h, int number, byte[] clean) {
        var point = at(number);
        int size = w * h;
        for (int channel = 0; channel < 3; channel++) {
            int scale = channel == 0 ? 1 : 2;
            int stride = w / scale;
            int base = channel == 0 ? 0 : size + (channel - 1) * (size / 4);
            int x = point.x() / scale;
            int y = point.y() / scale;
            int right = x + width / scale;
            int bottom = y + height / scale;
            if (mode.equals("PATCH")) {
                for (int row = y; row < bottom; row++) {
                    int offset = base + row * stride + x;
                    System.arraycopy(clean, offset, frame, offset, width / scale);
                }
                continue;
            }
            int tile = 16 / scale;
            for (int top = y; top < bottom; top += tile) {
                for (int left = x; left < right; left += tile) {
                    int endX = Math.min(left + tile, right);
                    int endY = Math.min(top + tile, bottom);
                    int sum = 0;
                    for (int row = top; row < endY; row++) {
                        for (int col = left; col < endX; col++) {
                            sum += frame[base + row * stride + col] & 255;
                        }
                    }
                    byte value = (byte) (sum / ((endX - left) * (endY - top)));
                    for (int row = top; row < endY; row++) {
                        int offset = base + row * stride;
                        Arrays.fill(frame, offset + left, offset + endX, value);
                    }
                }
            }
        }
    }
}
