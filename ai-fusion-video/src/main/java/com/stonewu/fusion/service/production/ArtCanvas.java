package com.stonewu.fusion.service.production;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.editor.EditorPayloads;

import java.awt.*;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.List;

import static com.stonewu.fusion.service.editor.EditorProtocol.SHA;
import static com.stonewu.fusion.service.editor.EditorProtocol.invalid;

final class ArtCanvas {
    private ArtCanvas() {
    }

    static void validate(ObjectNode draft, ObjectNode original) {
        int width = original.required("width").intValue();
        int height = original.required("height").intValue();
        var layers = draft.path("layers");
        int fields = 5 + (draft.has("looks") ? 1 : 0) + (draft.has("retouch") ? 1 : 0);
        if (draft.size() != fields || !draft.path("width").equals(original.get("width"))
                || !draft.path("height").equals(original.get("height")) || !layers.isArray() || layers.size() > 32) {
            throw invalid("请核对原图尺寸和图层数量");
        }
        var crop = draft.path("crop");
        if (crop.size() != 4 || !rect(crop, width, height)) {
            throw invalid("裁剪区域超出原图");
        }
        int points = 0;
        long area = 0;
        if (draft.has("looks")) {
            var looks = draft.get("looks");
            if (!looks.isArray() || looks.size() > 12) {
                throw invalid("每份工程最多保存 12 套取景方案");
            }
            for (var look : looks) {
                var camera = look.path("camera");
                var frame = look.path("crop");
                if (look.size() != (look.has("rim") ? 4 : 3) || frame.size() != 4 || !rect(frame, width, height)
                        || camera.size() != 4 || !direction(camera, 80) || !integer(camera.get("distance"), 20, 100)
                        || !integer(camera.get("lens"), 24, 50) || !List.of(24, 50).contains(camera.get("lens").intValue())
                        || !lamp(look.path("key")) || look.has("rim") && !lamp(look.get("rim"))) {
                    throw invalid("请核对取景方案的裁区、视角、焦距和灯光");
                }
            }
        }
        if (draft.has("retouch")) {
            var retouch = draft.get("retouch");
            if (retouch.size() != 2 || !EditorPayloads.text(retouch.path("prompt"), 2000)) {
                throw invalid("请填写 2000 字以内的重绘要求并移除链接");
            }
            points = validateMask(retouch.path("mask"));
            area = (long) width * height;
            if (points > 16384) {
                throw invalid("重绘选区过大，请减少笔画");
            }
        }
        for (var layer : layers) {
            boolean masked = layer.has("mask");
            String kind = layer.path("kind").asText();
            boolean raster = List.of("image", "background", "text").contains(kind);
            int size = 8 + (masked ? 1 : 0) + (kind.equals("text") ? 1 : 0);
            if (layer.size() != size || !rect(layer, width, height) || !layer.path("visible").isBoolean()
                    || !integer(layer.get("opacity"), 0, 100)) {
                throw invalid("请核对图层范围和透明度");
            }
            if (raster) {
                if (!layer.path("sha256").isTextual() || !layer.get("sha256").asText().matches(SHA)) {
                    throw invalid("请核对图层原件");
                }
                if (kind.equals("text")) {
                    var caption = layer.path("caption");
                    if (caption.size() != 3 || !EditorPayloads.text(caption.path("text"), 256)
                            || caption.get("text").asText().isBlank()
                            || caption.get("text").asText().split("\n", -1).length > 8
                            || !integer(caption.get("size"), 8, 256)
                            || !caption.path("color").asText().matches("#[a-fA-F0-9]{6}")) {
                        throw invalid("请核对文字图层的内容、字号和颜色");
                    }
                }
            } else if (!List.of("light", "fill").contains(kind)
                    || !layer.path("color").asText().matches("#[a-fA-F0-9]{6}")) {
                throw invalid("请核对图层类型和颜色");
            }
            if (masked) {
                points += validateMask(layer.get("mask"));
                area += (long) layer.get("w").intValue() * layer.get("h").intValue();
                if (points > 16384 || area > 67108864L) {
                    throw invalid("蒙版过大，请缩小绘制范围或减少笔画");
                }
            }
        }
    }

