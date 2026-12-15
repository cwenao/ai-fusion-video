package com.stonewu.fusion.service.storyboard.retake;

import cn.hutool.json.JSONObject;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.service.ai.comfyui.ComfyUiResolutionSelector;
import com.stonewu.fusion.service.ai.comfyui.ComfyUiWorkflowCapabilities;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.service.generation.GenerationModelCapabilityService;
import com.stonewu.fusion.service.generation.StoryboardVideoReferences;
import com.stonewu.fusion.service.generation.VideoModelRules;
import com.stonewu.fusion.service.generation.job.GenerationModelSnapshot;
import com.stonewu.fusion.service.generation.job.GenerationSubmissionService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.resource.model.ResourceSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;

import static com.stonewu.fusion.service.storyboard.retake.RetakeDraft.*;
import static com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.*;

@Component
@RequiredArgsConstructor
class RetakeGeneration {
    private final GenerationModelSnapshot models;
    private final GenerationModelCapabilityService capabilities;
    private final StoryboardVideoReferences images;
    private final GenerationSubmissionService submissions;
    private final RetakeMedia media;
    private final CanvasJson json;

    record Take(Range target, int seconds, String mode, List<Integer> guides, List<Source> references,
                String prompt, long modelId, String model, Long workflowVersionId, String resolution, String ratio,
                Long seed) {
    }

    record Quote(List<Take> takes, int totalSeconds, boolean noSaving, String confirmation) {
        List<Integer> guides() {
            return takes.stream().flatMap(t -> t.guides.stream()).distinct().toList();
        }
    }

    record Prepared(Quote quote, AiModel model, String apiHash) {
    }

    ObjectNode options(Scope scope, ResourceSnapshot shot, long id) {
        var model = models.freeze(id, GenerationKind.VIDEO);
        var config = capabilities.getMergedModelConfig(model);
        var result = json.object(Map.of("model", model.getCode(), "references", references(scope, shot, model),
                "capability", capabilities.resolveVideoCapability(model)));
        for (String key : List.of("minDuration", "maxDuration", "supportedDurations", "supportedResolutions",
                "supportedAspectRatios", "defaultResolution", "defaultAspectRatio", "supportSeed",
                "exclusiveInputModes", "comfyuiWorkflowVersionId", "comfyuiWorkflowVersionNo")) {
            if (!config.isNull(key)) {
                result.set(key, json.object(Map.of("value", config.get(key))).get("value"));
            }
        }
        return result;
    }

    private List<String> references(Scope scope, ResourceSnapshot shot, AiModel model) {
        var source = images.draft(shot, scope.actor());
        return capabilities.resolveVideoCapability(model).comfyuiH3References()
                ? source.h3ReferenceImages() : source.referenceImages();
    }

