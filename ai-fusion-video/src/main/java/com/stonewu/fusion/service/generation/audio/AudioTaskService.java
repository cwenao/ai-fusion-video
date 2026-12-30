package com.stonewu.fusion.service.generation.audio;

import com.stonewu.fusion.service.supervision.ComplianceLexicon;
import com.stonewu.fusion.service.supervision.ShotExecutionCompiler;
import com.stonewu.fusion.service.generation.job.PaidDispatchService;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.DispatchGuard;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import cn.hutool.core.bean.BeanUtil;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.generation.AudioTask;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.service.generation.GenerationModelCapabilityService;
import com.stonewu.fusion.service.ai.AiModelService;
import com.stonewu.fusion.service.ai.ApiConfigService;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.MediaResourceQueries;
import com.stonewu.fusion.service.media.model.MediaKind;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class AudioTaskService {
    private final ComplianceLexicon lexicon;

    @Autowired
    private ShotExecutionCompiler executionCompiler;

    @Autowired
    private DispatchGuard dispatchGuard;

    private final PaidDispatchService paid;
    private final CanvasAccessPolicy access;
    private final AudioTaskRepository tasks;
    private final AiModelService models;
    private final ApiConfigService configs;
    private final MediaResourceQueries media;
    private final CanvasJson json;
    private final GenerationModelCapabilityService capabilities;

    @CacheEvict(value = "audioGenerationTasks", allEntries = true)
    public AudioTaskData.View create(AudioTaskData.Create request, CanvasActor actor) {
        if (request.input().sampleMediaId() != null || request.input().directorInstructions() != null) {
            throw new BusinessException("请通过镜头角色绑定参考样音");
        }
        return enqueue(prepare(request, actor, null, null, ArtifactPurpose.TABLE_READ_VOICE_SAMPLE), actor);
    }

    public AudioTask prepareDialogue(AudioTaskData.Create request, CanvasActor actor,
                                              long shot, int version, ArtifactPurpose purpose) {
        var compiled = executionCompiler.compile(request.projectId(), shot, false);
        var input = executionCompiler.voice(compiled, request.input().text(), request.input().voice());
        var task = prepare(new AudioTaskData.Create(request.modelId(), request.requestId(), input, request.projectId(),
                request.productionRunId(), request.runEpoch()), actor, shot, version, purpose);
        if (task.getCreateTime() == null) {
            tasks.bindCast(task, compiled, input);
        }
        return task;
    }

    public AudioTask prepareRetry(long project, long shot, int version, long modelId, String requestId,
                                  String text, String provider, String modelCode, CanvasActor actor) {
        var existing = tasks.findRequest(actor.userId(), requestId);
        if (existing != null) {
            if (existing.getRetryOf() == null || !Long.valueOf(project).equals(existing.getProjectId())
                    || !Long.valueOf(shot).equals(existing.getShotId()) || !Long.valueOf(modelId).equals(existing.getModelId())
                    || !Objects.equals(actor.teamId(), existing.getTeamId())) {
                throw new BusinessException(409, "配音重试请求不一致");
            }
            return existing;
        }
        var original = tasks.original(project, shot, actor);
        var old = json.read(original.getInputJson(), AudioTaskData.Input.class);
        if (!provider.equals("api:" + original.getApiConfigId())
                || !modelCode.equals(json.read(original.getModelSnapshotJson(), AiModel.class).getCode())
                || !original.getShotVersion().equals(version) || !text.equals(old.text())) {
            throw new BusinessException(409, "原配音通道或镜头已变化，请重新提交");
        }
        String source = original.getSourceVoice() == null ? old.voice() : original.getSourceVoice();
        var request = new AudioTaskData.Create(modelId, requestId, new AudioTaskData.Input(text, List.of(), source),
                project, original.getProductionRunId(), original.getRunEpoch());
        var task = prepareDialogue(request, actor, shot, version, ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT);
        tasks.validateRetry(task, original);
        return task;
    }

    public String retryDialogue(AudioTask prepared) {
        if (prepared.getCreateTime() != null) {
            return prepared.getId();
        }
        return tasks.retry(prepared);
    }

    private AudioTask prepare(AudioTaskData.Create request, CanvasActor actor,
                                      Long shot, Integer version, ArtifactPurpose purpose) {
        if (request.projectId() != null) {
            access.requireProjectEditor(request.projectId(), actor);
            lexicon.require(request.projectId(), "TTS", shot == null ? "PROJECT" : "SHOT",
                    shot == null ? request.projectId() : shot, request.input().text());
            paid.verifyRun(request.projectId(), request.productionRunId(), request.runEpoch());
        } else if (request.productionRunId() != null || request.runEpoch() != null) {
            throw new BusinessException("请选择音频所属项目");
        }
        String hash = shot == null ? json.hash(request) : json.hash(List.of(request, shot, version, purpose));
        var existing = tasks.findRequest(actor.userId(), request.requestId());
        if (existing != null) {
            repeated(existing, hash, actor);
            return existing;
        }
        dispatchGuard.requireOpen();
        var channel = requireChannel(request.modelId());
        var model = channel.model();
        if (shot != null && !model.getCode().contains("tts") && !DialogueTtsProvider.minimax(channel.api(), model)) {
            throw new BusinessException("请选择对白配音模型");
        }
        var api = channel.api();
        var kinds = new ArrayList<MediaKind>();
        for (String reference : request.input().media()) {
            var resource = media.get(MediaReference.id(reference), actor);
            if (!"READY".equals(resource.state())) {
                throw new BusinessException("参考素材尚未就绪，请重新选择");
            }
            kinds.add(resource.content().kind());
        }
        validateInput(model.getCode(), kinds);
        var task = new AudioTask();
        task.setId(UUID.randomUUID().toString());
        task.setRequestId(request.requestId());
        task.setUserId(actor.userId());
        task.setProjectId(request.projectId());
        task.setProductionRunId(request.productionRunId());
        task.setRunEpoch(request.runEpoch());
        task.setTeamId(actor.teamId());
        task.setModelId(model.getId());
        task.setModelName(model.getName());
        var snapshot = BeanUtil.copyProperties(model, AiModel.class);
        var config = capabilities.getMergedModelConfig(model);
        DialogueTtsProvider.validate(api, model, request.input(), config);
        snapshot.setConfig(config.toString());
        snapshot.setCapabilityPresetCode(null);
        task.setModelSnapshotJson(json.write(snapshot));
        task.setApiConfigId(model.getApiConfigId());
        task.setApiRouteJson(json.write(new AudioTaskData.Route(api.getPlatform(), api.getApiUrl(), api.getAppId())));
        task.setInputJson(json.write(request.input()));
        task.setInputHash(hash);
        task.setPurpose(purpose.name());
        task.setShotId(shot);
        task.setShotVersion(version);
        task.setState("QUEUED");
        return task;
    }

    private AudioTaskData.View enqueue(AudioTask task, CanvasActor actor) {
        if (task.getCreateTime() != null) {
            return view(task);
        }
        try {
            tasks.insert(task);
        } catch (DuplicateKeyException duplicate) {
            return repeated(tasks.findRequest(actor.userId(), task.getRequestId()), task.getInputHash(), actor);
        }
        return view(task);
    }

    private record Channel(AiModel model, ApiConfig api) {
    }

    public AiModel requireAudioModel(Long modelId) {
        return requireChannel(modelId).model();
    }

    private Channel requireChannel(Long modelId) {
        var model = models.getById(modelId);
        if (model == null || !Integer.valueOf(1).equals(model.getStatus())) {
            throw new BusinessException("请选择已启用的模型");
        }
        var api = configs.getById(model.getApiConfigId());
        if (api == null || !Integer.valueOf(1).equals(api.getStatus())) {
            throw new BusinessException("请选择已启用的配音渠道");
        }
        DialogueTtsProvider.requireModel(api, model);
        return new Channel(model, api);
    }

    static void validateInput(String code, List<MediaKind> kinds) {
        if (!code.startsWith("lyria-3") && !kinds.isEmpty()) {
            throw new BusinessException("此音频模型使用文字输入，请移除参考素材");
        }
        if (kinds.stream().anyMatch(kind -> kind != MediaKind.IMAGE)) {
            throw new BusinessException("请选择图片作为音乐参考");
        }
    }

    @Cacheable(value = "audioGenerationTasks", key = "#id + ':' + #actor.userId() + ':' + #actor.teamId()")
    public AudioTaskData.View get(String id, CanvasActor actor) {
        return view(tasks.owned(id, actor));
    }

    public List<AudioTaskData.View> list(CanvasActor actor) {
        return tasks.recent(actor).stream().map(this::view).toList();
    }

    @CacheEvict(value = "audioGenerationTasks", allEntries = true)
    public void retrySave(String id, CanvasActor actor) {
        tasks.retrySave(id, actor);
    }

    private AudioTaskData.View repeated(AudioTask task, String hash, CanvasActor actor) {
        if (task == null || !Objects.equals(task.getTeamId(), actor.teamId()) || !hash.equals(task.getInputHash())) {
            throw new BusinessException(409, "请求内容已改变，请重新发起");
        }
        return view(task);
    }

    private AudioTaskData.View view(AudioTask task) {
        return new AudioTaskData.View(task.getId(), task.getModelId(), task.getModelName(),
                task.getState(), task.getResultJson() == null ? null
                : json.read(task.getResultJson(), AudioTaskData.Result.class),
                task.getErrorMessage(), "FAILED".equals(task.getState()) && task.getOutputJson() != null,
                task.getCreateTime(), task.getUpdateTime());
    }
}
