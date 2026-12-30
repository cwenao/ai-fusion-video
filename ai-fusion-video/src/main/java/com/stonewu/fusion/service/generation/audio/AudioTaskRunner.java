package com.stonewu.fusion.service.generation.audio;

import java.util.Map;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.service.generation.transport.GenerationHttpClients;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.ProviderBilling;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import cn.hutool.core.bean.BeanUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.stonewu.fusion.service.ai.google.GoogleNativeApi;
import com.stonewu.fusion.service.ai.google.GoogleLiveMusicClient;
import com.stonewu.fusion.service.ai.google.GoogleAudioProtocol;
import com.stonewu.fusion.service.ai.google.GoogleAudio;
import com.stonewu.fusion.service.ai.google.GoogleModelFamily;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.generation.AudioTask;
import com.stonewu.fusion.service.ai.ApiConfigService;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.generation.GenerationModelCapabilityService;
import com.stonewu.fusion.service.media.MediaInputTransport;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.MediaResourceQueries;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Base64;

@Component
@RequiredArgsConstructor
public class AudioTaskRunner {

    private final GoogleNativeApi google;
    private final GoogleLiveMusicClient live;
    private final ApiConfigService configs;
    private final GenerationModelCapabilityService capabilities;
    private final MediaInputTransport inputs;
    private final MediaResourceQueries resources;
    private final MediaIntakeService intake;
    private final CanvasJson json;
    private final ChargeLedgerService charges;
    private final ProviderBilling billing;
    private final AudioTaskRepository tasks;

    public AudioTaskData.Received submit(AudioTask task) {
        MediaIoBoundary.requireOutsideTransaction();
        AiModel model = json.read(task.getModelSnapshotJson(), AiModel.class);
        var config = capabilities.getMergedModelConfig(model);
        var api = api(task, config);
        var input = json.read(task.getInputJson(), AudioTaskData.Input.class);
        var actor = new CanvasActor(task.getUserId(), task.getTeamId());
        var sources = new ArrayList<String>();
        if (input.sampleMediaId() != null) {
            DialogueTtsProvider.validate(api, model, input, config);
            var sample = resources.get(input.sampleMediaId(), actor);
            if (task.getShotId() == null || !task.getProjectId().equals(sample.projectId())
                    || sample.content().kind() != MediaKind.AUDIO || !"READY".equals(sample.state())) {
                throw new BusinessException("当前项目的参考样音不可用");
            }
            sources.add(inputs.dataUri(MediaReference.of(sample.id()), actor, MediaKind.AUDIO,
                    MediaIntakeService.MAX_UPLOAD_BYTES));
        }
        for (String reference : input.media()) {
            var resource = resources.get(MediaReference.id(reference), actor);
            sources.add(inputs.dataUri(reference, actor, resource.content().kind(), MediaIntakeService.MAX_UPLOAD_BYTES));
        }
        if (model.getCode().startsWith("lyria-realtime")) {
            var response = live.generate(model, api, input.text(), config, () -> begin(task, input),
                    () -> tasks.assertActive(task));
            return new AudioTaskData.Received("normalized", json.write(response));
        }
        boolean backup = DialogueTtsProvider.backup(api);
        boolean minimax = DialogueTtsProvider.minimax(api, model);
        DialogueTtsProvider provider = minimax ? new MiniMaxDialogueTtsProvider(json)
                : backup ? new OpenAiCompatibleDialogueTtsProvider(json)
                : new GoogleDialogueTtsProvider(google);
        var call = provider.prepare(api, model, input, sources, config);
        tasks.acquire(task, input);
        begin(task, input);
        boolean billable = task.getProjectId() != null && config.getBool("submissionBilling", false)
                && (minimax || backup || google.developerApi(api));
        try {
            var response = GenerationHttpClients.scheduled(() -> minimax || backup || billable
                    ? ProviderBilling.submit(api, task.getId(), call) : call.get());
            tasks.outcome(task, null);
            if (task.getProjectId() != null) {
                var usage = new LinkedHashMap<String, Object>();
                usage.put("characters", input.text().codePointCount(0, input.text().length()));
                usage.put("requests", 1);
                if (response.usageJson() != null) {
                    usage.put("native", json.read(response.usageJson(), JsonNode.class));
                }
                charges.observe(task.getId(), response.requestId(), usage, BigDecimal.ONE);
            }
            if (billable) {
                billing.verify(api, config.toString(), task.getId(), false);
            }
            return response;
        } catch (RuntimeException failure) {
            tasks.outcome(task, failure);
            if (task.getProjectId() != null) {
                if (failure instanceof MiniMaxDialogueTtsProvider.Rejected rejected) {
                    charges.observe(task.getId(), rejected.trace, Map.of("status_code", rejected.status), null);
                }
                billing.verify(api, billable ? config.toString() : null, task.getId(), true);
            }
            throw failure;
        }
    }