    Prepared plan(Scope scope, ResourceSnapshot shot, RetakeDraft draft, ObjectNode input) {
        Long version = input.get("workflowVersionId").isNull() ? null : input.get("workflowVersionId").asLong();
        if (input.get("modelId").asLong() < 1 || version != null && version < 1) {
            throw new BusinessException("模型或工作流编号超出范围");
        }
        var model = models.freeze(input.get("modelId").asLong(), GenerationKind.VIDEO, version);
        JSONObject config = capabilities.getMergedModelConfig(model);
        Long workflow = config.getLong(ComfyUiWorkflowCapabilities.VERSION_KEY);
        if (workflow != null && !config.getJSONArray("comfyuiFields").containsAll(List.of("prompt", "duration"))) {
            throw new BusinessException("此工作流未绑定提示词或时长，请选择支持短片的工作流");
        }
        if (version != null && !version.equals(workflow)) {
            throw new BusinessException("所选工作流版本与模型不匹配");
        }
        var target = range(input.path("target"));
        var parts = split(draft.work, draft.cuts, target);
        var refs = new ArrayList<Source>();
        var available = references(scope, shot, model);
        for (var ref : input.path("references")) {
            if (ref.intValue() >= available.size()) {
                throw new BusinessException("参考图顺序已失效，请重新选择");
            }
            var url = available.get(ref.intValue());
            if (!MediaReference.managed(url)) {
                throw new BusinessException("请先将参考图导入项目");
            }
            refs.add(media.require(scope, MediaReference.id(url), MediaKind.IMAGE, false));
        }
        var rate = draft.index.format().rate();
        String mode = input.get("mode").asText();
        boolean frames = mode.equals("frames");
        String resolution = input.get("resolution").textValue();
        String ratio = input.get("ratio").textValue();
        Long seed = input.get("seed").isNull() ? null : input.get("seed").longValue();
        if (Boolean.TRUE.equals(config.getBool("supportSeed")) && (seed == null || seed == -1L)) {
            // 预检和确认共享草稿版本，同一方案重试的随机种子保持不变。
            seed = Long.parseLong(json.hash(List.of(draft.draftId, draft.draftVersion, target)).substring(0, 8), 16)
                    & Integer.MAX_VALUE;
        }
        var parameters = VideoTask.builder().ratio(ratio).resolution(resolution).build();
        ComfyUiResolutionSelector.validateTask(parameters, config);
        ratio = parameters.getRatio();
        resolution = parameters.getResolution();
        if (seed != null && !Boolean.TRUE.equals(config.getBool("supportSeed"))) {
            throw new BusinessException("该模型不支持设置种子");
        }
        var capability = capabilities.resolveVideoCapability(model);
        var takes = new ArrayList<Take>();
        for (Range part : parts) {
            String prompt = RetakeShots.prompt(shot.data(), draft, part, input.get("prompt").textValue());
            for (var edit : draft.edits) {
                if (!edit.target().equals(part) && edit.target().start() < part.end() && part.start() < edit.target().end()) {
                    throw new BusinessException("选区与已有修订重叠，请调整边界");
                }
            }
            var guides = guides(draft.work, draft.cuts, part, input.path("guides").asText()).stream()
                    .filter(frame -> draft.edits.stream().noneMatch(edit -> frame >= edit.target().start()
                            && frame < edit.target().end())).toList();
            int count = refs.size() + guides.size();
            Integer required = config.getInt("minReferenceImages");
            int minimum = Math.max(1, capability.minImageInputs());
            if (!frames && required != null) {
                minimum = Math.max(minimum, required);
            }
            if (count < minimum) {
                throw new BusinessException("每段至少需要 " + minimum + " 张图，当前 " + count + " 张，请补充参考图或同镜衔接画面");
            }
            if (capability.maxImageInputs() != null && count > capability.maxImageInputs()) {
                throw new BusinessException("含衔接画面共 " + count + " 张图，模型上限为 " + capability.maxImageInputs() + " 张，请减少输入");
            }
            if (frames) {
                if (!refs.isEmpty() || guides.isEmpty() || guides.getFirst() != part.start() - 1
                        || !capability.supportsFirstFrame() || guides.size() == 2 && !capability.supportsLastFrame()) {
                    throw new BusinessException("首尾帧模式需要同镜前一帧，不能混用参考图，请检查模型是否支持尾帧");
                }
            } else if (!capability.supportsReferenceImages()) {
                throw new BusinessException("此模型不支持参考图，请更换输入方式");
            } else if (capability.maxReferenceImages() != null && count > capability.maxReferenceImages()) {
                throw new BusinessException("含衔接画面共 " + count + " 张参考图，模型上限为 " + capability.maxReferenceImages()
                        + " 张，请减少输入");
            }
            int duration = duration(config, resolution, rate.seconds(part.length() + (frames ? guides.size() : 0)));
            var rules = VideoModelRules.from(config);
            if (rules != null) {
                rules.validatePrompt(prompt, true);
                var normalized = rules.resolve(config, new VideoModelRules.Parameters(resolution, ratio, duration,
                                seed, null, null, null),
                        new VideoModelRules.Inputs(frames, frames && count == 2, frames ? 0 : count, 0, 0));
                resolution = normalized.resolution();
                ratio = normalized.ratio();
            }
            if (frames && guides.size() == 2 && (long) duration * rate.numerator()
                    != (long) (part.length() + 2) * rate.denominator()) {
                throw new BusinessException("模型时长与首尾位置不匹配，请使用参考图或仅用前一帧");
            }
            takes.add(new Take(part, duration, mode, guides, refs, prompt, model.getId(), model.getCode(), workflow,
                    resolution, ratio, seed));
        }
        int total = takes.stream().mapToInt(Take::seconds).reduce(0, Math::addExact);
        boolean noSaving = (long) total * rate.numerator() >= (long) draft.work.length() * rate.denominator();
        String apiHash = models.fingerprint(models.requireApi(model.getApiConfigId()));
        String confirmation = json.hash(List.of(draft.draftId, draft.draftVersion, takes, config, apiHash));
        return new Prepared(new Quote(takes, total, noSaving, confirmation), model, apiHash);
    }

