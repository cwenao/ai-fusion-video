package com.stonewu.fusion.service.production;

import cn.hutool.json.JSONObject;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.mapper.ai.AiModelMapper;
import com.stonewu.fusion.service.ai.comfyui.*;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.service.generation.GenerationModelCapabilityService;
import com.stonewu.fusion.service.generation.job.GenerationModelSnapshot;
import com.stonewu.fusion.service.media.MediaReference;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Pattern;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;
import static com.stonewu.fusion.service.production.ProductionProtocol.*;

@Component
@RequiredArgsConstructor
public class H3Workflows {
    private final AiModelMapper models;
    private final GenerationModelSnapshot snapshots;
    private final GenerationModelCapabilityService capabilities;
    private final ComfyUiWorkflowDocumentService documents;
    private final ComfyUiWorkflowService workflows;
    private final DeviceGroups devices;
    private final CanvasJson json;

    private static final Map<String, String> FIELDS = Map.of(
            "IMAGE", "referenceImages", "VIDEO", "referenceVideos", "AUDIO", "referenceAudios");
    private static final Pattern MENTION = Pattern.compile("(图片|图|视频|音频|Picture|Video|Audio)\\s*([0-9]+)");

    public record VideoCap(int slot, int frameCap, int rate) {
    }

    public record RenderOption(String resolution, String aspectRatio) {
    }

    public record Capability(Workflow workflow, String label, int imageMax, int videoMax, int audioMax, int totalMax,
                             int minSeconds, int maxSeconds, boolean firstImageRequired,
                             List<VideoCap> videoCaps, List<RenderOption> renderOptions) {
    }

    public record Active(AiModel model, String apiHash, Capability capability, List<ComfyUiInputBinding> bindings) {
    }

    public List<Capability> catalog() {
        var configured = models.selectList(Wrappers.<AiModel>lambdaQuery().eq(AiModel::getStatus, 1)
                .eq(AiModel::getModelType, 3).isNotNull(AiModel::getComfyuiWorkflowId).orderByAsc(AiModel::getId));
        var result = new ArrayList<Capability>();
        for (var model : configured) {
            if (devices.group(model.getApiConfigId()) == null) {
                continue;
            }
            var workflow = workflows.requireWorkflow(model.getComfyuiWorkflowId());
            if (workflow.getActiveVersionId() != null && Integer.valueOf(1).equals(workflow.getStatus())) {
                var version = workflows.requireVersion(workflow.getActiveVersionId());
                var graph = documents.parseApiWorkflow(version.getApiWorkflowJson());
                if (graph.valueStream().anyMatch(n -> "MiniMaxH3ReferenceToVideo".equals(n.path("class_type").asText()))) {
                    result.add(resolve(model.getId()).capability());
                }
            }
        }
        return result;
    }

    Active resolve(long modelId) {
        var model = snapshots.freeze(modelId, GenerationKind.VIDEO);
        var config = capabilities.getMergedModelConfig(model);
        var limits = capabilities.resolveVideoCapability(model);
        var device = devices.group(model.getApiConfigId());
        if (!limits.comfyuiH3References() || device == null || !Boolean.TRUE.equals(config.getBool("supportSeed"))) {
            throw invalid("请选择已配置设备组并支持固定种子的 H3 工作流");
        }
        var version = workflows.requireVersion(config.getLong(ComfyUiWorkflowCapabilities.VERSION_KEY));
        var graph = documents.parseApiWorkflow(version.getApiWorkflowJson());
        var bindings = documents.parseInputBindings(3, version.getApiWorkflowJson(), version.getInputBindingsJson());
        var caps = new ArrayList<VideoCap>();
        for (var binding : bindings) {
            if ("referenceVideos".equals(binding.businessField())) {
                caps.add(videoCap(graph, binding));
            }
        }
        var apiHash = snapshots.fingerprint(snapshots.requireApi(model.getApiConfigId()));
        var digest = json.hash(List.of(modelId, version.getWorkflowHash(), model.getConfig(), apiHash, device,
                version.getApiWorkflowJson(), bindings, version.getOutputBindingsJson()));
        var wf = new Workflow(model.getId().toString(), version.getWorkflowId().toString(), version.getId().toString(), digest);
        var formats = formats(config);
        int min = Math.max(5, config.getInt("minDuration", 5));
        int max = Math.min(15, config.getInt("maxDuration", 15));
        if (formats.isEmpty() || min > max) {
            throw invalid("当前 H3 工作流缺少可用画幅或时长配置");
        }
        int images = limit(bindings, "IMAGE", limits.supportsReferenceImages(), limits.maxReferenceImages(), 9);
        int videos = limit(bindings, "VIDEO", limits.supportsReferenceVideos(), limits.maxReferenceVideos(), 2);
        int audio = limit(bindings, "AUDIO", limits.supportsReferenceAudios(), limits.maxReferenceAudios(), 2);
        if (images == 0) {
            throw invalid("当前工作流没有可用的首图端口");
        }
        var result = new Capability(wf, model.getName(), images, videos, audio, Math.min(10, images + videos + audio),
                min, max, true, caps, formats);
        return new Active(model, apiHash, result, bindings);
    }

