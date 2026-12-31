package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.generation.GenerationSubmissionEntity;
import com.stonewu.fusion.entity.supervision.ChargeReservation;
import com.stonewu.fusion.mapper.generation.GenerationSubmissionMapper;
import com.stonewu.fusion.mapper.supervision.ChargeReservationMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.PerformanceDialogueTrackMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.entity.supervision.phase3a.PerformanceDialogueTrackEntity;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonEpisodeDagNodeEntity;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonEpisodeDagNodeMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonBatchRunMapper;
import com.stonewu.fusion.service.supervision.FormalAdmissionService;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
import com.stonewu.fusion.service.supervision.season.SeasonProvider;
import com.stonewu.fusion.service.supervision.season.SeasonChunks;
import com.stonewu.fusion.service.supervision.season.SeasonQueue;
import com.stonewu.fusion.service.media.MediaReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.*;

import static org.assertj.core.api.Assertions.*;

class SeasonAdmissionIT extends Wave71bSandbox {
    @Autowired FormalAdmissionService admission;
    @Autowired DecisionInboxService inbox;
    @Autowired SeasonEpisodeDagNodeMapper nodes;
    @Autowired VocalProsodyAndAcousticService vocals;
    @Autowired SeasonProvider provider;
    @Autowired GenerationSubmissionMapper submissions;
    @Autowired ChargeReservationMapper charges;
    @Autowired SeasonBatchRunMapper batches;
    @Autowired SeasonChunks chunks;
    @Autowired PerformanceDialogueTrackMapper tracks;
    @Autowired ShotTierRoutingPlanMapper routes;

    private final AtomicInteger spokenChecks = new AtomicInteger();
    private final AtomicInteger silentChecks = new AtomicInteger();

    @Override
    void verifyVisionInput(JsonNode input) {
        assertThat(input.toString()).contains("image/png");
        if (input.toString().contains("input_audio")) {
            spokenChecks.incrementAndGet();
        } else {
            silentChecks.incrementAndGet();
        }
    }

