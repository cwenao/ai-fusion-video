package com.stonewu.fusion.service.editor;

import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.mapper.editor.EditorArtifactMapper;
import com.stonewu.fusion.mapper.editor.EditorArtifactMapper.Candidate;
import com.stonewu.fusion.mapper.editor.EditorProjectMapper;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.stonewu.fusion.service.editor.EditorProtocol.now;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.editor.pilot-projects")
public class ArtifactMaintenance {
    private final ArtifactFiles files;
    private final ArtifactCapacity capacity;
    private final EditorProjectMapper projects;
    private final EditorArtifactMapper artifacts;
    private final EditorPayloads payloads;

    @Value("${app.editor.unbound-retention-days:0}")
    private int retentionDays;

    private final AtomicBoolean collecting = new AtomicBoolean();

    @Value("${app.editor.pilot-projects}")
    private Set<Long> pilots;

    @Scheduled(initialDelay = 300000, fixedDelay = 3600000)
    public void schedule() {
        if (collecting.compareAndSet(false, true)) {
            Thread.startVirtualThread(() -> {
                try {
                    for (long project : pilots) {
                        try {
                            if (projects.selectById(project) != null) {
                                sweep(project);
                            }
                        } catch (IOException | RuntimeException failure) {
                            log.warn("工程暂存回收失败 [project={}]", project, failure);
                        }
                    }
                } finally {
                    collecting.set(false);
                }
            });
        }
    }

    public void sweep(long project) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var cutoff = now().minusHours(24);
        int expired = capacity.expire(project, cutoff);
        int released = retentionDays > 0 ? release(project, now().minusDays(retentionDays)) : 0;
        int removed = files.collect(project, cutoff.toInstant(ZoneOffset.UTC));
        log.info("工程暂存回收 [project={}, expired={}, released={}, removed={}]", project, expired, released, removed);
    }

    private int release(long project, LocalDateTime cutoff) throws IOException {
        String after = null;
        int released = 0;
        do {
            var page = artifacts.unbound(project, cutoff, now(), after, null);
            if (page.isEmpty()) {
                break;
            }
            var sources = new HashMap<String, Set<String>>();
            var checked = new HashSet<Candidate>();
            for (var row : page) {
                if (row.purpose().equals("truman")) {
                    var ids = sources.get(row.headDigest());
                    if (ids == null) {
                        ids = sourceIds(project, row.headDigest());
                        sources.put(row.headDigest(), ids);
                    }
                    if (ids.contains(row.id())) {
                        continue;
                    }
                }
                checked.add(row);
                if (released + checked.size() == 128) {
                    break;
                }
            }
            if (!checked.isEmpty()) {
                released += capacity.release(project, cutoff, checked);
            }
            if (page.size() < 128) {
                break;
            }
            after = page.getLast().id();
        } while (released < 128);
        return released;
    }

    // TrumanWorkspace 首次导入限定同工程，后续版本禁止移除或更换原件。
    // 因此上传工程的最新版本包含所有已引用的场景和模型，分支及分享沿用这些引用。
    private Set<String> sourceIds(long project, String digest) throws IOException {
        var root = payloads.parse(files.read(project, digest));
        var ids = new HashSet<String>();
        if (root.has("truman")) {
            var pack = root.get("truman");
            var models = pack.required("models");
            if (!models.isArray()) {
                throw new IOException("工程模型清单损坏，无法核对引用");
            }
            ids.add(sourceId(pack.required("scene")));
            if (pack.has("library")) {
                ids.add(sourceId(pack.get("library")));
            }
            for (var model : models) {
                ids.add(sourceId(model));
            }
        }
        return ids;
    }

    private String sourceId(JsonNode file) throws IOException {
        var id = file.required("objectId");
        if (!id.isTextual() || id.asText().isBlank()) {
            throw new IOException("工程原件编号损坏，无法核对引用");
        }
        return id.asText();
    }
}