    static VideoCap cap(Capability capability, int slot) {
        return capability.videoCaps().stream().filter(c -> c.slot() == slot).findFirst()
                .orElseThrow(() -> invalid("视频加载参数不完整"));
    }

    static VideoCap videoCap(ObjectNode graph, ComfyUiInputBinding binding) {
        var node = graph.path(binding.uploadNode(graph));
        var inputs = node.path("inputs");
        var cap = inputs.path("frame_load_cap");
        var rate = inputs.path("force_rate");
        if (!"VHS_LoadVideo".equals(node.path("class_type").asText()) || !cap.isInt() || cap.intValue() < 0
                || !rate.isNumber() || rate.intValue() < 1 || rate.doubleValue() != rate.intValue()
                || inputs.has("skip_first_frames") && (!inputs.get("skip_first_frames").isInt()
                        || inputs.get("skip_first_frames").intValue() != 0)
                || inputs.has("select_every_nth") && (!inputs.get("select_every_nth").isInt()
                        || inputs.get("select_every_nth").intValue() != 1)) {
            throw invalid("请核对视频加载器帧上限、帧率和跳帧设置");
        }
        return new VideoCap(index(binding) + 1, cap.intValue(), rate.intValue());
    }

    static int limit(List<ComfyUiInputBinding> bindings, String kind, boolean enabled, Integer configured, int maximum) {
        if (!enabled) {
            return 0;
        }
        var slots = new HashSet<Integer>();
        for (var binding : bindings) {
            if (binding.businessField().equals(FIELDS.get(kind)) && !slots.add(index(binding))) {
                throw invalid("工作流中有重复的素材槽位，请核对映射");
            }
        }
        int count = 0;
        while (slots.contains(count) && count < maximum && (configured == null || count < configured)) {
            count++;
        }
        return count;
    }

    private List<RenderOption> formats(JSONObject config) {
        var options = new ArrayList<RenderOption>();
        if (config.containsKey("supportedResolutions") && config.containsKey("supportedAspectRatios")) {
            for (String resolution : config.getJSONArray("supportedResolutions").toList(String.class)) {
                for (String ratio : config.getJSONArray("supportedAspectRatios").toList(String.class)) {
                    options.add(new RenderOption(resolution, ratio));
                }
            }
        }
        return options;
    }

    private static int index(ComfyUiInputBinding binding) {
        return binding.index() == null ? 0 : binding.index();
    }

