package com.stonewu.fusion.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.script.ScriptEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.mapper.script.ScriptEpisodeMapper;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService.ClassifyAndRouteRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class SeasonQuoteIT extends Wave71bSandbox {
    @Autowired BudgetObservabilityService budgets;
    @Autowired ScriptEpisodeMapper scripts;
    @Autowired ModelTierCapabilityRouterService router;

    // 用真实路由、叙事闸门和项目预算验证报价，避免套餐切换后沿用旧的低价计划。
    @Test
    void mixedSeasonTracksRoutesFramesAndLipSync() throws Exception {
        for (var id : List.of(imageModel, textModel, videoModel, voiceModel)) {
            var model = models.selectById(id);
            model.setDefaultModel(true);
            models.updateById(model);
        }
        try (var client = new Wave71bClient.Jdk(port, credential)) {
            var journey = new Wave71bJourney(client);
            long project = Long.parseLong(journey.project);
            long script = journey.workspace.at("/script/id").asLong();
            long boardId = journey.workspace.at("/storyboard/id").asLong();
            var board = storyboardMapper.selectById(boardId);
            board.setScriptId(script);
            storyboardMapper.updateById(board);
            budgets.updateBudgetConfig(project, 4000, null, 10, 50, true, 2);
            journey.write("model_profile_upsert", Map.of("modelCode", "sora-2", "generationMode", "FIRST_FRAME_I2V",
                    "dialectFamily", "STRUCTURED_8SLOT_H3", "costUnitsPerSec", 2.5, "enabled", true));
            var prop = journey.write("asset_create", Map.of("kind", "asset", "fields", Map.of("name", "灯", "type", "prop")));
            var all = new ArrayList<StoryboardItem>();
            for (int number = 1; number <= 3; number++) {
                all.addAll(episode(journey, script, boardId, number, prop.at("/resource/id").asText()));
            }
            var args = new HashMap<String, Object>(Map.of("scriptRef", String.valueOf(script), "policyRef", "BALANCED_SHOWRUNNER",
                    "cap", 4000, "deadline", Instant.now().plusSeconds(900).toString(),
                    "idempotencyKey", UUID.randomUUID().toString(), "mode", "check"));
            var unplanned = journey.call("season_submit", args);
            assertThat(unplanned.at("/quote/total").asLong()).isEqualTo(5370);
            assertThat(unplanned.required("blockers").toString()).contains("预算超限", "第 1 集镜头 " + all.get(13).getId() + " 请补齐尾帧提示词");
            for (int i = 0; i < all.size(); i++) {
                if (i % 25 >= 12) {
                    var shot = all.get(i);
                    var local = router.classifyAndRouteShot(project, new ClassifyAndRouteRequest(
                            shot.getStoryboardEpisodeId(), shot.getId(), "B_TRANSITION", null, null, null,
                            false, null, null, null, List.of(), null, null, true, Map.of()));
                    assertThat(local.selectedGenerationMode()).isEqualTo("STATIC_25D_MOTION");
                }
            }
            var mixed = journey.call("season_submit", args);
            assertThat(mixed.required("blockers")).isEmpty();
            for (int n = 1; n <= 3; n++) {
                assertThat(mixed.at("/quote/estimates/" + n).asLong()).isEqualTo(1010);
            }
            assertThat(mixed.at("/quote/total").asLong()).isEqualTo(3030);
            assertThat(journey.call("season_submit", args).required("planHash")).isEqualTo(mixed.required("planHash"));
            route(journey, all.get(1), "S_HERO");
            var samePrice = changed(journey, args, mixed, 3030);

            var switched = all.get(12);
            assertThat(rawRequest(administrator, "PUT", "/api/supervision/projects/" + project + "/model-policies",
                    Map.of("layer", "PROJECT", "subject", "*", "modality", "VIDEO", "modelId", videoModel)).statusCode()).isEqualTo(200);
            route(journey, switched, "B_TRANSITION");
            var retained = journey.write("shot_tier_classify_and_route", Map.of("shotId", switched.getId().toString()));
            assertThat(retained.at("/plan/shotTier").asText()).isEqualTo("B_TRANSITION");
            assertThat(retained.at("/plan/selectedGenerationMode").asText()).isEqualTo("STATIC_25D_MOTION");
            var reset = journey.write("shot_tier_classify_and_route",
                    Map.of("shotId", switched.getId().toString(), "preferZeroGpu25d", false));
            assertThat(reset.at("/plan/selectedGenerationMode").asText()).isEqualTo("FIRST_FRAME_I2V");
            route(journey, switched, "B_TRANSITION");
            route(journey, switched, "A_CORE");
            var cloud = changed(journey, args, samePrice, 3090);
            assertThat(cloud.required("blockers")).isEmpty();
            route(journey, switched, "B_TRANSITION");
            var restored = changed(journey, args, cloud, 3030);

            var first = all.getFirst();
            first.setFirstFrameImageUrl(MediaReference.of(journey.upload(frame, "image/png")));
            first.setFirstFramePrompt("");
            storyboardItemMapper.updateById(first);
            var bound = changed(journey, args, restored, 3020);
            assertThat(bound.required("blockers")).isEmpty();
            first.setLastFrameImageUrl(first.getFirstFrameImageUrl());
            first.setLastFramePrompt("");
            storyboardItemMapper.updateById(first);
            var pair = changed(journey, args, bound, 3010);
            assertThat(pair.required("blockers")).isEmpty();
            switched.setFirstFrameImageUrl(first.getFirstFrameImageUrl());
            switched.setFirstFramePrompt("");
            storyboardItemMapper.updateById(switched);
            var reused = changed(journey, args, pair, 3000);
            assertThat(reused.required("blockers")).isEmpty();
            journey.write("model_profile_upsert", Map.of("modelCode", "PARALLAX_25D_FFMPEG",
                    "generationMode", "STATIC_25D_MOTION", "dialectFamily", "KEN_BURNS_25D_SPEC", "enabled", false));
            assertThat(journey.call("season_submit", args).required("blockers").toString()).contains("STATIC_25D_MOTION");

            switched.setShotType("特写");
            switched.setDialogue("再见");
            storyboardItemMapper.updateById(switched);
            var blocked = journey.call("season_submit", args);
            assertThat(blocked.at("/quote/total").asLong()).isEqualTo(3064);
            assertThat(blocked.required("blockers").toString()).contains("第 1 集镜头 " + switched.getId(), "LIPSYNC_REQUIRED", "云端");
            var denied = client.call("shot_b_tier_25d_render", Map.of("projectId", journey.project,
                    "shotId", switched.getId().toString(), "stillImageMediaId", MediaReference.id(switched.getFirstFrameImageUrl()),
                    "motionPreset", "SLOW_PUSH_IN", "durationSec", 4, "requestId", UUID.randomUUID().toString()));
            assertThat(denied.at("/error/code").asText()).isEqualTo("LIPSYNC_REQUIRED");
            var reclassified = client.call("shot_tier_classify_and_route", Map.of("projectId", journey.project,
                    "shotId", switched.getId().toString(), "requestId", UUID.randomUUID().toString()));
            assertThat(reclassified.at("/error/code").asText()).isEqualTo("LIPSYNC_REQUIRED");
        }
    }

    private JsonNode changed(Wave71bJourney journey, Map<String, Object> args, JsonNode old, long total) throws Exception {
        var check = journey.call("season_submit", args);
        assertThat(check.at("/quote/total").asLong()).isEqualTo(total);
        assertThat(check.required("planHash")).isNotEqualTo(old.required("planHash"));
        var run = new HashMap<>(args);
        run.put("mode", "run");
        run.put("projectId", journey.project);
        run.put("planHash", old.required("planHash").asText());
        assertThat(journey.client.call("season_submit", run).at("/error/code").asText()).isEqualTo("PLAN_STALE");
        return check;
    }

    private List<StoryboardItem> episode(Wave71bJourney journey, long script, long board, int number, String prop) throws Exception {
        var source = ScriptEpisode.builder().scriptId(script).episodeNumber(number).title("山门").rawContent("少年登山").build();
        scripts.insert(source);
        var episode = StoryboardEpisode.builder().storyboardId(board).scriptEpisodeId(source.getId())
                .episodeNumber(number).title("山门").version(0).build();
        storyboardEpisodeMapper.insert(episode);
        var scene = StoryboardScene.builder().storyboardId(board).episodeId(episode.getId())
                .sceneNumber("S1").sceneHeading("山门").version(0).build();
        storyboardSceneMapper.insert(scene);
        journey.write("world_state_delta_apply", Map.of("entityKey", "ASSET:" + prop, "episodeNo", number, "entryLocationSceneCode", "S1"));
        var items = new ArrayList<StoryboardItem>();
        for (int i = 0; i < 25; i++) {
            var shot = StoryboardItem.builder().storyboardId(board).storyboardEpisodeId(episode.getId()).storyboardSceneId(scene.getId())
                    .shotNumber("S1-" + i).sortOrder(i).version(0).duration(BigDecimal.valueOf(4)).content("少年登上石阶")
                    .firstFramePrompt("短发少年穿黑色风衣站在山门前").lastFramePrompt(i <= 12 ? "少年回头望向石阶" : null)
                    .dialogue(i < 10 ? "出发" : null).build();
            storyboardItemMapper.insert(shot);
            if (i < 12) {
                route(journey, shot, i == 0 ? "S_HERO" : "A_CORE");
            }
            items.add(shot);
        }
        var contract = journey.write("narrative_contract_upsert", Map.of("episodeId", episode.getId().toString(),
                "episodeNumber", number, "isFinale", number == 3));
        journey.write("narrative_beat_upsert", Map.of("episodeNumber", number, "beatOrder", 1, "beatType", "OPENING_3S_HOOK",
                "summary", "灯光忽然熄灭", "startEstSec", 0, "durationEstSec", 3, "actionDensityScore", 95,
                "linkedShotIds", List.of(items.getFirst().getId().toString())));
        if (number < 3) {
            journey.write("narrative_beat_upsert", Map.of("episodeNumber", number, "beatOrder", 2, "beatType", "CLIFFHANGER_CUT",
                    "summary", "石门忽然打开", "startEstSec", 96, "durationEstSec", 4, "tensionScore", 95));
        }
        journey.write("narrative_gate_commit", Map.of("episodeId", episode.getId().toString(), "episodeNumber", number,
                "expectedVersion", contract.at("/contract/version").asInt()));
        return items;
    }

    private void route(Wave71bJourney journey, StoryboardItem shot, String tier) throws Exception {
        var response = journey.write("shot_tier_classify_and_route", Map.of("shotId", shot.getId().toString(),
                "explicitTier", tier, "preferZeroGpu25d", tier.equals("B_TRANSITION")));
        assertThat(response.at("/plan/shotTier").asText()).isEqualTo(tier);
        assertThat("STATIC_25D_MOTION".equals(response.at("/plan/selectedGenerationMode").asText())).isEqualTo(tier.equals("B_TRANSITION"));
    }
}
