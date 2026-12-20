package com.stonewu.fusion.service.production;

import com.fasterxml.jackson.databind.node.ObjectNode;

import java.awt.image.BufferedImage;
import java.util.Set;

import static com.stonewu.fusion.service.editor.EditorProtocol.invalid;

/** Toonflow-app 2112d7cd · imageNode/texturePixels.ts。输入为已保存修订的裁剪、合层结果。 */
final class ArtTexture {
    private ArtTexture() {
    }

    static void validate(ObjectNode spec) {
        boolean valid = switch (spec.path("mode").asText()) {
            case "heightNormal" -> spec.size() == 3 && spec.path("strengthTenths").isInt()
                    && spec.get("strengthTenths").intValue() >= 1 && spec.get("strengthTenths").intValue() <= 100
                    && Set.of("openGl", "directX").contains(spec.path("convention").asText());
            case "seamlessTile" -> spec.size() == 2 && spec.path("band").isInt()
                    && spec.get("band").intValue() >= 1 && spec.get("band").intValue() <= 50;
            case "removeMatte" -> spec.size() == 2 && Set.of("black", "white").contains(spec.path("matte").asText());
            default -> false;
        };
        if (!valid) {
            throw invalid("请核对贴图类型和参数");
        }
    }

    static final class NoSoftEdge extends RuntimeException {
    }

    static void apply(BufferedImage image, ObjectNode spec, Runnable active) {
        validate(spec);
        int w = image.getWidth();
        int h = image.getHeight();
        int[] source = image.getRGB(0, 0, w, h, null, 0, w);
        int[] row = new int[w];
        String mode = spec.get("mode").textValue();
        boolean soft = false;
        for (int y = 0; y < h; y++) {
            if (y % 256 == 0) {
                active.run();
            }
            switch (mode) {
                case "heightNormal" -> {
                    double strength = spec.get("strengthTenths").intValue() / 10.0;
                    double sign = spec.get("convention").textValue().equals("directX") ? -1 : 1;
                    for (int x = 0; x < w; x++) {
                        int i = y * w + x;
                        double nx = (luma(source[x == 0 ? i : i - 1]) - luma(source[x == w - 1 ? i : i + 1])) * strength;
                        double ny = (luma(source[y == h - 1 ? i : i + w]) - luma(source[y == 0 ? i : i - w])) * strength * sign;
                        double length = Math.sqrt(nx * nx + ny * ny + 1);
                        row[x] = source[i] & 0xff000000 | channel(127.5 * (1 + nx / length)) << 16
                                | channel(127.5 * (1 + ny / length)) << 8 | channel(127.5 * (1 + 1 / length));
                    }
                }
                case "seamlessTile" -> {
                    double band = spec.get("band").intValue() / 100.0;
                    double vertical = blend(y, h, band);
                    for (int x = 0; x < w; x++) {
                        int right = w - 1 - x;
                        int lower = (h - 1 - y) * w;
                        row[x] = mix(source[y * w + x], source[y * w + right], source[lower + x], source[lower + right],
                                blend(x, w, band), vertical);
                    }
                }
                case "removeMatte" -> {
                    int matte = spec.get("matte").textValue().equals("white") ? 255 : 0;
                    for (int x = 0; x < w; x++) {
                        int argb = source[y * w + x];
                        int alpha = argb >>> 24;
                        soft |= alpha > 0 && alpha < 255;
                        row[x] = clear(argb, alpha, matte);
                    }
                }
            }
            image.setRGB(0, y, w, 1, row, 0, w);
        }
        if (mode.equals("removeMatte") && !soft) {
            throw new NoSoftEdge();
        }
    }

    // ImageData 使用 Uint8ClampedArray，半值取最近的偶数。
    private static int channel(double value) {
        return (int) Math.clamp(Math.rint(value), 0, 255);
    }

    private static double luma(int pixel) {
        return ((pixel >>> 16 & 255) * 0.2126 + (pixel >>> 8 & 255) * 0.7152 + (pixel & 255) * 0.0722) / 255;
    }

    private static double blend(int position, int size, double band) {
        int distance = Math.min(position, size - 1 - position);
        double t = Math.max(0, 1 - distance / Math.max(1, size * band));
        return t * t * (3 - 2 * t) * 0.5;
    }

    // 在预乘透明度空间混合，透明背景的颜色不能污染另一侧边缘。
    private static int mix(int a, int b, int c, int d, double x, double y) {
        double aw = (a >>> 24) * (1 - x) * (1 - y);
        double bw = (b >>> 24) * x * (1 - y);
        double cw = (c >>> 24) * (1 - x) * y;
        double dw = (d >>> 24) * x * y;
        double alpha = aw + bw + cw + dw;
        if (alpha == 0) {
            return 0;
        }
        int result = channel(alpha) << 24;
        for (int bit = 0; bit <= 16; bit += 8) {
            double value = (a >>> bit & 255) * aw + (b >>> bit & 255) * bw
                    + (c >>> bit & 255) * cw + (d >>> bit & 255) * dw;
            result |= channel(value / alpha) << bit;
        }
        return result;
    }

    private static int clear(int pixel, int alpha, int matte) {
        if (alpha == 0) {
            return 0;
        }
        double opacity = alpha / 255.0;
        int result = alpha << 24;
        for (int bit = 0; bit <= 16; bit += 8) {
            result |= channel(((pixel >>> bit & 255) - (1 - opacity) * matte) / opacity) << bit;
        }
        return result;
    }
}
