package com.stonewu.fusion.service.production;

import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;

import static com.stonewu.fusion.service.editor.EditorProtocol.invalid;

final class ArtRetouch {
    private ArtRetouch() {
    }

    record Difference(int selected, int insideChanged, int outside, int outsideChanged, int cropChanged) {
    }

    // 上传封存时已校验 PNG。此处检查与工程的坐标系是否一致，避免缩放或套用其他裁区。
    static void validate(ObjectNode draft, byte[] candidate) {
        if (draft.at("/retouch/prompt").asText().isBlank()) {
            throw invalid("请填写重绘要求并保存");
        }
        var header = ByteBuffer.wrap(candidate);
        if (header.getInt(16) != draft.required("width").intValue() || header.getInt(20) != draft.required("height").intValue()) {
            throw invalid("请使用与原图尺寸相同的完整候选图");
        }
        requireCrop(draft, ArtCanvas.selection(draft));
    }

    private static void requireCrop(ObjectNode draft, BufferedImage selection) {
        var crop = draft.required("crop");
        int right = crop.required("x").intValue() + crop.required("w").intValue();
        int bottom = crop.required("y").intValue() + crop.required("h").intValue();
        for (int y = crop.required("y").intValue(); y < bottom; y++) {
            for (int x = crop.required("x").intValue(); x < right; x++) {
                if ((selection.getRGB(x, y) >>> 24) != 0) {
                    return;
                }
            }
        }
        throw invalid("当前裁区没有重绘选区，请重新绘制或调整裁区");
    }

    // 灰度值等于覆盖率。选区外使用原始像素，擦除和抗锯齿边缘使用与合成相同的蒙版。
    static byte[] mask(ObjectNode draft) throws IOException {
        return pixels(ArtCanvas.selection(draft));
    }

    static byte[] nativeMask(ObjectNode draft) throws IOException {
        var mask = ArtCanvas.selection(draft);
        requireCrop(draft, mask);
        int left = mask.getWidth();
        int top = mask.getHeight();
        int right = 0;
        int bottom = 0;
        for (int y = 0; y < mask.getHeight(); y++) {
            for (int x = 0; x < mask.getWidth(); x++) {
                if ((mask.getRGB(x, y) >>> 24) > 0) {
                    left = Math.min(left, x);
                    right = Math.max(right, x);
                    top = Math.min(top, y);
                    bottom = Math.max(bottom, y);
                }
            }
        }
        if (right - left >= 480 || bottom - top >= 480) {
            throw invalid("请将全部修补笔画控制在 480 × 480 像素范围内");
        }
        return pixels(mask);
    }

    private static byte[] pixels(BufferedImage mask) throws IOException {
        for (int y = 0; y < mask.getHeight(); y++) {
            for (int x = 0; x < mask.getWidth(); x++) {
                int alpha = mask.getRGB(x, y) >>> 24;
                mask.setRGB(x, y, 0xff000000 | alpha * 0x010101);
            }
        }
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(mask, "png", bytes);
        return bytes.toByteArray();
    }

    // 统计原图与候选的全幅差异。合成只替换裁区内有覆盖的像素，再由原管线叠加图层。
    static Difference apply(ObjectNode draft, BufferedImage source, BufferedImage result, byte[] bytes) throws IOException {
        var candidate = ImageIO.read(new ByteArrayInputStream(bytes));
        var mask = ArtCanvas.selection(draft);
        int left = draft.at("/crop/x").intValue();
        int top = draft.at("/crop/y").intValue();
        int selected = 0;
        int inside = 0;
        int outside = 0;
        int changed = 0;
        for (int y = 0; y < source.getHeight(); y++) {
            for (int x = 0; x < source.getWidth(); x++) {
                int a = source.getRGB(x, y);
                int b = candidate.getRGB(x, y);
                int coverage = mask.getRGB(x, y) >>> 24;
                if (coverage == 0) {
                    if (a != b) {
                        outside++;
                    }
                    continue;
                }
                selected++;
                if (a == b) {
                    continue;
                }
                inside++;
                if (x >= left && x < left + result.getWidth() && y >= top && y < top + result.getHeight()) {
                    int pixel = blend(a, b, coverage);
                    if (pixel != a) {
                        changed++;
                        result.setRGB(x - left, y - top, pixel);
                    }
                }
            }
        }
        return new Difference(selected, inside, source.getWidth() * source.getHeight() - selected, outside, changed);
    }

    private static int blend(int a, int b, int coverage) {
        if (coverage == 255) {
            return b;
        }
        int first = (a >>> 24) * (255 - coverage);
        int second = (b >>> 24) * coverage;
        int total = first + second;
        if (total == 0) {
            return 0;
        }
        int pixel = ((total + 127) / 255) << 24;
        for (int shift = 0; shift < 24; shift += 8) {
            int sum = ((a >>> shift) & 255) * first + ((b >>> shift) & 255) * second;
            pixel |= ((sum + total / 2) / total) << shift;
        }
        return pixel;
    }
}