    public void recover(AudioTask task) {
        MediaIoBoundary.requireOutsideTransaction();
        var model = json.read(task.getModelSnapshotJson(), AiModel.class);
        var config = capabilities.getMergedModelConfig(model);
        var api = api(task, config);
        billing.verify(api, DialogueTtsProvider.minimax(api, model) || DialogueTtsProvider.backup(api) || google.developerApi(api)
                ? config.toString() : null, task.getId(), true);
    }

    private void begin(AudioTask task, AudioTaskData.Input input) {
        if (task.getShotId() != null) {
            tasks.beginDialogue(task, input);
            return;
        }
        tasks.assertActive(task);
        if (task.getProjectId() != null) {
            charges.startAudio(task.getProjectId(), task.getId(), "audio:" + json.hash(input), task.getUserId(),
                    task.getProductionRunId(), task.getRunEpoch(), json.read(task.getModelSnapshotJson(), AiModel.class));
        }
    }

    private ApiConfig api(AudioTask task, JSONObject config) {
        var original = configs.getById(task.getApiConfigId());
        if (original == null || !Integer.valueOf(1).equals(original.getStatus())
                || !(GoogleModelFamily.googlePlatform(original.getPlatform()) || "minimax".equals(original.getPlatform()) || DialogueTtsProvider.backup(original))) {
            throw new BusinessException("配音渠道已停用，请检查 API 配置");
        }
        var route = json.read(task.getApiRouteJson(), AudioTaskData.Route.class);
        if (!route.equals(new AudioTaskData.Route(original.getPlatform(), original.getApiUrl(), original.getAppId()))) {
            throw new BusinessException("任务的 API 配置已变更，请重新发起");
        }
        var target = BeanUtil.copyProperties(original, ApiConfig.class);
        if (!"minimax".equals(target.getPlatform()) && !DialogueTtsProvider.backup(target) && !google.developerApi(target) && config.containsKey("googleLocation")) {
            target.setApiUrl(config.getStr("googleLocation"));
        }
        return target;
    }

    public AudioTaskData.Result save(AudioTask task) {
        MediaIoBoundary.requireOutsideTransaction();
        var received = json.read(task.getOutputJson(), AudioTaskData.Received.class);
        var output = "normalized".equals(received.operation()) ? json.read(received.body(), GoogleAudioProtocol.Output.class)
                : GoogleAudioProtocol.output(JSONUtil.parseObj(received.body()), received.operation());
        var audio = new ArrayList<String>();
        var actor = new CanvasActor(task.getUserId(), task.getTeamId());
        for (int index = 0; index < output.audio().size(); index++) {
            tasks.assertActive(task);
            var part = output.audio().get(index);
            if (part.data() == null || part.mime() == null || !part.mime().startsWith("audio/")) {
                throw new GoogleAudioProtocol.InvalidOutput("Google 音频内容无法读取");
            }
            byte[] bytes = Base64.getDecoder().decode(part.data());
            String mime = part.mime();
            if (mime.toLowerCase().contains("l16") || mime.toLowerCase().contains("pcm")) {
                bytes = GoogleAudio.wave(bytes, mime);
                mime = "audio/wav";
            }
            String extension = mime.contains("mpeg") || mime.contains("mp3") ? ".mp3" : ".wav";
            try {
                var resource = intake.artifact(new ByteArrayInputStream(bytes), "生成音频" + extension, mime,
                        task.getId() + "-audio-" + index, task.getProjectId(), ResourceCommandContext.user(actor, null),
                        task.getShotId() == null ? ArtifactPurpose.TABLE_READ_VOICE_SAMPLE
                                : ArtifactPurpose.valueOf(task.getPurpose()), MediaKind.AUDIO);
                audio.add(MediaReference.of(resource.id()));
            } catch (IOException failure) {
                throw new UncheckedIOException("生成音频保存失败", failure);
            }
        }
        tasks.assertActive(task);
        return new AudioTaskData.Result(output.text(), audio);
    }

}
