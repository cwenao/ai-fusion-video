package com.stonewu.fusion.service.supervision.phase3a;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.RenderSegment;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.mapper.supervision.RenderSegmentMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaProbe;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.service.supervision.HonestDeliveryHardGate;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class RenderSegmentCache {
    private final RenderSegmentMapper segments;
    private final MediaResourceMapper media;
    private final Phase2aManagedMediaHelper helper;
    private final CanvasJson json;

    public RenderSegment key(long project, long shot, String video, String audio, Object subtitle, Object profile) {
        var key = new RenderSegment();
        key.setProjectId(project);
        key.setShotId(shot);
        key.setVideoHash(hash(project, video));
        key.setAudioHash(audio == null ? key.getVideoHash() : hash(project, audio));
        key.setSubtitleHash(json.hash(subtitle));
        key.setRenderProfileHash(json.hash(List.of("h264-alac-v2-captions", profile)));
        return key;
    }

    private String hash(long project, String id) {
        var resource = media.selectById(id);
        if (resource == null || !Objects.equals(project, resource.getProjectId()) || !"READY".equals(resource.getState())) {
            throw HonestDeliveryHardGate.blocked();
        }
        return resource.getContentHash();
    }

    public boolean restore(RenderSegment key, CanvasActor actor, Path output) throws IOException {
        var cached = segments.selectOne(Wrappers.query(key));
        if (cached == null) {
            return false;
        }
        var file = media.selectById(cached.getMediaId());
        if (file != null && Objects.equals(file.getProjectId(), key.getProjectId()) && "READY".equals(file.getState())
                && cached.getContentHash().equals(file.getContentHash())) {
            Path temp = null;
            try {
                temp = helper.copyManagedMediaToTemp(key.getProjectId(), cached.getMediaId(), actor, "afv-cache-", ".mp4");
                try (var stream = Files.newInputStream(temp)) {
                    if (cached.getContentHash().equals(MediaProbe.digest(stream))) {
                        Files.move(temp, output, StandardCopyOption.REPLACE_EXISTING);
                        return true;
                    }
                }
            } catch (IOException broken) {
                log.warn("中间段不可读，重建镜头 {}", key.getShotId(), broken);
            } finally {
                helper.deleteQuietly(temp);
            }
        }
        segments.deleteById(cached.getId());
        return false;
    }

    public void save(RenderSegment key, CanvasActor actor, Path output) throws IOException {
        var clip = helper.ingestGuide(key.getProjectId(), output, "segment.mp4", "video/mp4", "render-segment",
                actor, ArtifactPurpose.PRE_PRODUCTION_GUIDE, MediaKind.VIDEO);
        key.setMediaId(clip.id());
        key.setContentHash(clip.content().contentHash());
        try {
            segments.insert(key);
        } catch (DuplicateKeyException race) {
            log.debug("并发任务已登记同一镜头段 {}", key.getShotId());
        }
    }
}
