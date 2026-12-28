package com.stonewu.fusion.service.generation.audio;

import com.fasterxml.jackson.databind.JsonNode;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.generation.AudioTask;
import com.stonewu.fusion.entity.supervision.ChargeReservation;
import com.stonewu.fusion.entity.supervision.TtsFailoverAudition;
import com.stonewu.fusion.mapper.execution.ExecutionCoordinationMapper;
import com.stonewu.fusion.mapper.generation.AudioTaskMapper;
import com.stonewu.fusion.mapper.supervision.ChargeReservationMapper;
import com.stonewu.fusion.mapper.supervision.TtsFailoverAuditionMapper;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.MediaResourceQueries;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.FormalAdmissionService;
import com.stonewu.fusion.service.supervision.ShotExecutionCompiler;
import com.stonewu.fusion.service.supervision.SupervisionApproval;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.Arrays;

@Service
@RequiredArgsConstructor
public class DialogueAuditions {
    private final TtsFailoverAuditionMapper approvals;
    private final AudioTaskMapper tasks;
    private final ChargeReservationMapper ledger;
    private final ExecutionCoordinationMapper clock;
    private final ChargeLedgerService charges;
    private final CanvasAccessPolicy access;
    private final CanvasActorResolver actors;
    private final CanvasJson json;
    private final MediaResourceQueries media;
    private final FormalAdmissionService admission;
    private final ShotExecutionCompiler compiler;

    public record Approval(long shotId, String auditionTaskId, LocalDateTime expiresAt) {
    }

    @Transactional
    public long approve(long project, Approval approval) {
        charges.lockDispatch();
        var actor = actors.current();
        SupervisionApproval.requireManager(access.canManageProject(project, actor));
        if (PrincipalScope.current() != null) {
            throw new BusinessException(403, "请在站内确认试听授权");
        }
        var sample = tasks.selectById(approval.auditionTaskId());
        if (sample == null || !Long.valueOf(project).equals(sample.getProjectId()) || sample.getShotId() != null
                || !"COMPLETED".equals(sample.getState()) || !backup(sample)
                || approval.expiresAt() == null || !approval.expiresAt().isAfter(clock.now())) {
            throw new BusinessException(409, "请选择本项目已完成的备援试听及有效授权时间");
        }
        var result = json.read(sample.getResultJson(), AudioTaskData.Result.class);
        var clip = media.get(MediaReference.id(result.audio().getFirst()), actor);
        var shot = admission.owned(project, approval.shotId());
        var input = json.read(sample.getInputJson(), AudioTaskData.Input.class);
        var bound = compiler.voice(compiler.compile(project, shot.getId(), false), shot.getDialogue(), input.voice());
        if (!Long.valueOf(project).equals(clip.projectId()) || clip.content().kind() != MediaKind.AUDIO
                || !"READY".equals(clip.state()) || !input.voice().equals(bound.voice())) {
            throw new BusinessException(409, "请核对镜头声线与试听音频");
        }
        var row = new TtsFailoverAudition();
        row.setProjectId(project);
        row.setShotId(shot.getId());
        row.setPrimaryProvider("google");
        row.setBackupProvider("openai_compatible");
        row.setModelId(sample.getModelId());
        row.setVoiceDigest(digest(sample, bound));
        row.setAuditionMediaId(clip.id());
        row.setAuthorizedBy(actor.userId());
        row.setStatus("APPROVED");
        row.setExpiresAt(approval.expiresAt());
        approvals.insert(row);
        return row.getId();
    }

    private boolean backup(AudioTask task) {
        String platform = json.read(task.getApiRouteJson(), AudioTaskData.Route.class).platform();
        return DialogueTtsProvider.backupPlatform(platform);
    }

    private String digest(AudioTask task, AudioTaskData.Input input) {
        return json.hash(Arrays.asList(task.getApiConfigId(), json.read(task.getApiRouteJson(), JsonNode.class),
                json.read(task.getModelSnapshotJson(), JsonNode.class),
                input.compiledDigest(), input.voice()));
    }

    public void require(AudioTask task, AudioTaskData.Input input) {
        if (!backup(task)) {
            return;
        }
        if (!approvals.exists(Wrappers.<TtsFailoverAudition>lambdaQuery()
                .eq(TtsFailoverAudition::getProjectId, task.getProjectId())
                .eq(TtsFailoverAudition::getShotId, task.getShotId())
                .eq(TtsFailoverAudition::getModelId, task.getModelId())
                .eq(TtsFailoverAudition::getVoiceDigest, digest(task, input))
                .eq(TtsFailoverAudition::getPrimaryProvider, "google")
                .eq(TtsFailoverAudition::getBackupProvider, "openai_compatible")
                .eq(TtsFailoverAudition::getStatus, "APPROVED").gt(TtsFailoverAudition::getExpiresAt, clock.now()))) {
            throw new BusinessException(403, "请先完成当前镜头的备援声线试听授权");
        }
        var prior = ledger.selectOne(Wrappers.<ChargeReservation>lambdaQuery()
                .eq(ChargeReservation::getProjectId, task.getProjectId())
                .eq(ChargeReservation::getTargetKey, "dialogue:" + task.getShotId())
                .ne(ChargeReservation::getSubmissionKey, task.getId())
                .orderByDesc(ChargeReservation::getId).last("LIMIT 1"));
        if (prior == null || !("RELEASED".equals(prior.getStatus())
                || "SETTLED".equals(prior.getStatus()) && Integer.valueOf(0).equals(prior.getActualUnits()))) {
            throw new BusinessException(409, "请先确认原配音订单未扣费");
        }
    }
}
