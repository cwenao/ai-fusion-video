package com.stonewu.fusion.service.supervision.phase2a;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
    private final HttpClient httpClient;

    public OpenAiCompatibleVisionProvider(
            ObjectMapper objectMapper,
            @Value("${app.supervision.vlm.endpoint:}") String endpoint,
            @Value("${app.supervision.vlm.api-key:}") String apiKey,
            @Value("${app.supervision.vlm.model:gemini-2.5-flash}") String model) {
        this.objectMapper = objectMapper;
        this.endpoint = endpoint == null ? "" : endpoint.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model == null || model.isBlank() ? "gemini-2.5-flash" : model.trim();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    @Override
    public boolean isAvailable() {
        return !endpoint.isBlank() && !apiKey.isBlank();
    }

    @Override
    public String mode() {
        return "REMOTE_VISION";
    }

    @Override
    public VisionEvaluation evaluate(VisionEvaluationInput input) {
        if (!isAvailable()) {
            throw new IllegalStateException("远程多模态视觉模型端点未配置");
        }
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
            body.put("model", model);
            body.put("temperature", 0.1);
            body.put("response_format", Map.of("type", "json_object"));
            body.put("messages", List.of(
                    Map.of("role", "system", "content",
                            "You are a strict film continuity & visual QC critic. Return pure JSON only."),
                    Map.of("role", "user", "content", contentParts)));

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(60))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("远程视觉评审接口返回状态码 " + response.statusCode());
            }
            JsonNode root = objectMapper.readTree(response.body());
            String content = root.at("/choices/0/message/content").asText("");
            JsonNode parsed = objectMapper.readTree(content);

            int charScore = clamp(parsed.path("characterConsistency").asInt(80));
            int sceneScore = clamp(parsed.path("sceneLightingContinuity").asInt(80));
            int framingScore = clamp(parsed.path("framingCameraAdherence").asInt(80));
            int actionScore = clamp(parsed.path("actionBeatCompletion").asInt(80));
            int motionScore = clamp(parsed.path("motionAnatomyIntegrity").asInt(80));
            int overall = parsed.has("overallScore")
                    ? clamp(parsed.path("overallScore").asInt(80))
                    : (int) Math.round(charScore * 0.24 + sceneScore * 0.20 + framingScore * 0.18
                    + actionScore * 0.20 + motionScore * 0.18);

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
            List<String> violated = new ArrayList<>();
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
                    Map.of("model", model, "remoteStatus", response.statusCode()),
                    summary);
        } catch (Exception ex) {
            log.warn("远程视觉预审调用异常 endpoint={} message={}", endpoint, ex.getMessage());
            throw new IllegalStateException("远程视觉预审调用失败: " + ex.getMessage(), ex);
        }
    }

    private String buildEvaluationPrompt(VisionEvaluationInput input) {
        StringBuilder sb = new StringBuilder();
        sb.append("请严格审核这张带时间戳的影视分镜抽帧宫格接触表，输出 JSON，字段包括：");
        sb.append("characterConsistency(0-100), sceneLightingContinuity(0-100), framingCameraAdherence(0-100), ");
        sb.append("actionBeatCompletion(0-100), motionAnatomyIntegrity(0-100), overallScore(0-100), ");
        sb.append("defectFrames([{frameIndex,timestampSec,code,detail}]), ");
        sb.append("slotRepairSuggestions([{slotName,dimension,instruction}]), summary。\n");
        if (input.promptSpec() != null && input.promptSpec().compiledPrompt() != null) {
            sb.append("【8维编译视频提示词】\n").append(input.promptSpec().compiledPrompt()).append("\n");
        }
        if (input.aestheticAvoidanceRules() != null && !input.aestheticAvoidanceRules().isEmpty()) {
            sb.append("【项目审美负面禁忌】\n").append(String.join("\n", input.aestheticAvoidanceRules())).append("\n");
        }
        return sb.toString();
    }

    private int clamp(int val) {
        return Math.max(0, Math.min(100, val));
    }
}
