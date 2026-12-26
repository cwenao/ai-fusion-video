package com.stonewu.fusion.service.supervision.phase5b;

import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.deletion.MediaDeletionData;
import com.stonewu.fusion.service.media.deletion.MediaDeletionService;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aMediaCompositorHelper;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Function;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static com.stonewu.fusion.dto.supervision.phase5b.Phase5b.*;

@Slf4j
@Component
@RequiredArgsConstructor
class StudioMediaCopies {
    @Autowired
    private ArtifactProvenance provenance;

    private final Phase2aManagedMediaHelper media;
    private final MediaResourceRepository resources;
    private final CanvasJson json;

    private final Phase4aMediaCompositorHelper compositor;
    private final MediaDeletionService deletion;

    <T> T withCopies(long source, long target, CanvasActor actor, Function<Batch, T> action) {
        var batch = new Batch(source, target, actor);
        try {
            return action.apply(batch);
        } catch (RuntimeException failure) {
            // 仅清理由本次请求新建且尚无引用的目标媒体，保留首个失败原因。
            for (String id : batch.ids.values()) {
                try {
                    var preview = deletion.preview(id, actor);
                    if (preview.usages().isEmpty() && preview.permanentBlockedReason() == null) {
                        deletion.remove(id, new MediaDeletionData.Request("studio-rollback-" + id,
                                preview.version(), MediaDeletionData.Mode.PERMANENT, preview.referenceToken()), actor);
                    }
                } catch (RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                    log.error("清理交接媒体失败 mediaId={}", id, cleanup);
                }
            }
            throw failure;
        }
    }

    @RequiredArgsConstructor
    class Batch {
        private final long source;
        private final long target;
        private final CanvasActor actor;
        private final Map<String, String> ids = new HashMap<>();

        String copyList(String raw) {
            if (raw == null) {
                return null;
            }
            return json.write(Arrays.stream(json.read(raw, String[].class)).map(this::copy).toList());
        }

        String copy(String raw) {
            if (raw == null) {
                return null;
            }
            String id = media.normalizeAndVerifyProjectMedia(source, raw);
            return ids.computeIfAbsent(id, key -> {
                var resource = resources.get(key, false).resource();
                Path file = null;
                try {
                    file = media.copyManagedMediaToTemp(source, key, actor, "studio-", ".bin");
                    return media.ingestGuide(target, file, resource.name(), resource.content().mimeType(),
                            "studio", actor, provenance.inheritedPurpose(key), resource.content().kind()).id();
                } catch (IOException ex) {
                    throw failure(ex);
                } finally {
                    media.deleteQuietly(file);
                }
            });
        }

        // Phase 4B 保存基准图 ID 和漂移分数，按其 16 桶采样规则从基准图恢复实际直方图。
        double[][] histogram(String raw) {
            Path file = null;
            Path frame = null;
            try {
                String id = media.normalizeAndVerifyProjectMedia(source, raw);
                file = media.copyManagedMediaToTemp(source, id, actor, "golden-", ".bin");
                if (resources.get(id, false).resource().content().kind() == MediaKind.VIDEO) {
                    frame = Files.createTempFile("golden-mid-", ".png");
                    long midpoint = Math.round(media.probeFile(file).durationSec() * 500);
                    compositor.extractFrameAtMsPng(file, midpoint, frame);
                }
                var image = ImageIO.read((frame == null ? file : frame).toFile());
                if (image == null) {
                    throw conflict("无法读取画风基准图，请重新选择");
                }
                double[][] bins = new double[5][16];
                int n = 0;
                for (int y = 0; y < image.getHeight(); y += Math.max(1, image.getHeight() / 96)) {
                    for (int x = 0; x < image.getWidth(); x += Math.max(1, image.getWidth() / 96)) {
                        int rgb = image.getRGB(x, y);
                        int r = rgb >> 16 & 255;
                        int g = rgb >> 8 & 255;
                        int b = rgb & 255;
                        int max = Math.max(r, Math.max(g, b));
                        int min = Math.min(r, Math.min(g, b));
                        bins[0][r / 16]++;
                        bins[1][g / 16]++;
                        bins[2][b / 16]++;
                        bins[3][(int) Math.round(.299 * r + .587 * g + .114 * b) / 16]++;
                        bins[4][max == 0 ? 0 : (int) Math.round((max - min) * 255.0 / max) / 16]++;
                        n++;
                    }
                }
                for (double[] channel : bins) {
                    for (int i = 0; i < channel.length; i++) {
                        channel[i] /= n;
                    }
                }
                return bins;
            } catch (IOException ex) {
                throw failure(ex);
            } finally {
                media.deleteQuietly(frame);
                media.deleteQuietly(file);
            }
        }

        private SupervisionException failure(IOException ex) {
            log.warn("工作室媒体继承失败 source={} target={}", source, target, ex);
            return conflict("无法读取工作室媒体，请检查源项目素材");
        }
    }
}
