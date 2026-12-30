package com.stonewu.fusion.service.generation.audio;

import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.service.supervision.SupervisionException;
import java.util.Map;
import java.util.Objects;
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

    public record Approval(long shotId, String auditionTaskId, LocalDateTime expiresAt, String sourceVoice) {
        public Approval(long shotId, String auditionTaskId, LocalDateTime expiresAt) {
            this(shotId, auditionTaskId, expiresAt, null);
        }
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
                || !"COMPLETED".equals(sample.getState()) || !tts(sample)
                || approval.expiresAt() == null || !approval.expiresAt().isAfter(clock.now())) {
            throw new BusinessException(409, "请选择本项目已完成的备援试听及有效授权时间");
        }
        var result = json.read(sample.getResultJson(), AudioTaskData.Result.class);
        var clip = media.get(MediaReference.id(result.audio().getFirst()), actor);
        var shot = admission.owned(project, approval.shotId());
        var input = json.read(sample.getInputJson(), AudioTaskData.Input.class);
        var compiled = compiler.compile(project, shot.getId(), false);
        String source = approval.sourceVoice() == null ? input.voice() : approval.sourceVoice();
        var bound = compiler.voice(compiled, shot.getDialogue(), source);
        if (!Long.valueOf(project).equals(clip.projectId()) || clip.content().kind() != MediaKind.AUDIO
                || !"READY".equals(clip.state()) || input.voice() == null || !source.equals(bound.voice()) || bound.sampleMediaId() != null) {
            throw new BusinessException(409, "请核对镜头声线与试听音频");
        }
        var row = new TtsFailoverAudition();
        row.setProjectId(project);
        row.setShotId(shot.getId());
        row.setPrimaryProvider("voice-cast");
        row.setBackupProvider(platform(sample));
        row.setAuthorizedAt(clock.now());
        row.setVoiceCastId(cast(compiled, source));
        row.setSourceVoice(source);
        row.setTargetVoice(input.voice());
        row.setLanguageCode(language(sample));
        row.setModelVersion(version(sample));
        row.setAuditionMediaDigest(clip.content().contentHash());
        row.setModelId(sample.getModelId());
        row.setVoiceDigest(scope(sample, source, row.getVoiceCastId()));
        row.setAuditionMediaId(clip.id());
        row.setAuthorizedBy(actor.userId());
        row.setStatus("APPROVED");
        row.setExpiresAt(approval.expiresAt());
        approvals.insert(row);
        return row.getId();
    }

    private String platform(AudioTask task) {
        return json.read(task.getApiRouteJson(), AudioTaskData.Route.class).platform();
    }

    private AiModel model(AudioTask task) {
        return json.read(task.getModelSnapshotJson(), AiModel.class);
    }

    private boolean tts(AudioTask task) {
        var code = model(task).getCode();
        return code.contains("tts") || code.startsWith("speech-02-");
    }

    private String language(AudioTask task) {
        return json.read(model(task).getConfig(), JsonNode.class).path("language").asText("zh-CN");
    }

    private String version(AudioTask task) {
        var model = model(task);
        return json.read(model.getConfig(), JsonNode.class).path("modelVersion").asText(model.getCode());
    }

    static Long cast(ShotExecutionCompiler.Compilation compiled, String source) {
        return compiled.voices().stream().filter(v -> v.getVoiceCode().equals(source)).map(v -> v.getId())
                .findFirst().orElse(null);
    }

    private String scope(AudioTask task, String source, Long cast) {
        return json.hash(Arrays.asList(task.getApiConfigId(), json.read(task.getApiRouteJson(), JsonNode.class),
                model(task).getCode(), version(task), language(task), source, cast));
    }

    private SupervisionException unapproved() {
        return new SupervisionException(403, "VOICE_CAST_EQUIVALENT_UNAPPROVED", "请先试听并批准等效声线", Map.of());
    }

    private TtsFailoverAudition mapping(AudioTask task, String source) {
        return approvals.selectOne(Wrappers.<TtsFailoverAudition>lambdaQuery()
                .eq(TtsFailoverAudition::getProjectId, task.getProjectId())
                .eq(TtsFailoverAudition::getModelId, task.getModelId())
                .eq(TtsFailoverAudition::getLanguageCode, language(task))
                .eq(TtsFailoverAudition::getModelVersion, version(task))
                .eq(TtsFailoverAudition::getVoiceDigest, scope(task, source, task.getVoiceCastId()))
                .eq(TtsFailoverAudition::getStatus, "APPROVED").gt(TtsFailoverAudition::getExpiresAt, clock.now())
                .orderByDesc(TtsFailoverAudition::getId).last("LIMIT 1"));
    }

    public void bindRetry(AudioTask task, AudioTask original, AudioTaskData.Input input) {
        task.setRetryOf(original.getId());
        String source = original.getSourceVoice() == null ? input.voice() : original.getSourceVoice();
        task.setSourceVoice(source);
        if (!Objects.equals(task.getModelId(), original.getModelId())
                || !Objects.equals(task.getApiConfigId(), original.getApiConfigId())
                || !version(task).equals(version(original)) || !language(task).equals(language(original))) {
            var approved = mapping(task, source);
            if (approved == null || input.sampleMediaId() != null || !language(task).equals(language(original))) {
                throw unapproved();
            }
            task.setInputJson(json.write(new AudioTaskData.Input(input.text(), input.media(), approved.getTargetVoice(),
                    input.speechRate(), input.emotion(), null, input.compiledDigest(), input.directorInstructions())));
        } else {
            task.setInputJson(original.getInputJson());
        }
    }

    private String digest(AudioTask task, AudioTaskData.Input input) {
        return json.hash(Arrays.asList(task.getApiConfigId(), json.read(task.getApiRouteJson(), JsonNode.class),
                json.read(task.getModelSnapshotJson(), JsonNode.class),
                input.compiledDigest(), input.voice()));
    }

    public void require(AudioTask task, AudioTaskData.Input input) {
        var previous = task.getRetryOf() == null ? null : tasks.selectById(task.getRetryOf());
        if (task.getRetryOf() != null && previous == null) {
            throw unapproved();
        }
        boolean changed = previous != null && (!previous.getModelId().equals(task.getModelId())
                || !previous.getApiConfigId().equals(task.getApiConfigId())
                || !version(task).equals(version(previous)) || !language(task).equals(language(previous)));
        boolean openAi = DialogueTtsProvider.backupPlatform(platform(task)) && !model(task).getCode().startsWith("speech-02-");
        var prior = lastOrder(task);
        if (!openAi && !changed && previous == null) {
            if (prior == null) {
                return;
            }
            var original = tasks.selectById(prior.getSubmissionKey());
            if (original == null) {
                throw unapproved();
            }
            if (original.getModelId().equals(task.getModelId()) && original.getApiConfigId().equals(task.getApiConfigId())
                    && language(task).equals(language(original)) && version(task).equals(version(original))) {
                return;
            }
            changed = true;
        }
        String source = task.getSourceVoice() == null ? input.voice() : task.getSourceVoice();
        if (openAi || changed || !Objects.equals(source, input.voice())) {
            var row = mapping(task, source);
            if (row == null) {
                if (changed || !openAi || !legacy(task, input)) {
                    throw unapproved();
                }
            } else if (!input.voice().equals(row.getTargetVoice()) || row.getAuditionMediaDigest() == null) {
                throw unapproved();
            }
        }
        if (prior == null || previous != null && !previous.getId().equals(prior.getSubmissionKey())
                || !("RELEASED".equals(prior.getStatus())
                || "SETTLED".equals(prior.getStatus()) && Integer.valueOf(0).equals(prior.getActualUnits()))) {
            throw new BusinessException(409, "请先确认原配音订单未扣费");
        }
    }

    private ChargeReservation lastOrder(AudioTask task) {
        return ledger.selectOne(Wrappers.<ChargeReservation>lambdaQuery()
                .eq(ChargeReservation::getProjectId, task.getProjectId())
                .eq(ChargeReservation::getTargetKey, "dialogue:" + task.getShotId())
                .ne(ChargeReservation::getSubmissionKey, task.getId())
                .orderByDesc(ChargeReservation::getId).last("LIMIT 1"));
    }

    private boolean legacy(AudioTask task, AudioTaskData.Input input) {
        return approvals.exists(Wrappers.<TtsFailoverAudition>lambdaQuery()
                .eq(TtsFailoverAudition::getProjectId, task.getProjectId())
                .eq(TtsFailoverAudition::getShotId, task.getShotId())
                .eq(TtsFailoverAudition::getModelId, task.getModelId())
                .isNull(TtsFailoverAudition::getLanguageCode)
                .eq(TtsFailoverAudition::getVoiceDigest, digest(task, input))
                .eq(TtsFailoverAudition::getPrimaryProvider, "google")
                .eq(TtsFailoverAudition::getBackupProvider, "openai_compatible")
                .eq(TtsFailoverAudition::getStatus, "APPROVED").gt(TtsFailoverAudition::getExpiresAt, clock.now()));
    }
}
