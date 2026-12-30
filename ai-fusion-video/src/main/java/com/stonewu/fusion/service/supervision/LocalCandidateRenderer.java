package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

@Component
@RequiredArgsConstructor
class LocalCandidateRenderer {
    private final Phase2aManagedMediaHelper media;

    void render(Path source, Path output, BoundedSelfHealService.Request request, String locked) throws IOException {
        var probe = media.probeFile(source);
        if (!probe.hasVideo() || !probe.hasAudio() || request.timecodeEndMs() > probe.durationSec() * 1000) {
            throw new IllegalStateException("缺少完整音画或时间范围无效");
        }
        double start = request.timecodeStartMs() / 1000.0;
        double end = request.timecodeEndMs() / 1000.0;
        if ("LIPSYNC_DRIFT".equals(request.faultCode())) {
            // 仅重排缺陷窗口内的采样，窗外保留原声，补齐或裁掉等长静音。
            int offset = request.audioShiftMs();
            if (offset == 0 || Math.abs((long) offset) > 500 || Math.abs((long) offset) >= (end - start) * 1000) {
                throw SupervisionException.invalid("请指定窗口以内的校时量，最大 500 毫秒");
            }
            String correction = offset > 0 ? "adelay=" + offset + ":all=1" : "atrim=start=" + (-offset / 1000.0);
            String filter = String.format(Locale.ROOT,
                    "[0:a]asplit=3[x][y][z];[x]atrim=end=%f,asetpts=PTS-STARTPTS[a];"
                    + "[y]atrim=start=%f:end=%f,asetpts=PTS-STARTPTS,%s,apad,atrim=duration=%f,asetpts=PTS-STARTPTS[b];"
                    + "[z]atrim=start=%f,asetpts=PTS-STARTPTS[c];[a][b][c]concat=n=3:v=0:a=1[out]",
                    start, start, end, correction, end - start, end);
            media.runFfmpeg(List.of("-i", source.toString(), "-filter_complex", filter, "-map", "0:v:0",
                    "-map", "[out]", "-c:v", "copy", "-c:a", "aac", output.toString()), 60);
            return;
        }
        var region = request.region();
        int width = (int) (probe.width() * region.w());
        int height = (int) (probe.height() * region.h());
        if (request.requestId().startsWith("canvas:")) {
            // 用缺陷窗前一帧的同一区域修补短暂穿帮，第二轮扩大取样间隔，窗外原声原画不变。
            double anchor = start > .12 ? start - (request.requestId().endsWith(":2") ? .12 : .04) : end;
            if (anchor >= probe.durationSec() || width < 2 || height < 2) {
                throw SupervisionException.invalid("请缩小返修时间范围并保留参考帧");
            }
            int x = (int) (region.x() * probe.width()) & ~1;
            int y = (int) (region.y() * probe.height()) & ~1;
            String patch = String.format(Locale.ROOT,
                    "[0:v]split[base][ref];[ref]trim=start=%f,setpts=PTS-STARTPTS,trim=end_frame=1,"
                    + "crop=%d:%d:%d:%d[region];[base][region]overlay=%d:%d:enable='between(t,%f,%f)'[out]",
                    anchor, width & ~1, height & ~1, x, y, x, y, start, end);
            media.runFfmpeg(List.of("-i", source.toString(), "-filter_complex", patch, "-map", "[out]",
                    "-map", "0:a:0", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "copy", output.toString()), 60);
            return;
        }
        var image = subtitle(width, height, locked);
        Path overlay = Files.createTempFile("locked-line-", ".png");
        try {
            ImageIO.write(image, "png", overlay.toFile());
            String filter = String.format(Locale.ROOT, "overlay=%d:%d:enable='between(t,%f,%f)'",
                    (int) (region.x() * probe.width()) & ~1, (int) (region.y() * probe.height()) & ~1, start, end);
            media.runFfmpeg(List.of("-i", source.toString(), "-i", overlay.toString(), "-filter_complex", filter,
                    "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "copy", output.toString()), 60);
        } finally {
            Files.deleteIfExists(overlay);
        }
    }

    static BufferedImage subtitle(int width, int height, String locked) {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var pen = image.createGraphics();
        try {
            pen.setColor(Color.WHITE);
            var font = new Font(Font.SANS_SERIF, Font.BOLD, Math.max(8, height * 2 / 3));
            while (font.getSize() > 8 && pen.getFontMetrics(font).stringWidth(locked) > width) {
                font = font.deriveFont(font.getSize2D() - 1);
            }
            pen.setFont(font);
            var metrics = pen.getFontMetrics();
            if (font.canDisplayUpTo(locked) != -1 || metrics.stringWidth(locked) > width || metrics.getHeight() > height) {
                throw new IllegalStateException("字幕区域或字体不足");
            }
            pen.drawString(locked, (width - metrics.stringWidth(locked)) / 2,
                    (height - metrics.getHeight()) / 2 + metrics.getAscent());
            return image;
        } finally {
            pen.dispose();
        }
    }
}
