package com.stonewu.fusion.service.editor;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.editor.EditorArtifact;
import com.stonewu.fusion.entity.editor.EditorJob;
import com.stonewu.fusion.mapper.editor.EditorArtifactMapper;
import com.stonewu.fusion.mapper.editor.EditorJobMapper;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.PROJECT;
import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
public class EditorJobs {
    private final EditorJobMapper jobs;
    private final EditorArtifactMapper artifacts;
    private final ArtifactCapacity capacity;
    private final ResourceReadRepository resources;
    private final EditorAccess access;
    private final EditorDocuments documents;
    private final EditorPayloads payloads;
    private final EditorCommands commands;
    private final CanvasJson json;

    private ObjectNode view(EditorJob job) {
        var node = json.object(Map.of("id", job.getId(), "state", job.getStateCode(),
                "revision", job.getStateVer(), "inputRevision", job.getInputRev()));
        if (job.getResultId() != null) {
            node.put("resultObjectId", job.getResultId());
        }
        if (job.getStateCode().equals("FAILED")) {
            node.put("errorCode", "INDEX_FAILED");
        }
        return node;
    }

    public Object start(Scope s, Analysis input) {
        String doc = access.session(s, true).getDocId();
        return commands.write(s, "analysis/" + doc, input, () -> access.action(s, doc, "analysis.request"), () -> {
            var snap = documents.snapshot(s, doc, input.revision());
            if (!snap.media().equals(List.of(input.source())) || !snap.subject().kind().equals("shot")) {
                throw invalid("请选择工程绑定的原片");
            }
            payloads.checkSource(s, input.source());
            var previous = jobs.selectOne(Wrappers.<EditorJob>lambdaQuery().eq(EditorJob::getDocId, doc)
                    .eq(EditorJob::getInputRev, input.revision()).in(EditorJob::getStateCode, "QUEUED", "RUNNING", "SUCCEEDED")
                    .orderByDesc(EditorJob::getCreatedAt).last("LIMIT 1"));
            if (previous != null) {
                return view(previous);
            }
            var job = EditorJob.builder().id(id()).docId(doc).projectId(s.project()).actorId(s.user())
                    .teamId(s.actor().teamId()).inputRev(input.revision()).stateCode("QUEUED")
                    .stateVer(1).leaseEpoch(0).projectEpoch(s.epoch()).createdAt(now()).build();
            jobs.insert(job);
            commands.documentEvent(job.getDocId(), "job.changed", job.getId(), 1);
            return view(job);
        });
    }

    private EditorJob require(Scope s, String id) {
        var job = jobs.selectById(id);
        if (job == null || job.getProjectId() != s.project()) {
            throw denied();
        }
        access.document(s, job.getDocId(), false);
        return job;
    }

    public Object get(Scope s, String id) {
        return view(require(s, id));
    }

    public Object list(Scope s, String docId, String after) {
        access.project(s, false);
        var rows = jobs.visible(s.project(), s.user(), docId, after);
        return EditorDocuments.page(rows, EditorJob::getId, this::view);
    }

    public Object cancel(Scope s, String id, Cancel input) {
        return commands.write(s, "cancel/" + id, input, () -> {
            var job = require(s, id);
            if (job.getActorId() != s.user()) {
                access.manager(s);
            }
        }, () -> {
            var job = require(s, id);
            if (!input.expectedRevision().equals(job.getStateVer()) || jobs.cancel(job) != 1) {
                throw conflict("分析任务已更新，请刷新后重试");
            }
            commands.documentEvent(job.getDocId(), "job.changed", id, job.getStateVer() + 1);
            return view(jobs.selectById(id));
        });
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public EditorJob claim() {
        var job = jobs.next();
        if (job == null) {
            return null;
        }
        jobs.claim(job.getId());
        return jobs.selectById(job.getId());
    }

    public Source renew(EditorJob job) {
        var s = new Scope(job.getProjectId(), new CanvasActor(job.getActorId(), job.getTeamId()), null, null, null);
        var project = access.project(s, true);
        access.document(s, job.getDocId(), false);
        if (!project.getEpoch().equals(job.getProjectEpoch())) {
            throw denied();
        }
        if (jobs.renew(job) != 1) {
            throw new CancellationException();
        }
        return documents.snapshot(s, job.getDocId(), job.getInputRev()).media().getFirst();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void complete(EditorJob job, String sha, int size) {
        if (sha != null) {
            resources.require(PROJECT, job.getProjectId(), true);
            capacity.reserve(job.getProjectId(), size, false);
            renew(job);
            var file = EditorArtifact.builder().id(id()).projectId(job.getProjectId()).docId(job.getDocId())
                    .authorId(job.getActorId()).purpose("analysis").mime("application/json").byteCount(size)
                    .partCount(1).digest(sha).ready(true).createdAt(now()).build();
            artifacts.insert(file);
            job.setResultId(file.getId());
        }
        job.setStateCode(sha == null ? "FAILED" : "SUCCEEDED");
        if (jobs.complete(job) != 1) {
            throw new CancellationException();
        }
        commands.documentEvent(job.getDocId(), "job.changed", job.getId(), job.getStateVer() + 1);
    }
}
