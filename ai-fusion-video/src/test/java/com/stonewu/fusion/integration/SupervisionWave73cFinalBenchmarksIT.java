package com.stonewu.fusion.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SupervisionWave73cFinalBenchmarksIT extends Wave71bDelivery {
    /** 工序内只请求该分面的工具。建项和未编入工序目录的专用写入走独立工具。 */
    static final class Faceted extends Wave71bClient.Jdk {
        Faceted(int port, String token) {
            super(port, token);
        }

        @Override
        JsonNode call(String name, Map<String, ?> args) throws Exception {
            String profile = switch (name) {
                case "work_submit", "work_subscribe", "decision_list" -> "ORCHESTRATOR";
                case "script_create", "narrative_contract_upsert", "narrative_beat_upsert", "narrative_gate_commit" -> "SCRIPT";
                case "asset_create", "anchor_matrix_upsert" -> "ASSET_ANCHOR";
                case "storyboard_create", "world_state_delta_apply" -> "SHOT_PLAN";
                case "media_transfer", "media_get" -> "MEDIA";
                case "video_prompt_compile", "shot_tier_classify_and_route", "table_read_render",
                     "animatic_render", "animatic_request", "table_read_request", "view_aware_ref_pack_compile",
                     "performance_dialogue_route" -> "VIDEO_PROMPT";
                case "vlm_critic_evaluate" -> "VIDEO_SUBMIT";
                case "episode_master_render" -> "MASTER_RELEASE";
                case "project_create", "table_read_approve_or_get", "media_bind", "anchor_matrix_completeness_gate",
                     "vocal_acting_score_upsert",
                     "vocal_prosody_emotion_gate", "model_profile_upsert", "run_create_or_get" -> "";
                default -> throw new AssertionError(name);
            };
            return rpc(profile, "tools/call", Map.of("name", "fusion_" + name, "arguments", args)).required("structuredContent");
        }
    }

    @Test
    void twentyColdStartsWithoutRescue() throws Exception {
        var projects = new HashSet<String>();
        for (int i = 0; i < 20; i++) {
            String token = mcpCredentials.issue("all", new CanvasActor(actorId, null), "独立验收 " + i,
                    McpProjectCredentials.READ_WRITE, 3600).token();
            var row = deliver(i % 2 == 0 ? new Faceted(port, token) : new Wave71bClient.Ok(port, token));
            assertThat(projects.add(row.project())).isTrue();
            System.out.printf("W73C MCP sandbox %s %s %d DELIVERED %s %.3f %dms rescue=0%n",
                    row.stack(), row.project(), row.calls(), row.sha(), row.seconds(), row.elapsedMs());
        }
        assertThat(projects).hasSizeGreaterThanOrEqualTo(18);
        assertThat(videoSubmits.get()).isEqualTo(projects.size());
    }
}
