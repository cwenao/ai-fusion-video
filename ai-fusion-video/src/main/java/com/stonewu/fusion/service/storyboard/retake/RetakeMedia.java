package com.stonewu.fusion.service.storyboard.retake;

import com.stonewu.fusion.service.supervision.SupervisionException;
import java.util.function.Supplier;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaAccessPolicy;
import com.stonewu.fusion.service.media.MediaContentReader;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.MediaResourceQueries;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.storyboard.VideoEditGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static com.stonewu.fusion.service.storyboard.retake.RetakeDraft.*;
import static com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.Index;

@Component
@RequiredArgsConstructor
@Slf4j
class RetakeMedia {
    @Autowired
    private ArtifactProvenance provenance;

    private final MediaResourceQueries media;
    private final MediaAccessPolicy access;
    private final MediaContentReader reader;
    private final MediaIntakeService intake;
    private final RetakeFrames frames;
    private final VideoEditGuard guard;

    void requireMaster(Source source) {
        if (provenance.sourcePurpose(source.mediaId()) != ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT) {
            throw SupervisionException.invalid("试剪母版缺少正式成片凭据，请重新试剪");
        }
    }

    void requireEditableCandidates(Scope scope, Collection<Source> sources) {
        if (!sources.isEmpty()) {
            sources.forEach(source -> provenance.requireFinal(source.mediaId()));
            guard.requireEditableMedia(scope.projectId(), sources.stream().map(Source::mediaId).distinct().toList());
        }
    }

    Optional<Source> available(Scope scope, String id, MediaKind kind) {
        return media.visible(id, scope.actor()).filter(item -> Objects.equals(item.projectId(), scope.projectId())
                && item.content().kind() == kind && "READY".equals(item.state())).map(Source::of);
    }

    Source require(Scope scope, String id, MediaKind kind, boolean lock) {
        MediaResource resource = lock ? media.forUpdate(id, scope.actor()) : media.get(id, scope.actor());
        if (!Objects.equals(resource.projectId(), scope.projectId()) || resource.content().kind() != kind) {
            throw new BusinessException(403, "请选择本项目中类型匹配的原件");
        }
        access.ready(resource, scope.actor());
        if (kind == MediaKind.VIDEO) {
            provenance.requireFinal(resource.id());
        }
        return Source.of(resource);
    }

    void check(Scope scope, Source source, MediaKind kind, boolean lock) {
        if (!require(scope, source.mediaId(), kind, lock).equals(source)) {
            throw new BusinessException(409, "素材版本已变化，请重新选择");
        }
    }

    Path copy(Path directory, String name, Source source, CanvasActor actor, Runnable active) throws IOException {
        Path path = directory.resolve(name);
        reader.copy(source.mediaId(), actor, path, MediaIntakeService.MAX_RESULT_BYTES, active);
        return path;
    }

    // 调用方先校验当前项目权限与媒体版本。只复用该版本的解码索引，试剪仍独立核验原件和母版。
    @Cacheable(value = "retakeIndex", key = "#p1.mediaId() + ':' + #p1.version()", sync = true)
    public Index inspect(Scope scope, Source source) {
        return withFile(scope, source, file -> frames.inspect(file, () -> check(scope, source, MediaKind.VIDEO, false)));
    }

    Map<Integer, String> guides(Scope scope, Source base, List<Integer> indices, String key) {
        if (indices.isEmpty()) {
            return Map.of();
        }
        return withFile(scope, base, file -> {
            Map<Integer, String> result = new LinkedHashMap<>();
            var selected = frames.extract(file, indices, () -> check(scope, base, MediaKind.VIDEO, false));
            for (var entry : selected.entrySet()) {
                int index = entry.getKey();
                var image = intake.result(entry.getValue(), "衔接画面-" + index + ".png", "image/png",
                        "retake:" + key + ":" + index, scope.projectId(), scope.context(),
                        ArtifactPurpose.ANIMATIC_GUIDE_FRAME, Supplier::get);
                result.put(index, MediaReference.of(image.id()));
            }
            return result;
        });
    }

    private <T> T withFile(Scope scope, Source source, ReadFile<T> operation) {
        MediaIoBoundary.requireOutsideTransaction();
        try {
            Path directory = Files.createTempDirectory("retake-");
            try {
                Path file = copy(directory, "source", source, scope.actor(),
                        () -> check(scope, source, MediaKind.VIDEO, false));
                return operation.read(file);
            } finally {
                FileSystemUtils.deleteRecursively(directory);
            }
        } catch (IOException failure) {
            log.warn("无法读取修订素材 {}", source.mediaId(), failure);
            throw new BusinessException("无法解码素材，请检查视频文件及媒体处理服务");
        }
    }

    private interface ReadFile<T> {
        T read(Path file) throws IOException;
    }
}