    static void validate(PlanRequest plan, Capability capability) {
        if (!capability.workflow().equals(plan.workflow())) {
            throw conflict("模型、工作流或设备配置已变化，请重新预检");
        }
        if (plan.durationSeconds() < capability.minSeconds() || plan.durationSeconds() > capability.maxSeconds()
                || !capability.renderOptions().contains(new RenderOption(plan.resolution(), plan.aspectRatio()))) {
            throw invalid("所选时长、分辨率或比例不可用");
        }
        var counts = new HashMap<String, Integer>();
        int next = 1;
        for (var input : plan.inputs()) {
            if (input.order() != next++ || !input.slot().equals(counts.merge(input.kind(), 1, Integer::sum))) {
                throw invalid("请按素材顺序连续分配分类槽位");
            }
        }
        if (!counts.containsKey("IMAGE") || counts.get("IMAGE") > capability.imageMax()
                || counts.getOrDefault("VIDEO", 0) > capability.videoMax()
                || counts.getOrDefault("AUDIO", 0) > capability.audioMax()
                || plan.inputs().size() > capability.totalMax()) {
            throw invalid("请添加首图，并核对各类素材和总数上限");
        }
        var matcher = MENTION.matcher(plan.prompt());
        while (matcher.find()) {
            var type = switch (matcher.group(1)) {
                case "音频", "Audio" -> "AUDIO";
                case "视频", "Video" -> "VIDEO";
                default -> "IMAGE";
            };
            if (positiveId(matcher.group(2)) > counts.getOrDefault(type, 0)) {
                throw invalid("提示词中的素材编号超出所选范围");
            }
        }
    }

    List<ObjectNode> ports(Active active, PlanRequest plan, Map<Integer, H3References.Frames> measures) {
        validate(plan, active.capability());
        var ports = new ArrayList<ObjectNode>();
        for (Input input : plan.inputs()) {
            var matches = active.bindings().stream().filter(b -> b.businessField().equals(FIELDS.get(input.kind()))
                    && index(b) == input.slot() - 1).toList();
            if (matches.size() != 1) {
                throw invalid("无法确定素材对应的唯一工作流端口");
            }
            var binding = matches.getFirst();
            var port = json.object(Map.of("order", input.order(), "kind", input.kind(), "slot", input.slot(),
                    "media", input.media(), "nodeId", binding.nodeId(), "inputName", binding.inputName()));
            if (input.crop() != null || input.sourceStartFrame() != null || input.sourceEndFrame() != null) {
                throw invalid("请先将裁区或选段保存为独立素材，再选择实际输入文件");
            }
            if (input.kind().equals("VIDEO")) {
                var cap = cap(active.capability(), input.slot());
                var measured = measures.get(input.slot());
                if (measured == null || measured.rate() != cap.rate() || measured.count() < 1) {
                    throw conflict("请按当前工作流重新核对参考视频帧数");
                }
                int end = cap.frameCap() == 0 ? measured.count() : Math.min(cap.frameCap(), measured.count());
                port.put("effectiveFrames", end).put("sourceStartFrame", 0).put("sourceEndFrame", end)
                        .put("frameCap", cap.frameCap()).set("measurement", json.object(measured));
            }
            ports.add(port);
        }
        return ports;
    }

    VideoTask task(long project, Active active, PlanRequest plan) {
        long seed;
        try {
            seed = Long.parseLong(plan.seed());
        } catch (NumberFormatException e) {
            throw invalid("种子超出允许范围");
        }
        var task = VideoTask.builder().projectId(project).modelId(active.model().getId()).count(1)
                .workflowVersionId(positiveId(plan.workflow().workflowVersionId())).prompt(plan.prompt())
                .generateMode("text2video").duration(plan.durationSeconds()).ratio(plan.aspectRatio())
                .resolution(plan.resolution()).seed(seed).referenceImageUrls(urls(plan, "IMAGE"))
                .referenceVideoUrls(urls(plan, "VIDEO")).referenceAudioUrls(urls(plan, "AUDIO")).build();
        var config = capabilities.getMergedModelConfig(active.model());
        if (Boolean.TRUE.equals(config.getBool("supportGenerateAudio"))) {
            task.setGenerateAudio(!plan.soundIntent().equals("SEPARATE"));
        }
        capabilities.validateVideoTask(active.model(), task);
        return task;
    }

    private String urls(PlanRequest plan, String kind) {
        var urls = plan.inputs().stream().filter(input -> input.kind().equals(kind))
                .map(input -> MediaReference.of(input.media().mediaId())).toList();
        return urls.isEmpty() ? null : json.write(urls);
    }
}