    static Range range(JsonNode value) {
        return new Range(value.get("start").intValue(), value.get("end").intValue());
    }

    static List<Integer> guides(Range work, List<Integer> cuts, Range target, String choice) {
        var frames = new ArrayList<Integer>();
        if ((choice.equals("both") || choice.equals("before")) && target.start() > work.start()
                && !cuts.contains(target.start())) {
            frames.add(target.start() - 1);
        }
        if ((choice.equals("both") || choice.equals("after")) && target.end() < work.end()
                && !cuts.contains(target.end())) {
            frames.add(target.end());
        }
        return frames;
    }

    static int duration(JSONObject config, String resolution, int needed) {
        Integer min = config.getInt("minDuration");
        Integer max = config.getInt("maxDuration");
        var byResolution = config.getJSONObject("supportedDurationsByResolution");
        var limit = config.getJSONObject("maxDurationByResolution");
        Integer cap = limit == null || resolution == null ? null : limit.getInt(resolution);
        var allowed = config.getJSONArray("supportedDurations");
        var tier = byResolution == null || resolution == null ? null : byResolution.getJSONArray(resolution);
        int lower = min == null ? needed : Math.max(needed, min);
        if (allowed == null && tier == null) {
            if (min == null || max == null || min <= 0) {
                throw new BusinessException("该模型未声明短片时长范围，请补充模型配置");
            }
        } else {
            var choices = new TreeSet<>((allowed == null ? tier : allowed).toList(Integer.class));
            if (tier != null) {
                choices.retainAll(tier.toList(Integer.class));
            }
            Integer value = choices.ceiling(lower);
            if (value == null) {
                throw new BusinessException("该分辨率没有可用的短片时长，请调整选区或模型");
            }
            lower = value;
        }
        if (max != null && lower > max || cap != null && lower > cap) {
            throw new BusinessException("选区超过模型时长上限，请缩短选区");
        }
        return lower;
    }

    void submit(Scope scope, RetakeDraft draft, Prepared prepared, Map<Integer, String> frames, String key) {
        for (var take : prepared.quote.takes) {
            var images = new ArrayList<String>();
            for (var ref : take.references) {
                media.check(scope, ref, MediaKind.IMAGE, true);
                images.add(ref.url());
            }
            for (int index : take.guides) {
                images.add(Objects.requireNonNull(frames.get(index)));
            }
            boolean frameMode = take.mode.equals("frames");
            var task = VideoTask.builder().projectId(scope.projectId()).modelId(take.modelId)
                    .workflowVersionId(take.workflowVersionId).prompt(take.prompt).duration(take.seconds)
                    .resolution(take.resolution).ratio(take.ratio).seed(take.seed).count(1)
                    .generateMode(frameMode ? "image2video" : "text2video")
                    .firstFrameImageUrl(frameMode ? images.getFirst() : null)
                    .lastFrameImageUrl(frameMode && images.size() == 2 ? images.getLast() : null)
                    .referenceImageUrls(frameMode ? null : json.write(images)).build();
            var submission = submissions.videoFrozen(task, "retake:" + key + ":" + take.target.start(),
                    scope.context(), null, prepared.model, prepared.apiHash);
            var actual = json.object(take);
            actual.set("orderedImages", json.object(Map.of("images", images)).get("images"));
            draft.candidates.add(new Candidate(UUID.randomUUID().toString(), take.target, frameMode ? 1 : 0, null, null,
                    submission.id(), submission.publicTaskId(), actual));
        }
    }
}
