package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeEpisodeContractEntity;
import com.stonewu.fusion.entity.supervision.phase4b.WorldStateSnapshotEntity;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeEpisodeContractMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.WorldStateSnapshotMapper;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.stonewu.fusion.service.supervision.ApprovalScope;
import com.stonewu.fusion.service.supervision.FormalAdmissionService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AnimaticFirstAdmissionIT extends Wave71bSandbox {
    @Autowired ApprovalDependencyDigestService dependencies;
    @Autowired FormalAdmissionService admission;
    @Autowired DecisionInboxMapper decisions;
    @Autowired NarrativeEpisodeContractMapper contracts;
    @Autowired WorldStateSnapshotMapper snapshots;

    // 按先签预演、后补准入资料的生产顺序，逐步重算两张审批单与单镜终签。
    @Test
    void signedCutAllowsOnlyFirstMetadataAndIgnoresDownstreamWork() throws Exception {
        for (var id : List.of(imageModel, textModel, videoModel, voiceModel)) {
            var model = models.selectById(id);
            model.setDefaultModel(true);
            models.updateById(model);
        }
        try (var client = new Wave71bClient.Jdk(port, credential)) {
            var j = new Wave71bJourney(client);
            long project = Long.parseLong(j.project);
            String board = j.workspace.at("/storyboard/id").asText();
            j.episode = j.write("storyboard_create", Map.of("kind", "episode", "parentId", board,
                    "expectedParentVersion", 0, "fields", Map.of("title", "山门", "episodeNumber", 1))).at("/resource/id").asText();
            j.scene = j.write("storyboard_create", Map.of("kind", "scene", "parentId", j.episode,
                    "expectedParentVersion", 0, "fields", Map.of("sceneNumber", "S1", "sceneHeading", "山门"))).at("/resource/id").asText();
            var place = j.write("asset_create", Map.of("kind", "asset", "fields", Map.of("name", "山门", "type", "scene")));
            String image = j.upload(frame, "image/png");
            String sample = j.upload(wave, "audio/wav");
            String video = j.upload(clip, "video/mp4");
            var first = shot(j, 1, place.at("/initialItem/id").asLong(), image, video);
            var second = shot(j, 2, place.at("/initialItem/id").asLong(), image, video);
            String prop = j.write("asset_create", Map.of("kind", "asset", "fields", Map.of("name", "灯", "type", "prop")))
                    .at("/resource/id").asText();
            j.write("anchor_matrix_upsert", Map.of("targetKind", "PROP", "targetId", prop, "propDetailMediaId", image));
            j.write("anchor_matrix_completeness_gate", Map.of("targetKind", "PROP", "targetId", prop));
            for (var item : List.of(first, second)) {
                j.write("view_aware_ref_pack_compile", Map.of("shotId", item.getId().toString(), "propAssetIds", List.of(prop)));
            }
            j.shot = first.getId().toString();
            j.write("vocal_acting_score_upsert", Map.of("shotId", j.shot, "episodeId", j.episode,
                    "dialogueText", "再见", "emotionTag", "SAD", "sourceAudioMediaId", sample));
            assertThat(j.write("vocal_prosody_emotion_gate", Map.of("shotId", j.shot, "episodeId", j.episode))
                    .at("/report/gatePassed").asBoolean()).isTrue();
            j.run = j.write("run_create_or_get", Map.of("runCode", "E01", "episodeRange", "E01", "directorAgentId", "director"))
                    .at("/run/id").asText();
            var tickets = review(j);
            for (var shot : List.of(first, second)) {
                var input = storyboardItemMapper.selectById(shot.getId());
                var legacy = dependencies.visual(project, input, ApprovalScope.SHOT_SIGNOFF);
                var cut = dependencies.visual(project, input, ApprovalScope.EPISODE_CUT);
                assertThat(cut.snapshot()).isEqualTo(legacy.snapshot());
                assertThat(cut.dependencyDigest()).isEqualTo(legacy.dependencyDigest());
            }
            checkReviews(tickets, j);
            initializeThroughMcp(j, tickets, project, first.getId());
            var prior = signoff(project, first);
            for (var shot : List.of(first, second)) {
                compile(j, shot);
                checkReviews(tickets, j);
            }
            var prompted = signoff(project, first);
            assertThat(prompted).isNotEqualTo(prior);
            assertThat(admission.check(project, first.getId()).missingGates()).isEmpty();
            String job = j.write("dialogue_tts_submit", Map.of("shotId", j.shot, "expectedVersion", 0,
                    "purpose", "FORMAL_PRINCIPAL_SHOOT", "audioModelId", voiceModel, "productionRunId", j.run,
                    "runEpoch", 1, "businessIntentKey", UUID.randomUUID().toString())).required("jobId").asText();
            var done = j.event("MEDIA_GENERATION_TERMINAL");
            assertThat(done.required("submissionKey").asText()).isEqualTo(job);
            assertThat(done.required("terminalStatus").asText()).isEqualTo("SUCCEEDED");
            var voiced = signoff(project, first);
            assertThat(voiced).isNotEqualTo(prompted);
            checkReviews(tickets, j);
            j.write("dialogue_audio_bind", Map.of("shotId", j.shot, "dialogueText", "再见", "syncShotDuration", false,
                    "audioMediaId", done.at("/mediaResourceIds/0").asText()));
            var bound = signoff(project, first);
            assertThat(bound).isNotEqualTo(voiced);
            checkReviews(tickets, j);
            var target = Map.of("mediaResourceId", video, "targetKind", "shot", "targetId", j.shot);
            j.write("media_precheck_run", target);
            var checked = signoff(project, first);
            assertThat(checked).isNotEqualTo(bound);
            checkReviews(tickets, j);
            j.write("vlm_critic_evaluate", target);
            assertThat(signoff(project, first)).isNotEqualTo(checked);
            checkReviews(tickets, j);
            assertThat(admission.check(project, second.getId()).missingGates()).isEmpty();
            first.setLastFrameImageUrl(MediaReference.of(image));
            storyboardItemMapper.updateById(first);
            assertThat(admission.check(project, second.getId()).missingGates()).contains("ANIMATIC_APPROVED");
        }
    }

    // 只读评估不能代替落库，首次通过后新请求也不能覆写。空道具不得凭空满足世界状态门禁。
    private void initializeThroughMcp(Wave71bJourney j, List<DecisionInboxEntity> tickets, long project, long shot) throws Exception {
        var contract = Map.of("episodeId", j.episode, "episodeNumber", 1, "isFinale", true);
        j.write("narrative_contract_upsert", contract);
        checkReviews(tickets, j);
        var beat = Map.of("episodeNumber", 1, "beatOrder", 1, "beatType", "OPENING_3S_HOOK",
                "summary", "灯光忽然熄灭", "startEstSec", 0, "durationEstSec", 3, "actionDensityScore", 95,
                "tensionScore", 95, "linkedShotIds", List.of(j.shot));
        j.write("narrative_beat_upsert", beat);
        assertThat(j.call("narrative_gate_evaluate", Map.of("episodeNumber", 1)).at("/episodeGate/gatePassed").asBoolean()).isTrue();
        assertThat(admission.check(project, shot).missingGates()).contains("EPISTEMIC_NO_LEAK", "WORLD_STATE_CONTINUITY_PASS");
        assertThat(j.write("narrative_gate_commit", Map.of("episodeId", j.episode, "episodeNumber", 1, "expectedVersion", 0))
                .required("gatePassed").asBoolean()).isTrue();
        checkReviews(tickets, j);
        var saved = contracts.selectOne(Wrappers.<NarrativeEpisodeContractEntity>lambdaQuery()
                .eq(NarrativeEpisodeContractEntity::getProjectId, project).eq(NarrativeEpisodeContractEntity::getEpisodeNumber, 1));
        assertThat(saved.getGatePassed()).isOne();
        locked(j, "narrative_gate_commit", Map.of("episodeId", j.episode, "episodeNumber", 1, "expectedVersion", saved.getVersion()));
        locked(j, "narrative_beat_upsert", beat);
        locked(j, "narrative_contract_upsert", contract);
        String key = "storyboardEpisode:" + j.episode;
        locked(j, "world_state_delta_apply", Map.of("entityKey", key, "episodeNo", 1, "entryProps", List.of("   ")));
        assertThat(snapshots.selectCount(Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                .eq(WorldStateSnapshotEntity::getProjectId, project).eq(WorldStateSnapshotEntity::getEpisodeNo, 1))).isZero();
        assertThat(admission.check(project, shot).missingGates()).contains("WORLD_STATE_CONTINUITY_PASS").doesNotContain("EPISTEMIC_NO_LEAK");
        var entry = Map.of("entityKey", key, "episodeNo", 1, "entryLocationSceneCode", "S1");
        assertThat(j.write("world_state_delta_apply", entry).at("/snapshot/boundaryType").asText()).isEqualTo("ENTRY");
        locked(j, "world_state_delta_apply", entry);
        assertThat(admission.check(project, shot).missingGates()).containsExactly("PROMPT_8DIM_COMPLETE");
        checkReviews(tickets, j);
    }

    private StoryboardItem shot(Wave71bJourney j, int index, long location, String image, String video) {
        var item = StoryboardItem.builder().storyboardId(j.workspace.at("/storyboard/id").asLong())
                .storyboardEpisodeId(Long.valueOf(j.episode)).storyboardSceneId(Long.valueOf(j.scene))
                .sceneAssetItemId(location).sortOrder(index).version(0).firstFrameImageUrl(MediaReference.of(image))
                .shotNumber("S1-" + index).duration(BigDecimal.valueOf(4)).dialogue(index == 1 ? "再见" : null)
                .content("少年提灯抬头").videoUrl(MediaReference.of(video)).build();
        storyboardItemMapper.insert(item);
        return item;
    }

    private List<DecisionInboxEntity> review(Wave71bJourney j) throws Exception {
        j.write("table_read_render", Map.of("episodeId", j.episode));
        assertThat(j.event("RENDER_TERMINAL").required("status").asText()).isEqualTo("COMPLETED");
        var table = j.write("table_read_approve_or_get", Map.of("episodeId", j.episode, "action", "GET")).required("session");
        var preview = j.write("animatic_render", Map.of("episodeId", j.episode, "submitMilestoneLock", false,
                "width", 640, "height", 360));
        assertThat(j.event("RENDER_TERMINAL").required("status").asText()).isEqualTo("COMPLETED");
        var read = j.write("table_read_request", Map.of("episodeId", j.episode, "runId", j.run,
                "expectedVersion", table.required("targetVersion").asInt()));
        var cut = j.write("animatic_request", Map.of("manifestId", preview.required("manifestId").asText(), "runId", j.run,
                "expectedVersion", preview.required("targetVersion").asInt() + 1));
        sign(j.project, read);
        sign(j.project, cut);
        return List.of(ticket(read), ticket(cut));
    }

    private DecisionInboxEntity ticket(JsonNode request) {
        var ticket = decisions.selectById(request.required("decisionId").asLong());
        assertThat(ticket.getStatus()).isEqualTo("APPROVED_LOCKED");
        assertThat(ticket.getDependencyDigest()).isEqualTo(request.required("dependencyDigest").asText());
        return ticket;
    }

    private void checkReviews(List<DecisionInboxEntity> tickets, Wave71bJourney j) {
        for (var ticket : tickets) {
            assertThat(dependencies.current(ticket, List.of(Long.valueOf(j.episode)))).as(ticket.getCategory()).isTrue();
            assertThat(decisions.selectById(ticket.getId()).getDependencyDigest()).isEqualTo(ticket.getDependencyDigest());
        }
    }

    private String signoff(long project, StoryboardItem item) {
        return dependencies.target(project, TargetKinds.SHOT, item.getId()).dependencyDigest();
    }

    private void locked(Wave71bJourney j, String tool, Map<String, ?> fields) throws Exception {
        var args = new HashMap<String, Object>(fields);
        args.put("projectId", j.project);
        args.put("requestId", UUID.randomUUID().toString());
        assertThat(j.client.call(tool, args).at("/error/code").asText()).isEqualTo("LOCKED_OVERWRITE_FORBIDDEN");
    }

    private void compile(Wave71bJourney j, StoryboardItem item) throws Exception {
        var slots = Map.of("subjectVariantAnchors", "穿黑色风衣的短发青年站在石阶上",
                "sceneLightingAnchor", "雨夜走廊左侧暖色灯光映在潮湿的地面上", "framingAndAxis", "MS 中景平视，人物保持画面右侧",
                "cameraMovement", "STATIC_LOCK", "initialFrameState", "开场青年面向画面右侧，手掌轻触门框",
                "atomicActionArc", "青年缓缓抬眼望向画面左侧的窗外", "endFrameHandoffState", "结束时青年视线停在左侧窗口，身体不动",
                "styleAndNegativeGuards", "胶片质感，禁止多肢体和画面闪烁");
        assertThat(j.write("video_prompt_compile", Map.of("shotId", item.getId().toString(), "episodeId", j.episode,
                "sceneId", j.scene, "slots", slots, "targetDurationSec", 4, "syncToStoryboard", false))
                .at("/spec/gatePassed").asBoolean()).isTrue();
    }
}
