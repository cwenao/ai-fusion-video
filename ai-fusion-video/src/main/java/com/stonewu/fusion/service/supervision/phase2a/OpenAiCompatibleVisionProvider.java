package com.stonewu.fusion.service.supervision.phase2a;

import com.stonewu.fusion.service.ai.ProviderAuthorization;
import com.stonewu.fusion.security.SecurityUtils;
import java.io.IOException;
import cn.hutool.core.util.StrUtil;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import java.util.UUID;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.stonewu.fusion.service.supervision.ShotExecutionCompiler;
import com.stonewu.fusion.service.supervision.TargetKinds;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.mapper.ai.AiModelMapper;
import com.stonewu.fusion.service.ai.ApiConfigService;
import com.stonewu.fusion.service.ai.proxy.AiProxySupport;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import com.stonewu.fusion.service.canvas.CanvasJson;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;

/**
 * OpenAI 兼容多模态视觉大模型评审提供方（支持 Gemini / GPT-4o / Qwen-VL OpenAI 兼容端点）。
 * 仅在明确配置端点与密钥时启用；外部调用失败时抛出异常以便上层记录并决定处理方式。
 */
@Slf4j
@Component
public class OpenAiCompatibleVisionProvider implements MultimodalVisionProvider {
    @Autowired
    @Lazy
    private ShotExecutionCompiler compiler;
    @Autowired
    @Lazy
    private ChargeLedgerService billing;
    private final ObjectMapper objectMapper;
    private final String endpoint;
    private final ApiConfig configuredChannel;
    private final String model;
    private final ApiConfigService configs;
    private final AiModelMapper models;
    private final OutboundPolicy policy;

    private record Channel(ApiConfig config, String url, String model, AiModel selected) {
    }

    public String evaluationVersion() {
        var active = channel();
        String channel = active == null ? "local" : active.config().getId() + "|" + active.url() + "|" + active.model();
        return "w72a-p3-f4-" + new CanvasJson(objectMapper).hash(channel);
    }

    private Channel channel() {
        for (var candidate : models.selectList(Wrappers.<AiModel>lambdaQuery()
                .eq(AiModel::getModelType, 1).eq(AiModel::getSupportVision, true)
                .eq(AiModel::getStatus, 1).isNotNull(AiModel::getApiConfigId)
                .orderByDesc(AiModel::getDefaultModel).orderByAsc(AiModel::getSort, AiModel::getId))) {
            var config = configs.getById(candidate.getApiConfigId());
            if (config != null && Integer.valueOf(1).equals(config.getStatus())) {
                if (config.getApiUrl() == null || config.getApiUrl().isBlank() || config.getApiKey() == null
                        || config.getApiKey().isBlank()) {
                    continue;
                }
                String base = config.getApiUrl().replaceAll("/+$", "");
                if (!base.endsWith("/chat/completions")) {
                    if (Boolean.TRUE.equals(config.getAutoAppendV1Path()) && !base.endsWith("/v1")) {
                        base += "/v1";
                    }
                    base += "/chat/completions";
                }
                return new Channel(config, base, candidate.getCode(), candidate);
            }
        }
        if (endpoint.isBlank() || configuredChannel.getApiKey().isBlank()) {
            return null;
        }
        return new Channel(configuredChannel, endpoint, model, null);
    }

    public OpenAiCompatibleVisionProvider(
            ObjectMapper objectMapper, ApiConfigService configs, AiModelMapper models, OutboundPolicy policy,
            @Value("${app.supervision.vlm.endpoint:}") String endpoint,
            @Value("${app.supervision.vlm.api-key:}") String apiKey,
            @Value("${app.supervision.vlm.model:gemini-2.5-flash}") String model) {
        this.objectMapper = objectMapper;
        this.endpoint = endpoint == null ? "" : endpoint.trim();
        this.configuredChannel = ApiConfig.builder().apiUrl(this.endpoint).outboundPolicy(policy)
                .apiKey(StrUtil.trimToEmpty(apiKey)).build();
        this.model = model == null || model.isBlank() ? "gemini-2.5-flash" : model.trim();
        this.models = models;
        this.configs = configs;
        this.policy = policy;
    }