    // 坐标在图层内部按万分比保存。限制单笔和整层的复杂度，防止绘制时过度占用内存。
    private static int validateMask(JsonNode mask) {
        if (!mask.isArray() || mask.size() > 128) {
            throw invalid("每层最多 128 笔");
        }
        int count = 0;
        for (var stroke : mask) {
            var points = stroke.path("points");
            if (stroke.size() != 3 || !integer(stroke.get("size"), 1, 100) || !stroke.path("erase").isBoolean()
                    || !points.isArray() || points.isEmpty() || points.size() > 512) {
                throw invalid("请核对蒙版笔画和笔刷宽度");
            }
            count += points.size();
            for (var point : points) {
                if (!point.isArray() || point.size() != 2 || !integer(point.get(0), 0, 10000)
                        || !integer(point.get(1), 0, 10000)) {
                    throw invalid("蒙版笔画超出图层");
                }
            }
        }
        return count;
    }

    private static boolean direction(JsonNode angle, int limit) {
        return integer(angle.get("azimuth"), -180, 179) && integer(angle.get("elevation"), -limit, limit);
    }

    private static boolean lamp(JsonNode light) {
        return light.size() == 4 && direction(light, 90) && integer(light.get("brightness"), 0, 100)
                && light.path("color").asText().matches("#[a-fA-F0-9]{6}");
    }

    private static boolean rect(JsonNode row, int width, int height) {
        return integer(row.get("x"), 0, width - 1) && integer(row.get("y"), 0, height - 1)
                && integer(row.get("w"), 1, width - row.get("x").intValue())
                && integer(row.get("h"), 1, height - row.get("y").intValue());
    }

    private static boolean integer(JsonNode value, int min, int max) {
        return value != null && value.isInt() && value.intValue() >= min && value.intValue() <= max;
    }

    static BufferedImage selection(JsonNode draft) {
        var input = draft.path("retouch");
        if (!input.has("mask")) {
            throw invalid("请先绘制重绘选区并保存");
        }
        int width = draft.required("width").intValue();
        int height = draft.required("height").intValue();
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            for (var stroke : input.get("mask")) {
                brush(g, stroke, width, height);
            }
        } finally {
            g.dispose();
        }
        return image;
    }

    static void draw(Graphics2D graphics, JsonNode layer, BufferedImage source) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            var blend = layer.required("kind").asText().equals("background") ? AlphaComposite.DstOver : AlphaComposite.SrcOver;
            g.setComposite(blend.derive(layer.required("opacity").intValue() / 100f));
            g.translate(layer.required("x").intValue(), layer.required("y").intValue());
            int width = layer.required("w").intValue();
            int height = layer.required("h").intValue();
            if (!layer.has("mask")) {
                fill(g, layer, source, width, height);
                return;
            }
            var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            var mask = image.createGraphics();
            try {
                mask.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                for (var stroke : layer.required("mask")) {
                    brush(mask, stroke, width, height);
                }
                mask.setComposite(AlphaComposite.SrcIn);
                fill(mask, layer, source, width, height);
            } finally {
                mask.dispose();
            }
            g.drawImage(image, 0, 0, null);
        } finally {
            g.dispose();
        }
    }

    private static void fill(Graphics2D g, JsonNode layer, BufferedImage source, int width, int height) {
        if (source != null) {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(source, 0, 0, width, height, null);
            return;
        }
        var color = Color.decode(layer.required("color").asText());
        Paint paint = layer.required("kind").asText().equals("light")
                ? new RadialGradientPaint(0.5f, 0.5f, 0.5f, new float[]{0, 1},
                        new Color[]{color, new Color(color.getRGB() & 0xffffff, true)}) : color;
        g.scale(width, height);
        g.setPaint(paint);
        g.fillRect(0, 0, 1, 1);
    }

    private static void brush(Graphics2D g, JsonNode stroke, int width, int height) {
        g.setComposite(stroke.required("erase").booleanValue() ? AlphaComposite.Clear : AlphaComposite.SrcOver);
        g.setPaint(Color.WHITE);
        var points = stroke.required("points");
        float size = Math.min(width, height) * stroke.required("size").intValue() / 100f;
        var path = new Path2D.Float();
        for (var point : points) {
            float x = point.get(0).intValue() * width / 10000f;
            float y = point.get(1).intValue() * height / 10000f;
            if (points.size() == 1) {
                g.fill(new Ellipse2D.Float(x - size / 2, y - size / 2, size, size));
                return;
            }
            if (path.getCurrentPoint() == null) {
                path.moveTo(x, y);
            } else {
                path.lineTo(x, y);
            }
        }
        g.setStroke(new BasicStroke(size, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(path);
    }
}