    @Test
    void realSeasonSignsBothRendersAndDispatchesMixedRoutes() throws Exception {
        // 对齐回环音频的持续发声，提供可真实解码的下半幅运动信号。
        process("ffmpeg", "-y", "-v", "error", "-f", "lavfi", "-i",
                "testsrc2=size=640x360:rate=24:duration=4,drawbox=x=235:y=200:w=170:h=90:color=white:t=fill:enable='lt(mod(t,0.2),0.1)'",
                "-i", wave.toString(), "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", clip.toString());
        assertThat(provider.getClass().getSimpleName()).isEqualTo("McpSeasonProvider");
        for (var id : List.of(imageModel, textModel, videoModel, voiceModel)) {
            var model = models.selectById(id);
            model.setDefaultModel(true);
            models.updateById(model);
        }
        try (var client = new Wave71bClient.Jdk(port, credential)) {
            var journey = new Wave71bJourney(client);
            long project = Long.parseLong(journey.project);
            String script = journey.workspace.at("/script/id").asText();
            long boardId = journey.workspace.at("/storyboard/id").asLong();
            var board = storyboardMapper.selectById(boardId);
            board.setScriptId(Long.parseLong(script));
            storyboardMapper.updateById(board);
            String source = journey.write("script_create", Map.of("kind", "episode", "parentId", script,
                    "expectedParentVersion", 0, "fields", Map.of("title", "山门", "episodeNumber", 1,
                            "rawContent", "少年穿过山门，回望石阶。"))).at("/resource/id").asText();
            String episode = journey.write("storyboard_create", Map.of("kind", "episode", "parentId", String.valueOf(boardId),
                    "expectedParentVersion", storyboardMapper.selectById(boardId).getVersion(), "fields",
                    Map.of("title", "山门", "episodeNumber", 1, "scriptEpisodeId", source))).at("/resource/id").asText();
            String scene = journey.write("storyboard_create", Map.of("kind", "scene", "parentId", episode,
                    "expectedParentVersion", 0, "fields", Map.of("sceneNumber", "S1", "sceneHeading", "山门"))).at("/resource/id").asText();
            long location = journey.write("asset_create", Map.of("kind", "asset", "fields",
                    Map.of("name", "山门", "type", "scene"))).at("/initialItem/id").asLong();
            var asset = journey.write("asset_create", Map.of("kind", "asset", "fields", Map.of("name", "灯", "type", "prop")));
            String prop = asset.at("/resource/id").asText();
            String propItem = asset.at("/initialItem/id").asText();
            String anchor = journey.upload(frame, "image/png");
            journey.write("anchor_matrix_upsert", Map.of("targetKind", "PROP", "targetId", prop, "propDetailMediaId", anchor));
            journey.write("anchor_matrix_completeness_gate", Map.of("targetKind", "PROP", "targetId", prop));
            journey.write("world_state_delta_apply", Map.of("entityKey", "storyboardEpisode:" + episode,
                    "episodeNo", 1, "entryLocationSceneCode", "S1", "entryProps", List.of("ASSET:" + prop)));
            var ids = new ArrayList<Long>();
            // 定调五镜里的单帧镜头复用首图，第六镜在分集节点首次生图。
            for (int n = 0; n < 6; n++) {
                var shot = StoryboardItem.builder().storyboardId(boardId).storyboardEpisodeId(Long.valueOf(episode))
                        .storyboardSceneId(Long.valueOf(scene)).sceneAssetItemId(location).version(0).sortOrder(n + 2).shotNumber("S1-" + n)
                        .firstFrameImageUrl(n == 5 ? null : MediaReference.of(anchor)).propIds("[" + propItem + "]")
                        .firstFramePrompt(n == 5 ? "穿黑色风衣的短发青年站在石阶上，开场人物面朝右侧" : null)
                        .lastFrameImageUrl(n < 4 ? MediaReference.of(anchor) : null).cameraMovement("STATIC_LOCK")
                        .cameraAngle("MS 中景平视，人物保持画面右侧").sceneExpectation("雨夜走廊左侧暖色灯光映在潮湿的地面上")
                        .content(n == 0 || n == 4 ? "青年缓缓抬眼望向画面左侧的窗外" : "空镜山门石阶上的灯光逐渐变暗")
                        .dialogue(n == 0 ? "再见" : n == 4 ? "出发" : null).duration(BigDecimal.valueOf(4))
                        .videoPrompt("胶片质感，禁止多肢体和画面闪烁").build();
                storyboardItemMapper.insert(shot);
                ids.add(shot.getId());
            }
            expectedShot = ids.getFirst().toString();
            var contract = journey.write("narrative_contract_upsert", Map.of("episodeId", episode, "episodeNumber", 1, "isFinale", true));
            journey.write("narrative_beat_upsert", Map.of("episodeNumber", 1, "beatOrder", 1, "beatType", "OPENING_3S_HOOK",
                    "summary", "灯光忽然熄灭", "startEstSec", 0, "durationEstSec", 3, "actionDensityScore", 95,
                    "tensionScore", 95, "linkedShotIds", List.of(expectedShot)));
            journey.write("narrative_gate_commit", Map.of("episodeId", episode, "episodeNumber", 1,
                    "expectedVersion", contract.at("/contract/version").asInt()));
            journey.write("model_profile_upsert", Map.of("modelCode", "sora-2", "generationMode", "FIRST_FRAME_I2V",
                    "dialectFamily", "STRUCTURED_8SLOT_H3", "costUnitsPerSec", 2.5, "enabled", true));
            for (long id : ids.subList(4, 6)) {
                var route = journey.write("shot_tier_classify_and_route", Map.of("shotId", String.valueOf(id),
                        "explicitTier", "B_TRANSITION", "preferZeroGpu25d", true));
                assertThat(route.at("/plan/selectedGenerationMode").asText()).isEqualTo("STATIC_25D_MOTION");
            }
            imageEntered = new CountDownLatch(2);
            var args = new HashMap<String, Object>(Map.of("scriptRef", script, "policyRef", "BALANCED_SHOWRUNNER",
                    "cap", 10000, "deadline", Instant.now().plusSeconds(900).toString(),
                    "idempotencyKey", UUID.randomUUID().toString(), "mode", "check"));
            var check = journey.call("season_submit", args);
            assertThat(check.get("blockers")).isEmpty();
            args.put("mode", "run");
            args.put("planHash", check.get("planHash").asText());
            var receipt = journey.call("season_submit", args);
            long cursor = 0;
            var stages = new LinkedHashSet<String>();
            PerformanceDialogueTrackEntity approvedVoice = null;
            boolean done = false;
            for (int cycle = 0; cycle < 70 && !done; cycle++) {
                var page = journey.call("season_changes", Map.of("runId", receipt.get("runId").asText(),
                        "cursor", cursor, "wait", 6, "limit", 100));
                cursor = page.get("nextCursor").asLong();
                for (var delta : page.get("deltas")) {
                    String status = delta.get("status").asText();
                    assertThat(status).as("节点变化 %s", delta).isNotIn("FAILED", "LIMIT_REACHED", "STALE");
                    if ("WAITING_HUMAN".equals(status)) {
                        if (delta.get("episode").asInt() > 0) {
                            var child = delta.at("/group/children/0");
                            var command = Map.of("action", "APPROVE_AND_LOCK", "expectedVersion", child.required("version"),
                                    "targetVersion", child.required("targetVersion"), "dependencyDigest", child.required("dependencyDigest"));
                            var separate = rawPost(administrator, "/api/supervision/projects/" + project
                                    + "/decisions/" + child.required("decisionId").asLong() + "/decide", command);
                            assertThat(separate.statusCode()).isEqualTo(409);
                            assertThat(vocals.getTableRead(project, Long.valueOf(episode)).humanApproved()).isFalse();
                            assertThat(admission.check(project, ids.getFirst()).missingGates())
                                    .containsExactlyInAnyOrder("ANIMATIC_APPROVED", "TABLE_READ_APPROVED");
                        }
                        approve(project, delta);
                        stages.add(delta.get("stage").asText());
                        if (delta.get("episode").asInt() > 0) {
                            var children = delta.at("/group/children");
                            assertThat(children.size()).isEqualTo(2);
                            assertThat(children.get(0).get("category").asText()).isEqualTo("TABLE_READ");
                            assertThat(children.get(1).get("category").asText()).isEqualTo("ANIMATIC_PRE_VIZ");
                            for (var item : children) {
                                var approved = inbox.get(project, item.get("decisionId").longValue());
                                assertThat(approved.decidedBy()).isEqualTo(actorId);
                                assertThat(approved.status()).isEqualTo("APPROVED_LOCKED");
                            }
                            assertThat(vocals.getTableRead(project, Long.valueOf(episode)).approvedBy()).isEqualTo(actorId);
                            assertThat(admission.check(project, ids.getLast()).missingGates()).isEmpty();
                            approvedVoice = tracks.selectForUpdate(project, ids.get(4));
                            assertThat(approvedVoice.getDeliveryMode()).isEqualTo("OFF_SCREEN_VO");
                            assertThat(approvedVoice.getDialogueAudioMediaId()).isNull();
                        }
                    }
                    if ("COMPLETED".equals(status)) {
                        done = true;
                    }
                }
            }
            assertThat(done).isTrue();
            assertThat(stages).containsExactly("SEASON_BIBLE_LOCK", "EP_ANIMATIC_GATE");
            var graph = nodes.selectList(Wrappers.<SeasonEpisodeDagNodeEntity>lambdaQuery()
                    .eq(SeasonEpisodeDagNodeEntity::getBatchId, receipt.get("batchId").asLong()));
            assertThat(graph).hasSize(5).allMatch(n -> "SUCCEEDED".equals(n.getStatus()));
            assertThat(videoSubmits.get()).isOne();
            var videos = graph.stream().filter(n -> "EP_VIDEO_GENERATION".equals(n.getStageCode())).findFirst().orElseThrow();
            var artifacts = mapper.readTree(videos.getProgressJson()).required("artifacts");
            int local = 0;
            for (long id : ids) {
                var proof = artifacts.required(String.valueOf(id));
                if ("STATIC_25D_MOTION".equals(proof.required("generationMode").asText())) {
                    local++;
                    assertThat(proof.required("renderTrackType").asText()).isEqualTo("B_TIER_LAYERED_25D");
                } else {
                    assertThat(proof.required("renderTrackType").asText()).isEqualTo("CLOUD_SYNC_VIDEO");
                }
                assertThat(proof.required("videoHash").asText()).hasSize(64);
                assertThat(storyboardItemMapper.selectById(id).getGeneratedVideoUrl())
                        .isEqualTo(MediaReference.of(proof.required("video").asText()));
            }
            assertThat(local).isEqualTo(5);
            assertThat(tracks.selectForUpdate(project, ids.get(4))).isEqualTo(approvedVoice);
            var voiced = artifacts.required(ids.get(4).toString());
            assertThat(voiced.required("formalVoiceHash").asText()).hasSize(64);
            assertThat(voiced.required("renderTrackType").asText()).isEqualTo("B_TIER_LAYERED_25D");
            var rendered = routes.selectByProjectAndShotForUpdate(project, ids.get(4));
            assertThat(mapper.readTree(rendered.getReferenceBindingsJson()).required("dialogueAudioMediaId"))
                    .isEqualTo(voiced.required("formalVoice"));
            // 不能把首图或听审导轨当作正式混音素材。
            var invalidAudio = new HashMap<String, Object>(Map.of("projectId", journey.project, "shotId", ids.get(4).toString(),
                    "stillImageMediaId", anchor, "dialogueAudioMediaId", anchor, "requestId", UUID.randomUUID().toString()));
            assertThat(client.call("shot_b_tier_25d_render", invalidAudio).at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");
            invalidAudio.put("dialogueAudioMediaId", voiced.required("voice").asText());
            invalidAudio.put("requestId", UUID.randomUUID().toString());
            assertThat(client.call("shot_b_tier_25d_render", invalidAudio).at("/error/code").asText()).isEqualTo("ARTIFACT_PURPOSE_MISMATCH");
            var storyboard = graph.stream().filter(n -> "EP_SCRIPT_STORYBOARD".equals(n.getStageCode())).findFirst().orElseThrow();
            var prepared = mapper.readTree(storyboard.getProgressJson()).required("artifacts");
            for (long id : ids.subList(4, 6)) {
                var proof = prepared.required(String.valueOf(id));
                assertThat(proof.required("generationMode").asText()).isEqualTo("STATIC_25D_MOTION");
                assertThat(proof.required("shotTier").asText()).isEqualTo("B_TRANSITION");
                assertThat(proof.required("first")).isEqualTo(proof.required("last"));
                assertThat(proof.required("firstHash")).isEqualTo(proof.required("lastHash"));
                assertThat(artifacts.required(String.valueOf(id)).required("renderTrackType").asText()).isEqualTo("B_TIER_LAYERED_25D");
            }
            assertThat(imageEntered.getCount()).isOne();
            var image = submissions.selectOne(Wrappers.<GenerationSubmissionEntity>lambdaQuery()
                    .eq(GenerationSubmissionEntity::getProjectId, project).eq(GenerationSubmissionEntity::getKind, "IMAGE"));
            var binding = mapper.readTree(image.getRoutingSnapshotJson());
            assertThat(binding.required("guideShotId").asLong()).isEqualTo(ids.getLast());
            assertThat(binding.required("guideFrame").asText()).isEqualTo("first");
            assertThat(charges.selectList(Wrappers.<ChargeReservation>lambdaQuery().eq(ChargeReservation::getProjectId, project)
                    .eq(ChargeReservation::getModality, "IMAGE"))).hasSize(1);
            // 同批次的成片不得在下一次开拍时继续借用已失效的原预演。
            assertThat(admission.check(project, ids.getFirst()).missingGates()).contains("ANIMATIC_APPROVED");
            assertThat(spokenChecks.get()).isPositive();
            assertThat(silentChecks.get()).isGreaterThanOrEqualTo(4);
            // 按真实分集节点重放最后一镜，验证预检后变成近景对白时拒绝发生在任何新请求之前。
            var changed = storyboardItemMapper.selectById(ids.getLast());
            storyboard.setProgressJson(mapper.writeValueAsString(Map.of("offset", 5, "artifacts", Map.of())));
            var claim = new SeasonQueue.Claim(batches.selectById(storyboard.getBatchId()), storyboard);
            changed.setDialogue("新加入的对白");
            storyboardItemMapper.updateById(changed);
            assertThat(chunks.execute(claim, () -> true).error()).isEqualTo("APPROVAL_EVIDENCE_STALE");
            changed.setShotType("近景");
            changed.setDialogue("停下");
            storyboardItemMapper.updateById(changed);
            var denied = chunks.execute(claim, () -> true);
            assertThat(denied.error()).isEqualTo("LIPSYNC_REQUIRED");
            assertThat(denied.shotId()).isEqualTo(ids.getLast().toString());
            assertThat(denied.retryable()).isFalse();
            assertThat(imageEntered.getCount()).isOne();
            System.out.printf("REAL_SEASON provider=%s gates=%s cloud=%d local=%d nodes=%d%n",
                    provider.getClass().getSimpleName(), stages, videoSubmits.get(), local, graph.size());
        }
    }

    private void approve(long project, JsonNode gate) throws Exception {
        var scope = Map.of("id", gate.get("decisionId").asLong(), "expectedVersion", gate.get("decisionVersion").asInt(),
                "targetVersion", gate.get("targetVersion").asInt(), "dependencyDigest", gate.get("dependencyDigest").asText());
        var result = restPost(administrator, "/api/supervision/projects/" + project + "/decisions/batch",
                Map.of("action", "APPROVE_AND_LOCK", "scopeIds", List.of(scope)));
        assertThat(result.at("/data/0/status").asText()).as("%s", result).isEqualTo("APPROVED_LOCKED");
    }
}