    @Override
    public boolean isAvailable() {
        return channel() != null;
    }

    @Override
    public String mode() {
        return "REMOTE_VISION";
    }

    @Override
    public VisionEvaluation evaluate(VisionEvaluationInput input) {
        return evaluate(input, null);
    }

    public VisionEvaluation evaluate(VisionEvaluationInput input, Long actor) {
        MediaIoBoundary.requireOutsideTransaction();
        var selected = channel();
        if (selected == null) {
            throw new IllegalStateException("远程多模态视觉模型端点未配置");
        }
        policy.resolve(selected.url());
        if (TargetKinds.SHOT.equals(input.targetKind()) && !compiler.directives(input.projectId(), input.targetId())
                .equals(input.taboos().stream().filter(rule -> rule.ruleId() != null).toList())) {
            throw ApprovalDependencyDigestService.stale();
        }
        var client = AiProxySupport.providerBuilder(selected.config())
                .callTimeout(Duration.ofSeconds(60)).retryOnConnectionFailure(false).build();
        try {
            byte[] sheetBytes = Files.readAllBytes(input.contactSheetFile());
            String base64Sheet = Base64.getEncoder().encodeToString(sheetBytes);
            String promptText = buildEvaluationPrompt(input);

            List<Map<String, Object>> contentParts = new ArrayList<>();
            contentParts.add(Map.of("type", "text", "text", promptText));
            contentParts.add(Map.of(
                    "type", "image_url",
                    "image_url", Map.of("url", "data:image/png;base64," + base64Sheet)));

            for (var reference : input.referenceAnchorImages()) {
                var bytes = new ByteArrayOutputStream();
                ImageIO.write(reference, "png", bytes);
                contentParts.add(Map.of("type", "image_url", "image_url", Map.of("url",
                        "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes.toByteArray()))));
            }
            Map<String, Object> body = new LinkedHashMap<>();
            if (input.audio() != null) {
                String audio = Base64.getEncoder().encodeToString(Files.readAllBytes(input.audio()));
                contentParts.add(Map.of("type", "input_audio", "input_audio", Map.of("data", audio, "format", "wav")));
            }
            for (var sample : input.samples()) {
                contentParts.add(Map.of("type", "text", "text", "独立声纹参考样音"));
                contentParts.add(Map.of("type", "input_audio", "input_audio", Map.of("data",
                        Base64.getEncoder().encodeToString(Files.readAllBytes(sample)), "format", "wav")));
            }
            body.put("model", selected.model());
            body.put("temperature", 0.1);
            body.put("response_format", Map.of("type", "json_object"));
            body.put("messages", List.of(
                    Map.of("role", "system", "content",
                            "You are a strict film continuity & visual QC critic. Return pure JSON only."),
                    Map.of("role", "user", "content", contentParts)));

            Request request = new Request.Builder().url(selected.url())
                    .header("Authorization", ProviderAuthorization.bearer(selected.config()))
                    .post(RequestBody.create(objectMapper.writeValueAsBytes(body), MediaType.get("application/json")))
                    .build();
            JsonNode root;
            String submissionKey = "vlm:" + UUID.randomUUID();
            if (selected.selected() != null) {
                billing.beginInference(input.projectId(), submissionKey, "vision:" + input.targetKind() + ":" + input.targetId(),
                        "VLM", selected.selected(), actor == null ? SecurityUtils.requireCurrentUserId() : actor);
                request = request.newBuilder().header("X-Fusion-Submission-Key", submissionKey).build();
            }
            try (var response = client.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    throw new IllegalStateException("视觉预审请求失败");
                }
                root = objectMapper.readTree(response.body().byteStream());
                if (selected.selected() != null) {
                    var usage = root.path("usage");
                    String requestId = root.path("id").asText("");
                    billing.inferenceResult(submissionKey, requestId.isBlank() ? response.header("x-request-id") : requestId, usage,
                            usage.path("prompt_tokens").asLong(-1), usage.path("completion_tokens").asLong(-1));
                }
            } catch (IOException | RuntimeException failure) {
                if (selected.selected() != null) {
                    billing.freezeUnknown(submissionKey);
                }
                throw failure;
            }
            String content = root.at("/choices/0/message/content").asText("");
            JsonNode parsed = objectMapper.readTree(content);

            int charScore = score(parsed, "characterConsistency");
            int sceneScore = score(parsed, "sceneLightingContinuity");
            int framingScore = score(parsed, "framingCameraAdherence");
            int actionScore = score(parsed, "actionBeatCompletion");
            int motionScore = score(parsed, "motionAnatomyIntegrity");
            int overall = score(parsed, "overallScore");
            var missing = new ArrayList<String>();
            var violated = new ArrayList<String>();
            var required = input.plan().required();
            if (input.audio() == null && required.contains("AUDIO")) {
                missing.add("AUDIO");
            }
            for (String check : List.of("transcription", "timbre", "lipsync", "subtitle", "dynamics")) {
                String item = "dynamics".equals(check) ? "VOCAL_DYNAMICS" : check.toUpperCase(Locale.ROOT);
                if (!required.contains(item)) {
                    continue;
                }
                String result = parsed.path("checks").path(check).textValue();
                if ("FAIL".equals(result)) {
                    violated.add(check);
                } else if (!"PASS".equals(result)) {
                    missing.add(check);
                }
            }
            var tabooChecks = new ArrayList<Map<String, Object>>();
            for (var taboo : input.taboos()) {
                var matches = new ArrayList<JsonNode>();
                for (var node : parsed.path("tabooChecks")) {
                    if (taboo.code().equals(node.path("code").textValue()) && taboo.label().equals(node.path("label").textValue())) {
                        matches.add(node);
                    }
                }
                var node = matches.size() == 1 ? matches.getFirst() : objectMapper.createObjectNode();
                var time = node.path("evidenceTimestampSec");
                boolean validTime = time.isNumber() && time.asDouble() >= 0 && time.asDouble() <= input.durationSec();
                String verdict = validTime ? node.path("verdict").asText() : "UNKNOWN";
                if ("FAIL".equals(verdict)) {
                    violated.add("TABOO:" + taboo.code());
                } else if (!"PASS".equals(verdict)) {
                    missing.add("TABOO:" + taboo.code());
                    violated.add("TABOO_UNKNOWN:" + taboo.code());
                }
                var result = new LinkedHashMap<String, Object>();
                result.put("code", taboo.code());
                result.put("label", taboo.label());
                result.put("verdict", verdict);
                if (validTime) {
                    result.put("evidenceTimestampSec", time.asDouble() + input.offset());
                }
                tabooChecks.add(result);
            }
            if (!parsed.path("defectFrames").isArray()) {
                missing.add("DEFECT_FRAMES");
            } else if (!parsed.path("defectFrames").isEmpty()) {
                violated.add("DEFECT_FRAMES");
            }
            var strata = new LinkedHashMap<String, String>();
            for (String key : List.of("dialect", "occlusion", "multi_character_frame", "art_style")) {
                String value = parsed.path("strata").path(key).textValue();
                if (value == null || value.isBlank() || value.length() > 48 || value.contains("|")
                        || value.contains("=") || "UNKNOWN".equalsIgnoreCase(value.strip())) {
                    missing.add(key);
                } else {
                    strata.put(key, value.strip());
                }
            }

            List<DefectFrame> defects = new ArrayList<>();
            for (JsonNode d : parsed.path("defectFrames")) {
                defects.add(new DefectFrame(
                        d.path("frameIndex").asInt(0),
                        d.path("timestampSec").asDouble(0.0) + input.offset(),
                        d.path("code").asText("VISUAL_DEFECT"),
                        d.path("detail").asText("")));
            }
            List<SlotRepairSuggestion> repairs = new ArrayList<>();
            for (JsonNode r : parsed.path("slotRepairSuggestions")) {
                repairs.add(new SlotRepairSuggestion(
                        r.path("slotName").asText("atomicActionArc"),
                        r.path("dimension").asText("actionBeatCompletion"),
                        r.path("instruction").asText("")));
            }
            if (charScore < 70) {
                violated.add("characterConsistency");
            }
            if (sceneScore < 70) {
                violated.add("sceneLightingContinuity");
            }
            if (framingScore < 70) {
                violated.add("framingCameraAdherence");
            }
            if (actionScore < 70) {
                violated.add("actionBeatCompletion");
            }
            if (motionScore < 70) {
                violated.add("motionAnatomyIntegrity");
            }
            String summary = parsed.path("summary").asText("远程多模态视觉连续性预审完成");
            return new VisionEvaluation(
                    mode(),
                    overall,
                    charScore,
                    sceneScore,
                    framingScore,
                    actionScore,
                    motionScore,
                    defects,
                    violated,
                    repairs,
                    Map.of("tabooChecks", tabooChecks, "model", selected.model(), "missing", missing, "strata", strata,
                            "previous", parsed.path("previous").asText("UNKNOWN"),
                            "next", parsed.path("next").asText("UNKNOWN"),
                            "originalCheck", parsed.path("originalCheck").asText("UNKNOWN"),
                            "transcript", parsed.path("transcript").asText(""),
                            "ocr", parsed.path("ocr").asText(""),
                            "ocrConfidence", parsed.path("ocrConfidence").asDouble(0)),
                    summary);
        } catch (Exception ex) {
            throw new IllegalStateException("远程视觉预审调用失败", ex);
        }
    }

    private String buildEvaluationPrompt(VisionEvaluationInput input) {
        StringBuilder sb = new StringBuilder();
        sb.append("请严格审核这张带时间戳的影视分镜抽帧宫格接触表，输出 JSON，字段包括：");
        sb.append("characterConsistency(0-100), sceneLightingContinuity(0-100), framingCameraAdherence(0-100), ");
        sb.append("actionBeatCompletion(0-100), motionAnatomyIntegrity(0-100), overallScore(0-100), ");
        sb.append("defectFrames([{frameIndex,timestampSec,code,detail}]), ");
        sb.append("slotRepairSuggestions([{slotName,dimension,instruction}]), summary。\n");
        sb.append("请同时核查原声和画面。有语音时用 transcript 字段返回逐字转写。返回 checks 对象，逐项填写 transcription、timbre、lipsync、subtitle、dynamics，")
                .append("只允许 PASS、FAIL、UNKNOWN。证据不足填 UNKNOWN。返回 strata 对象，")
                .append("用短字符串标记 dialect、occlusion、multi_character_frame、art_style。");
        if (input.promptSpec() != null && input.promptSpec().compiledPrompt() != null) {
            // 回放历史编译结果时移除当时的附加约束，使用本次审阅实时匹配的规则。
            String compiled = input.promptSpec().compiledPrompt();
            int marker = compiled.indexOf("\n导演约束：");
            sb.append("【8维编译视频提示词】\n").append(marker < 0 ? compiled : compiled.substring(0, marker)).append("\n");
        }
        if (input.aestheticAvoidanceRules() != null && !input.aestheticAvoidanceRules().isEmpty()) {
            sb.append("【项目审美负面禁忌】\n").append(String.join("\n", input.aestheticAvoidanceRules())).append("\n");
        }
        sb.append("窗口内时间从零开始，时长 ").append(input.durationSec()).append(" 秒。首图为本窗，其余为核定参考。")
                .append("仅核对以下必检项 ").append(input.plan().required());
        if (input.plan().dialogue() != null) {
            sb.append("逐字核对对白原文 ").append(input.plan().dialogue());
        }
        if (!input.taboos().isEmpty()) {
            sb.append("逐项核对画面和声音，RULE_ 按约束及正反例判定，遵循为 PASS，违例为 FAIL，证据不足为 UNKNOWN。返回 tabooChecks 数组，原样填写 code、label，verdict 为 PASS/FAIL/UNKNOWN，")
                    .append("evidenceTimestampSec 为本窗证据秒数。").append(objectMapper.valueToTree(input.taboos()).toString());
        }
        return sb.toString();
    }

    private int score(JsonNode parsed, String key) {
        JsonNode value = parsed.path(key);
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0 || value.intValue() > 100) {
            throw new IllegalArgumentException("视觉评分缺失或越界");
        }
        return value.intValue();
    }
}
