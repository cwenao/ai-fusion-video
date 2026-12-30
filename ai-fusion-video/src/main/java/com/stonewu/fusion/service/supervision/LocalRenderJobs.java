package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import java.util.Objects;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineRenderJobEntity;
import com.stonewu.fusion.entity.supervision.phase3a.MasteredEpisodeJobEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineRenderJobMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.MasteredEpisodeJobMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.AnimaticRenderRequest;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;

/** 作业表是持久队列。仅抢占和提交使用短事务，租约令牌隔离进程重启后的迟到写入。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LocalRenderJobs {
    private final ThreadPoolTaskExecutor localRenderExecutor;
    private final TimelineRenderJobMapper timeline;
    private final ObjectProvider<VocalProsodyAndAcousticService> readings;
    private final MasteredEpisodeJobMapper masters;
    private final ObjectProvider<AnimaticAndTimelineService> cuts;
    private final ObjectProvider<PerformanceSoundscapeMasteringService> mastering;
    private final ObjectProvider<ReactiveEventOutboxService> events;
    private final SupervisionPrincipalResolver principals;
    private final TransactionTemplate tx;
    private final CanvasJson json;
    private final Set<Claim> active = ConcurrentHashMap.newKeySet();

    public record Input(CanvasActor actor, Integer version, AnimaticRenderRequest animatic,
                        DeliverySnapshotService.Ticket ticket, boolean portrait, boolean sync,
                        ExecutionPrincipal principal, RenderAuthorization.Permit permit, Reading reading) {
        public Input(CanvasActor actor, Integer version, AnimaticRenderRequest animatic,
                     DeliverySnapshotService.Ticket ticket, boolean portrait, boolean sync,
                     ExecutionPrincipal principal, RenderAuthorization.Permit permit) {
            this(actor, version, animatic, ticket, portrait, sync, principal, permit, null);
        }
    }

    public record Reading(long episode, boolean video, int width, int height, String digest) {
    }

    public ExecutionPrincipal submittingPrincipal(long project, CanvasActor actor) {
        var binding = PrincipalScope.current();
        var principal = binding == null ? new ExecutionPrincipal(actor.userId(), actor.teamId(), null)
                : binding.principal();
        requireActor(principal, actor);
        return PrincipalScope.runWith(principal, null, () -> principals.require(project, true));
    }

    private void requireActor(ExecutionPrincipal principal, CanvasActor actor) {
        if (principal == null || principal.userId() != actor.userId() || !Objects.equals(principal.teamId(), actor.teamId())) {
            throw new SupervisionException(403, "ACCESS_DENIED", "请使用原提交身份重新提交渲染", Map.of());
        }
    }

    public record Status(long renderJobId, String renderKind, String status, String outputMediaId,
                         String errorCode, Boolean qcPassed) {
    }

    public Status read(long project, String kind, long id) {
        if ("MASTER".equals(kind)) {
            var job = masters.selectOne(Wrappers.<MasteredEpisodeJobEntity>query().eq("project_id", project).eq("id", id));
            if (job != null) {
                return new Status(id, kind, job.getStatus(), job.getMasteredVideoMediaId(), job.getErrorMessage(),
                        Integer.valueOf(1).equals(job.getQcPassed()));
            }
        } else if (Set.of("ANIMATIC_2D", "ROUGH_CUT", "TABLE_READ").contains(kind)) {
            var job = timeline.selectOne(Wrappers.<TimelineRenderJobEntity>query().eq("project_id", project)
                    .eq("render_kind", kind).eq("id", id));
            if (job != null) {
                return new Status(id, kind, job.getStatus(), job.getOutputMediaId(), job.getErrorMessage(), null);
            }
        } else {
            throw SupervisionException.invalid("请选择渲染类型");
        }
        throw SupervisionException.notFound("未找到渲染作业");
    }

    public record Claim(long project, String kind, long id, String token) {
        boolean master() {
            return "MASTER".equals(kind);
        }

        public <T> UpdateWrapper<T> fence() {
            return Wrappers.<T>update().eq("project_id", project).eq("id", id).eq("status", "RUNNING")
                    .eq("render_attempt_id", token).gt("lease_until", LocalDateTime.now());
        }
    }

    public void submit(long project, String kind, long id) {
        var claim = new Claim(project, kind, id, UUID.randomUUID().toString());
        try {
            localRenderExecutor.execute(() -> execute(claim));
        } catch (RejectedExecutionException busy) {
            // 保留持久排队状态，下一轮调度重新投递，禁止在调用线程执行。
            log.info("本地渲染池繁忙，保留排队作业 {} {}", kind, id);
        }
    }

    private <T> UpdateWrapper<T> acquire(Claim c) {
        var now = LocalDateTime.now();
        return Wrappers.<T>update().eq("id", c.id()).eq("project_id", c.project())
                .and(q -> q.eq("status", "QUEUED").or(w -> w.eq("status", "RUNNING").le("lease_until", now)))
                .set("status", "RUNNING").set("render_attempt_id", c.token()).set("lease_until", now.plusMinutes(2));
    }

    private void execute(Claim c) {
        int changed = c.master() ? masters.update(null, acquire(c)) : timeline.update(null, acquire(c));
        if (changed != 1) {
            return;
        }
        active.add(c);
        try {
            var master = c.master() ? masters.selectById(c.id()) : null;
            var cut = c.master() ? null : timeline.selectById(c.id());
            var input = json.read(c.master() ? master.getRequestJson() : cut.getRequestJson(), Input.class);
            requireActor(input.principal(), input.actor());
            if (input.actor().userId() != (c.master() ? master.getActorId() : cut.getActorId())) {
                throw SupervisionException.invalid("渲染作业提交身份不匹配");
            }
            PrincipalScope.runWith(input.principal(), null, () -> {
                principals.require(c.project(), true);
                if (c.master()) {
                    mastering.getObject().runMaster(c, input, master);
                } else if ("TABLE_READ".equals(c.kind())) {
                    readings.getObject().runTableRead(c, input);
                } else {
                    cuts.getObject().runCut(c, input, cut.getManifestId());
                }
                return null;
            });
        } catch (RuntimeException ex) {
            String code = ex instanceof SupervisionException error ? error.getErrorCode() : "RENDER_FAILED";
            log.warn("渲染失败 {} {} {}", c.kind(), c.id(), code, ex);
            tx.executeWithoutResult(ignored -> {
                int affected = c.master() ? masters.update(null, failed(c, code)) : timeline.update(null, failed(c, code));
                if (affected == 1) {
                    notifyTerminal(c, "FAILED");
                }
            });
        } finally {
            active.remove(c);
        }
    }

    private <T> UpdateWrapper<T> failed(Claim c, String code) {
        var failure = c.<T>fence().set("status", "FAILED").set("error_message", code);
        if ("TABLE_READ".equals(c.kind())) {
            failure.set("request_digest", null);
        }
        return failure;
    }

    public void completed(Claim c, int affected) {
        if (affected != 1) {
            throw new DeliverySnapshotService.Stale();
        }
        // 同一写回事务中检查成员权限和 MCP 撤权，失败则回滚成片、清单、令牌消费与事件。
        principals.require(c.project(), true);
        notifyTerminal(c, "COMPLETED");
    }

    private void notifyTerminal(Claim c, String state) {
        events.getObject().publishEvent(c.project(), null, Phase2bEventTypes.RENDER_TERMINAL, c.kind(), c.id(),
                Map.of("renderJobId", c.id(), "renderKind", c.kind(), "status", state));
    }

    private <T> QueryWrapper<T> queued() {
        return Wrappers.<T>query().isNotNull("request_json").and(q -> q.eq("status", "QUEUED")
                .or(w -> w.eq("status", "RUNNING").le("lease_until", LocalDateTime.now())))
                .orderByAsc("id").last("LIMIT 8");
    }

    @Scheduled(fixedDelay = 20000, initialDelay = 20000)
    public void recover() {
        for (var c : active) {
            var until = LocalDateTime.now().plusMinutes(2);
            if (c.master()) {
                masters.update(null, c.<MasteredEpisodeJobEntity>fence().set("lease_until", until));
            } else {
                timeline.update(null, c.<TimelineRenderJobEntity>fence().set("lease_until", until));
            }
        }
        for (var job : timeline.selectList(this.<TimelineRenderJobEntity>queued())) {
            submit(job.getProjectId(), job.getRenderKind(), job.getId());
        }
        for (var job : masters.selectList(this.<MasteredEpisodeJobEntity>queued())) {
            submit(job.getProjectId(), "MASTER", job.getId());
        }
    }
}
