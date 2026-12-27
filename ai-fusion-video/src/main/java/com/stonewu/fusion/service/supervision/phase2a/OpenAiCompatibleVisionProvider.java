package com.stonewu.fusion.service.supervision.phase2a;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

/**
 * OpenAI 兼容多模态视觉大模型评审提供方（支持 Gemini / GPT-4o / Qwen-VL OpenAI 兼容端点）。
 * 仅在明确配置端点与密钥时启用；外部调用失败时抛出异常以便上层记录并决定处理方式。
 */
@Slf4j
@Component
public class OpenAiCompatibleVisionProvider implements MultimodalVisionProvider {
    private final ObjectMapper objectMapper;
    private final String endpoint;
    private final String apiKey;
    private final String model;
    private final ApiConfigService configs;
    private final AiModelMapper models;
    private final OutboundPolicy policy;

    private record Channel(ApiConfig config, String url, String model) {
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
                return new Channel(config, base, candidate.getCode());
            }
        }
        if (endpoint.isBlank() || apiKey.isBlank()) {
            return null;
        }
        return new Channel(ApiConfig.builder().apiKey(apiKey).apiUrl(endpoint).outboundPolicy(policy).build(),
                endpoint, model);
    }

    public OpenAiCompatibleVisionProvider(
            ObjectMapper objectMapper, ApiConfigService configs, AiModelMapper models, OutboundPolicy policy,
            @Value("${app.supervision.vlm.endpoint:}") String endpoint,
            @Value("${app.supervision.vlm.api-key:}") String apiKey,
            @Value("${app.supervision.vlm.model:gemini-2.5-flash}") String model) {
        this.objectMapper = objectMapper;
        this.endpoint = endpoint == null ? "" : endpoint.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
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
        MediaIoBoundary.requireOutsideTransaction();
        var selected = channel();
        if (selected == null) {
            throw new IllegalStateException("远程多模态视觉模型端点未配置");
        }
        policy.resolve(selected.url());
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

            Map<String, Object> body = new LinkedHashMap<>();
            if (input.audio() != null) {
                String audio = Base64.getEncoder().encodeToString(Files.readAllBytes(input.audio()));
                contentParts.add(Map.of("type", "input_audio", "input_audio", Map.of("data", audio, "format", "wav")));
            }
            body.put("model", selected.model());
            body.put("temperature", 0.1);
            body.put("response_format", Map.of("type", "json_object"));
            body.put("messages", List.of(
                    Map.of("role", "system", "content",
                            "You are a strict film continuity & visual QC critic. Return pure JSON only."),
                    Map.of("role", "user", "content", contentParts)));

            Request request = new Request.Builder().url(selected.url())
                    .header("Authorization", "Bearer " + selected.config().getApiKey())
                    .post(RequestBody.create(objectMapper.writeValueAsBytes(body), MediaType.get("application/json")))
                    .build();
            JsonNode root;
            try (var response = client.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    throw new IllegalStateException("视觉预审请求失败");
                }
                root = objectMapper.readTree(response.body().byteStream());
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
            if (input.audio() == null) {
                missing.add("AUDIO");
            }
            for (String check : List.of("transcription", "timbre", "lipsync", "subtitle", "dynamics")) {
                String result = parsed.path("checks").path(check).textValue();
                if ("FAIL".equals(result)) {
                    violated.add(check);
                } else if (!"PASS".equals(result)) {
                    missing.add(check);
                }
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
                        d.path("timestampSec").asDouble(0.0),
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
                    Map.of("model", selected.model(), "missing", missing, "strata", strata,
                            "previous", parsed.path("previous").asText("UNKNOWN"),
                            "next", parsed.path("next").asText("UNKNOWN"),
                            "originalCheck", parsed.path("originalCheck").asText("UNKNOWN"),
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
        sb.append("请同时核查原声和画面。返回 checks 对象，逐项填写 transcription、timbre、lipsync、subtitle、dynamics，")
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
