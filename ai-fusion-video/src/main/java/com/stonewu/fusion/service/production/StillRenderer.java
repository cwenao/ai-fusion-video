package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import com.stonewu.fusion.service.production.ProductionProtocol.Still;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

/** 两层都按原始宽高比在交付画幅内居中，使用已冻结的源图和透明度。 */
final class StillRenderer {
    private StillRenderer() {
    }

    static Path compose(Path work, int index, Still still, Map<Source, Path> sources) throws IOException {
        var frame = new BufferedImage(1280, 720, BufferedImage.TYPE_INT_RGB);
        var g = frame.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            draw(g, sources.get(still.background()), 100);
            if (still.overlay() != null) {
                draw(g, sources.get(still.overlay()), still.opacity());
            }
        } finally {
            g.dispose();
        }
        var path = work.resolve("still-" + index + ".png");
        ImageIO.write(frame, "png", path.toFile());
        return path;
    }

    private static void draw(Graphics2D g, Path path, int opacity) throws IOException {
        var image = ImageIO.read(path.toFile());
        if (image == null) {
            throw new IOException("无法解码静帧图片");
        }
        double scale = Math.min(1280.0 / image.getWidth(), 720.0 / image.getHeight());
        int width = Math.max(1, (int) Math.round(image.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(image.getHeight() * scale));
        g.setComposite(AlphaComposite.SrcOver.derive(opacity / 100f));
        g.drawImage(image, (1280 - width) / 2, (720 - height) / 2, width, height, null);
    }
}
