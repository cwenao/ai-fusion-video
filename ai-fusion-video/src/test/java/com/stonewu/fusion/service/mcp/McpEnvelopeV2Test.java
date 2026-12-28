package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class McpEnvelopeV2Test {
    private final CanvasJson json = new CanvasJson(new ObjectMapper());

    @Test
    void compactKeepsVersionsAndDigestWithoutLeakingHeavyContent() {
        var data = Map.of("items", List.of(Map.of("id", "82", "version", 4, "rawContent", "剧本".repeat(8000))));
        var full = json.object(Map.of("data", data));
        var compact = full.deepCopy();
        var result = McpEnvelope.build(json, McpProjectTool.SCRIPT_BATCH_GET, compact, false, true, json.object(Map.of()));
        assertThat(result.content()).isEmpty();
        assertThat(compact.at("/data/items/0/version").asInt()).isEqualTo(4);
        assertThat(compact.at("/data/digest").asText()).isEqualTo(json.hash(data));
        assertThat(compact.toString().length()).isLessThan(full.toString().length() / 10);
    }

    @Test
    void nestedResultsTakePrecedenceOverACompletedTransport() {
        for (var detail : List.of(Map.of("verdict", "SELF_HEAL_REQUIRED"), Map.of("job", Map.of("qcPassed", false)),
                Map.of("run", Map.of("status", "FAILED")), Map.of("passed", false), Map.of("gatePassed", false),
                Map.of("verdict", "ESCALATED_TO_HUMAN"))) {
            var body = json.object(Map.of("data", detail));
            McpEnvelope.build(json, McpProjectTool.GENERATION_GET, body, false, false, json.object(Map.of()));
            assertThat(body.path("status").asText()).isNotEqualTo("DONE");
            assertThat(body.path("nextAction").asText()).isNotEqualTo("DONE");
        }
    }

    @Test
    void clientCanChooseTheCorrectRecoveryActionAndRetryDelay() {
        Map.of("FORMAL_ADMISSION_DENIED", "COMPLETE_GATES", "APPROVAL_EVIDENCE_STALE", "RESUBMIT_EVIDENCE",
                "TARGET_LOCKED", "REQUEST_OVERRIDE", "VIDEO_LOCKED", "REQUEST_OVERRIDE",
                "REQUEST_IN_PROGRESS", "WAIT_ASYNC").forEach((code, action) -> {
            var body = json.object(Map.of("error", Map.of("code", code, "details", Map.of("targetVersion", 6))));
            McpEnvelope.build(json, McpProjectTool.STORYBOARD_VIDEO_GENERATE, body, true, true, json.object(Map.of()));
            assertThat(body.path("nextAction").asText()).isEqualTo(action);
            assertThat(body.path("reason").asText()).isEqualTo(code);
            assertThat(body.path("retryable").asBoolean()).isEqualTo(action.equals("WAIT_ASYNC"));
            assertThat(body.path("retryAfterMs").asInt() > 0).isEqualTo(action.equals("WAIT_ASYNC"));
            assertThat(body.at("/evidenceRefs/0/targetVersion").asInt()).isEqualTo(6);
        });
    }
}
