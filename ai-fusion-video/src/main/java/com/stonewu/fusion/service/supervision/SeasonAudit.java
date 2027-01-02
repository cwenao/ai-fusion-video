package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.supervision.DeliverySnapshot;
import com.stonewu.fusion.entity.supervision.director.DirectorAudit;
import com.stonewu.fusion.entity.supervision.phase3a.MasteredEpisodeJobEntity;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.system.UserMapper;
import org.springframework.transaction.annotation.Isolation;
import com.stonewu.fusion.mapper.supervision.DeliverySnapshotMapper;
import com.stonewu.fusion.mapper.supervision.director.DirectorAuditMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.MasteredEpisodeJobMapper;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.phase4b.Phase4bOwnershipHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class SeasonAudit {
    private final DirectorAuditLog log;
    private final DirectorAuditMapper events;
    private final MasteredEpisodeJobMapper masters;
    private final DeliverySnapshotMapper snapshots;
    private final MediaResourceMapper media;
    private final CanvasJson json;
    private final SeasonCockpit cockpit;
    private final CanvasActorResolver actors;
    private final CanvasAccessPolicy access;
    private final Phase4bOwnershipHelper boards;
    private final ProjectMapper projects;
    private final UserMapper users;

    public enum Action {
        ACTIVE_START, ACTIVE_STOP, BLIND_START, BLIND_SIGN, BLIND_ABORT
    }

    public record Event(Action action, Long jobId, String digest, Double playbackRate) {
    }

    public record Review(String status, Long jobId, String mediaId, Integer durationMs, boolean qcPassed,
                         String digest, Long reviewer, LocalDateTime signedAt) {
    }

    public record Timing(Long wallClockMs, Long activeMs, boolean activeWithinLimit, boolean wallWithinLimit) {
    }

    public record EpisodeAudit(long episodeId, Timing timing, Review review) {
    }

    public record Export(List<EpisodeAudit> episodes, Timing timing, long externalMcpCalls, boolean mcpWithinLimit,
                         long reviewed, boolean allTenReviewed, SeasonCockpit.Modality modality,
                         SeasonCockpit.Billing billing, List<DirectorAudit> chain) {
    }

    private static String operation(Action action, String digest) {
        return action.name() + "_" + Base64.getUrlEncoder().withoutPadding().encodeToString(HexFormat.of().parseHex(digest));
    }

    private Review review(long project, long episode, List<DirectorAudit> history) {
        var job = masters.selectOne(Wrappers.<MasteredEpisodeJobEntity>query().eq("project_id", project)
                .eq("episode_id", episode).eq("status", "COMPLETED").orderByDesc("id").last("LIMIT 1"));
        if (job == null) {
            return new Review("MISSING", null, null, null, false, null, null, null);
        }
        var file = media.selectById(job.getMasteredVideoMediaId());
        var latest = snapshots.selectOne(Wrappers.<DeliverySnapshot>query().eq("project_id", project)
                .eq("episode_id", episode).orderByDesc("snapshot_version").last("LIMIT 1"));
        if (file == null || !Objects.equals(file.getProjectId(), project) || file.getContentHash() == null
                || latest == null || !"DELIVERED".equals(latest.getStatus()) || job.getRequestJson() == null
                || !latest.getSnapshotDigest().equals(json.read(job.getRequestJson(), JsonNode.class)
                        .at("/ticket/snapshotDigest").textValue())) {
            return new Review("STALE", job.getId(), null, job.getDurationMs(), false, null, null, null);
        }
        String digest = json.hash(List.of(job.getId(), file.getContentHash(), latest.getSnapshotDigest()));
        boolean passed = Integer.valueOf(1).equals(job.getQcPassed()) && job.getDurationMs() != null && job.getDurationMs() > 0;
        var reviewEvent = history.stream().filter(e -> e.getSubjectId() == episode
                && e.getOperation().equals(operation(Action.BLIND_SIGN, digest))).findFirst().orElse(null);
        return new Review(!passed ? "QC_FAILED" : reviewEvent == null ? "PENDING" : "VERIFIED", job.getId(),
                file.getId(), job.getDurationMs(), passed, digest, reviewEvent == null ? null : reviewEvent.getActorId(),
                reviewEvent == null ? null : reviewEvent.getCreatedAt());
    }

    private List<DirectorAudit> chain(long project) {
        return events.selectList(Wrappers.<DirectorAudit>query().eq("project_id", project).orderByAsc("id"));
    }

    private DirectorAudit latestBlindEvent(long actor) {
        return events.selectOne(Wrappers.<DirectorAudit>lambdaQuery()
                .eq(DirectorAudit::getActorId, actor).likeRight(DirectorAudit::getOperation, "BLIND_")
                .orderByDesc(DirectorAudit::getId).last("LIMIT 1"));
    }

    private boolean stillPending(DirectorAudit prior) {
        if (prior == null || !prior.getOperation().startsWith("BLIND_START_")) {
            return false;
        }
        var current = review(prior.getProjectId(), prior.getSubjectId(), chain(prior.getProjectId()));
        return "PENDING".equals(current.status())
                && prior.getOperation().equals(operation(Action.BLIND_START, current.digest()));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void record(long project, long episode, Event event) {
        CompliancePolicyService.human();
        var actor = actors.current();
        access.requireProjectManager(project, actor);
        boolean blind = event.action() == Action.BLIND_START || event.action() == Action.BLIND_SIGN
                || event.action() == Action.BLIND_ABORT;
        if (blind && users.lockEnabled(actor.userId()) == null) {
            throw CompliancePolicyService.denied();
        }
        projects.lockActive(project);
        var ep = boards.requireOwnedStoryboardEpisode(project, episode);
        var history = chain(project);
        if (event.action() == null) {
            throw SupervisionException.invalid("请选择审片操作");
        }
        var own = history.stream().filter(e -> e.getActorId() == actor.userId()).toList();
        if (event.action() == Action.ACTIVE_START || event.action() == Action.ACTIVE_STOP) {
            var prior = own.stream().filter(e -> e.getOperation().startsWith("ACTIVE_")).toList();
            boolean active = !prior.isEmpty() && prior.getLast().getOperation().equals("ACTIVE_START");
            if (active == (event.action() == Action.ACTIVE_START) || active && prior.getLast().getSubjectId() != episode) {
                throw SupervisionException.invalid("请核对当前计时分集");
            }
            log.append(project, episode, event.action().name(), actor.userId(), ep.getVersion());
            return;
        }
        var target = review(project, episode, history);
        if (!target.qcPassed() || !target.jobId().equals(event.jobId()) || !target.digest().equals(event.digest())
                || event.action() != Action.BLIND_ABORT && !Double.valueOf(1).equals(event.playbackRate())
                || target.reviewer() != null) {
            throw new DeliverySnapshotService.Stale();
        }
        var prior = latestBlindEvent(actor.userId());
        if (event.action() == Action.BLIND_START) {
            if (stillPending(prior)) {
                throw new SupervisionException(409, "BLIND_REVIEW_IN_PROGRESS", "请先签署或放弃正在审看的分集", Map.of());
            }
        } else if (prior == null || prior.getProjectId() != project || prior.getSubjectId() != episode
                || !prior.getOperation().equals(operation(Action.BLIND_START, target.digest()))) {
            throw new SupervisionException(409, "BLIND_REVIEW_NOT_ACTIVE", "请先开始本集盲审", Map.of());
        } else if (event.action() == Action.BLIND_SIGN
                && Duration.between(prior.getCreatedAt(), LocalDateTime.now()).toMillis() < target.durationMs()) {
            throw SupervisionException.invalid("请按原速看完整集后签署");
        }
        log.append(project, episode, operation(event.action(), target.digest()), actor.userId(), ep.getVersion());
    }

    static Timing timing(List<DirectorAudit> events, long activeLimitMs, LocalDateTime now) {
        var starts = new HashMap<Long, LocalDateTime>();
        long total = 0;
        boolean measured = false;
        for (var event : events) {
            if ("ACTIVE_START".equals(event.getOperation())) {
                starts.put(event.getActorId(), event.getCreatedAt());
                measured = true;
            } else if ("ACTIVE_STOP".equals(event.getOperation())) {
                total += Duration.between(starts.remove(event.getActorId()), event.getCreatedAt()).toMillis();
            }
        }
        for (var start : starts.values()) {
            total += Duration.between(start, now).toMillis();
        }
        Long wall = events.isEmpty() ? null : Duration.between(events.getFirst().getCreatedAt(),
                starts.isEmpty() ? events.getLast().getCreatedAt() : now).toMillis();
        return new Timing(wall, measured ? total : null, measured && total <= activeLimitMs,
                wall != null && wall <= 480L * 60_000);
    }

    @Transactional(readOnly = true)
    public Export export(long project) {
        access.requireProjectManager(project, actors.current());
        var pulse = cockpit.pulse(project);
        var history = chain(project);
        var now = LocalDateTime.now();
        var result = pulse.episodes().stream().map(ep -> {
            var own = history.stream().filter(e -> e.getSubjectId() == ep.episodeId()
                    && (e.getOperation().startsWith("ACTIVE_") || e.getOperation().startsWith("BLIND_"))).toList();
            return new EpisodeAudit(ep.episodeId(), timing(own, 30L * 60_000, now), review(project, ep.episodeId(), history));
        }).toList();
        long reviewed = result.stream().filter(e -> "VERIFIED".equals(e.review().status())).count();
        long calls = history.stream().filter(e -> "EXTERNAL_MCP".equals(e.getOperation())).count();
        return new Export(result, timing(history, 300L * 60_000, now), calls, calls <= 80, reviewed,
                reviewed == result.size() && reviewed == 10, pulse.modality(), pulse.billing(), history);
    }
}
