package com.stonewu.fusion.integration;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

final class Wave71bJourney {
    final Wave71bClient client;
    final String project;
    final JsonNode workspace;
    long cursor;
    String episode;
    String hero;
    String scene;
    String shot;
    String run;

    Wave71bJourney(Wave71bClient client) throws Exception {
        this.client = client;
        client.initialize();
        var created = call("project_create", Map.of("name", "山门", "requestId", UUID.randomUUID().toString()));
        project = created.required("projectId").asText();
        workspace = created.required("workspace");
    }

    JsonNode call(String name, Map<String, ?> fields) throws Exception {
        var args = new HashMap<String, Object>(fields);
        if (!name.equals("project_create")) {
            args.put("projectId", project);
        }
        var result = client.call(name, args);
        assertThat(result.path("ok").asBoolean()).as("%s %s", name, result.path("error")).isTrue();
        return result.required("data");
    }

    JsonNode write(String name, Map<String, ?> fields) throws Exception {
        var args = new HashMap<String, Object>(fields);
        args.put("requestId", UUID.randomUUID().toString());
        return call(name, args);
    }

    static String sha(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    String upload(Path path, String mime) throws Exception {
        var data = Files.readAllBytes(path);
        var init = write("media_transfer", Map.of("action", "UPLOAD_INIT", "fileName", path.getFileName().toString(),
                "mimeType", mime, "totalBytes", data.length, "sha256", sha(data)));
        var transfer = init.required("transferId").asText();
        int size = init.required("chunkSize").asInt();
        for (int i = 0; i < init.required("chunkCount").asInt(); i++) {
            var block = Arrays.copyOfRange(data, i * size, Math.min(data.length, (i + 1) * size));
            var receipt = write("media_transfer", Map.of("action", "UPLOAD_CHUNK", "transferId", transfer,
                    "chunkIndex", i, "data", Base64.getEncoder().encodeToString(block)));
            assertThat(receipt.required("chunkIndex").asInt()).isEqualTo(i);
        }
        var info = write("media_transfer", Map.of("action", "UPLOAD_COMPLETE", "transferId", transfer));
        assertThat(info.required("sha256").asText()).isEqualTo(sha(data));
        return info.required("mediaResourceId").asText();
    }

    byte[] download(String id) throws Exception {
        var info = call("media_get", Map.of("mediaResourceId", id));
        var buffer = new ByteArrayOutputStream();
        assertThat(info.required("chunkCount").asInt()).isGreaterThan(1);
        for (int i = 0; i < info.required("chunkCount").asInt(); i++) {
            var block = client.read(project + "/media/" + id + "/chunks/" + i);
            assertThat(block.required("chunkIndex").asInt()).isEqualTo(i);
            assertThat(block.required("mediaResourceId").asText()).isEqualTo(id);
            buffer.write(Base64.getDecoder().decode(block.required("data").asText()));
        }
        var bytes = buffer.toByteArray();
        assertThat(bytes).hasSize(info.required("byteSize").asInt());
        assertThat(sha(bytes)).isEqualTo(info.required("sha256").asText());
        return bytes;
    }

    JsonNode event(String type) throws Exception {
        var page = write("work_subscribe", Map.of("tool", "fusion_event_outbox_pull",
                "arguments", Map.of("afterCursor", cursor, "eventTypes", List.of(type), "limit", 1, "waitMs", 20000)));
        assertThat(page.required("status").asText()).isEqualTo("OK");
        assertThat(page.required("events").size()).as("项目 %s 未收到 %s", project, type).isOne();
        var event = page.at("/events/0");
        assertThat(event.required("eventType").asText()).isEqualTo(type);
        assertThat(event.required("id").asLong()).isGreaterThan(cursor);
        cursor = page.required("nextCursor").asLong();
        return event.required("payload");
    }

    private String create(String kind, String parent, Map<String, ?> fields) throws Exception {
        return write("storyboard_create", Map.of("kind", kind, "parentId", parent, "expectedParentVersion", 0,
                "fields", fields)).at("/resource/id").asText();
    }

    private JsonNode asset(String type, String name) throws Exception {
        return write("asset_create", Map.of("kind", "asset", "fields", Map.of("name", name, "type", type)));
    }

    List<JsonNode> prepare(Path frame, Path wave) throws Exception {
        var script = write("script_create", Map.of("kind", "episode", "parentId", workspace.at("/script/id").asText(),
                "expectedParentVersion", 0, "fields", Map.of("title", "山门", "episodeNumber", 1,
                        "rawContent", "雨夜，山门的灯光忽然熄灭。少年提灯抬头。")));
        hero = asset("character", "少年").at("/resource/id").asText();
        var prop = asset("prop", "灯").at("/resource/id").asText();
        var place = asset("scene", "山门").at("/initialItem/id").asText();
        episode = create("episode", workspace.at("/storyboard/id").asText(), Map.of("title", "山门",
                "episodeNumber", 1, "scriptEpisodeId", script.at("/resource/id").asText()));
        scene = create("scene", episode, Map.of("sceneNumber", "S1", "sceneHeading", "雨夜山门"));
        shot = create("shot", scene, Map.of("sceneAssetItemId", place, "content", "少年提灯抬头",
                "shotNumber", "1", "duration", 4, "dialogue", "再见", "firstFramePrompt", "雨夜少年提灯",
                "videoPrompt", "少年提灯抬头"));
        String image = upload(frame, "image/png");
        String audio = upload(wave, "audio/wav");
        write("media_bind", Map.of("targetKind", "shot", "targetId", shot, "expectedVersion", 0,
                "bindings", List.of(Map.of("slot", "firstFrame", "mediaResourceId", image))));
        write("anchor_matrix_upsert", Map.of("targetKind", "PROP", "targetId", prop, "propDetailMediaId", image));
        assertThat(write("anchor_matrix_completeness_gate", Map.of("targetKind", "PROP", "targetId", prop))
                .required("gatePassed").asBoolean()).isTrue();
        write("world_state_delta_apply", Map.of("entityKey", "storyboardEpisode:" + episode,
                "episodeNo", 1, "entryLocationSceneCode", "S1"));
        assertThat(write("view_aware_ref_pack_compile", Map.of("shotId", shot, "propAssetIds", List.of(prop)))
                .at("/refPack/readinessPassed").asBoolean()).isTrue();
        var contract = write("narrative_contract_upsert", Map.of("episodeId", episode, "episodeNumber", 1, "isFinale", true));
        write("narrative_beat_upsert", Map.of("episodeNumber", 1, "beatOrder", 1, "beatType", "OPENING_3S_HOOK",
                "summary", "灯光忽然熄灭", "startEstSec", 0, "durationEstSec", 3, "actionDensityScore", 95,
                "tensionScore", 95, "linkedShotIds", List.of(shot)));
        assertThat(write("narrative_gate_commit", Map.of("episodeId", episode, "episodeNumber", 1,
                "expectedVersion", contract.at("/contract/version").asInt())).required("gatePassed").asBoolean()).isTrue();
        write("vocal_acting_score_upsert", Map.of("shotId", shot, "episodeId", episode, "speakerCharacterId", hero,
                "dialogueText", "再见", "emotionTag", "SAD", "sourceAudioMediaId", audio));
        assertThat(write("vocal_prosody_emotion_gate", Map.of("shotId", shot, "episodeId", episode))
                .at("/report/gatePassed").asBoolean()).isTrue();
        var slots = Map.of("subjectVariantAnchors", "穿黑色风衣的短发青年站在石阶上",
                "sceneLightingAnchor", "雨夜走廊左侧暖色灯光映在潮湿的地面上", "framingAndAxis", "MS 中景平视，人物保持画面右侧",
                "cameraMovement", "STATIC_LOCK", "initialFrameState", "开场青年面向画面右侧，手掌轻触门框",
                "atomicActionArc", "青年缓缓抬眼望向画面左侧的窗外", "endFrameHandoffState", "结束时青年视线停在左侧窗口，身体不动",
                "styleAndNegativeGuards", "胶片质感，禁止多肢体和画面闪烁");
        assertThat(write("video_prompt_compile", Map.of("shotId", shot, "episodeId", episode, "sceneId", scene,
                "slots", slots, "modelProfile", "H3_DEFAULT", "targetDurationSec", 4, "syncToStoryboard", true))
                .at("/spec/gatePassed").asBoolean()).isTrue();
        write("performance_dialogue_route", Map.of("shotId", shot, "characterAssetId", hero, "dialogueText", "再见",
                "deliveryMode", "OFF_SCREEN_VO", "dialogueAudioMediaId", audio, "syncToPromptSpec", false));
        write("model_profile_upsert", Map.of("modelCode", "sora-2", "generationMode", "FIRST_FRAME_I2V",
                "dialectFamily", "STRUCTURED_8SLOT_H3", "costUnitsPerSec", 2.5, "enabled", true));
        var route = write("shot_tier_classify_and_route", Map.of("shotId", shot, "episodeId", episode,
                "explicitTier", "A_CORE", "explicitArchetype", "OPENING_HOOK", "targetDurationSec", 4,
                "firstFrameMediaId", image));
        assertThat(route.at("/plan/status").asText()).isEqualTo("ROUTED");
        run = write("run_create_or_get", Map.of("runCode", "E01", "episodeRange", "E01", "directorAgentId", "director"))
                .at("/run/id").asText();
        var queued = write("table_read_render", Map.of("episodeId", episode));
        var rendered = event("RENDER_TERMINAL");
        assertThat(rendered.required("renderJobId")).isEqualTo(queued.required("renderJobId"));
        assertThat(rendered.required("status").asText()).isEqualTo("COMPLETED");
        var table = write("table_read_approve_or_get", Map.of("episodeId", episode, "action", "GET")).required("session");
        var animatic = write("animatic_render", Map.of("episodeId", episode, "submitMilestoneLock", false,
                "width", 640, "height", 360));
        var finished = event("RENDER_TERMINAL");
        assertThat(finished.required("renderJobId").asLong()).isEqualTo(animatic.required("renderJobId").asLong());
        assertThat(finished.required("status").asText()).isEqualTo("COMPLETED");
        return List.of(write("table_read_request", Map.of("episodeId", episode, "runId", run,
                        "expectedVersion", table.required("targetVersion").asInt())),
                write("animatic_request", Map.of("manifestId", animatic.required("manifestId").asText(), "runId", run,
                        "expectedVersion", animatic.required("targetVersion").asInt() + 1)));
    }
}
