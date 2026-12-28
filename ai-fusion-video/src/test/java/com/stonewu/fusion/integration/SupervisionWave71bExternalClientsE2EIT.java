package com.stonewu.fusion.integration;

import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

class SupervisionWave71bExternalClientsE2EIT extends Wave71bSandbox {
    @TestFactory
    List<DynamicTest> externalClients() {
        var tests = new ArrayList<DynamicTest>();
        for (int i = 1; i <= 3; i++) {
            String a = clientCredentials.get(2 * i - 2);
            String b = clientCredentials.get(2 * i - 1);
            tests.add(dynamicTest("严格纯 MCP 往返组 JDK " + i, () -> deliver(new Wave71bClient.Jdk(port, a))));
            tests.add(dynamicTest("严格纯 MCP 往返组 OkHttp " + i, () -> deliver(new Wave71bClient.Ok(port, b))));
        }
        tests.add(dynamicTest("媒体 HTTP 辅助组 原件往返", this::httpMedia));
        tests.add(dynamicTest("分块契约 跨凭证与跨项目隔离、重传及摘要校验", this::mediaGuards));
        return tests;
    }

    private void deliver(Wave71bClient client) throws Exception {
        try (client) {
            var journey = new Wave71bJourney(client);
            var decisions = journey.prepare(frame, wave);
            for (var ticket : decisions) {
                sign(journey.project, ticket);
                var resolved = journey.event("DECISION_RESOLVED");
                assertThat(resolved.required("decisionId").asText()).isEqualTo(ticket.required("decisionId").asText());
                assertThat(resolved.required("status").asText()).isEqualTo("APPROVED_LOCKED");
            }
            assertThat(client.read(journey.project + "/admission/gaps").at("/items/0/passed").asBoolean()).isTrue();
            expectedShot = journey.shot;
            var submit = journey.write("work_submit", Map.of("tool", "fusion_storyboard_video_generate",
                    "businessIntentKey", "video-" + journey.shot, "arguments", Map.of("shotId", journey.shot,
                            "sceneId", journey.scene, "orchestrationModelId", textModel,
                            "productionRunId", journey.run, "runEpoch", 1)));
            var accepted = journey.event("DISPATCH_PLAN_SETTLED");
            assertThat(accepted.required("status").asText()).isEqualTo("ACCEPTED");
            assertThat(accepted.required("jobId")).isEqualTo(submit.required("runId"));
            assertThat(accepted.has("mediaResourceIds")).isFalse();
            var generated = journey.event("MEDIA_GENERATION_TERMINAL");
            assertThat(generated.required("terminalStatus").asText()).as(generated.toString()).isEqualTo("SUCCEEDED");
            assertThat(generated.required("stage").asText()).isEqualTo("GENERATION");
            assertThat(generated.required("targetId").asText()).isEqualTo(journey.shot);
            assertThat(generated.required("productionRunId").asText()).isEqualTo(journey.run);
            String media = generated.at("/mediaResourceIds/0").asText();
            var bound = journey.event("MEDIA_GENERATION_TERMINAL");
            assertThat(bound.required("stage").asText()).isEqualTo("WRITEBACK");
            assertThat(bound.required("submissionKey")).isEqualTo(generated.required("submissionKey"));
            assertThat(bound.at("/mediaResourceIds/0").asText()).isEqualTo(media);
            var qc = journey.write("vlm_critic_evaluate", Map.of("mediaResourceId", media, "targetKind", "shot",
                    "targetId", journey.shot));
            assertThat(qc.required("verdict").asText()).as(qc.toString()).isEqualTo("PASS");
            var reviewed = journey.event("GENERATION_COMPLETED");
            assertThat(reviewed.required("stage").asText()).isEqualTo("VLM_CRITIC_PASSED");
            assertThat(reviewed.required("reportId").asText()).isEqualTo(qc.required("id").asText());
            reviewDelivery(journey.project, journey.episode, journey.run);
            var master = journey.write("episode_master_render", Map.of("episodeId", journey.episode,
                    "width", 640, "height", 360, "fps", 24)).required("job");
            assertThat(master.required("qcPassed").asBoolean()).isTrue();
            byte[] bytes = journey.download(master.required("masteredVideoMediaId").asText());
            var file = Files.createTempFile(tempDir, "master-", ".mp4");
            Files.write(file, bytes);
            var probe = client.codec.readTree(process("ffprobe", "-v", "error", "-count_frames", "-show_entries",
                    "stream=codec_type,codec_name,nb_read_frames:format=duration", "-of", "json", file.toString()));
            assertThat(probe.required("streams").findValuesAsText("codec_type")).containsExactlyInAnyOrder("video", "audio");
            assertThat(probe.required("streams").findValuesAsText("codec_name")).containsExactlyInAnyOrder("h264", "aac");
            for (var stream : probe.required("streams")) {
                assertThat(stream.required("nb_read_frames").asInt()).isPositive();
            }
            assertThat(probe.at("/format/duration").asDouble()).isPositive();
            System.out.printf("COLD %s project=%s calls=%d chars=%d bytes=%d t35=%d t40=%d master=%d sha256=%s duration=%s%n",
                    client.getClass().getSimpleName(), journey.project, client.calls, client.chars, client.bytes,
                    client.tokens35, client.tokens40, bytes.length, Wave71bJourney.sha(bytes), probe.at("/format/duration").asText());
        }
    }

    private void mediaGuards() throws Exception {
        try (var writer = new Wave71bClient.Jdk(port, credential);
             var peer = new Wave71bClient.Ok(port, second);
             var readonly = new Wave71bClient.Jdk(port, reader)) {
            var j = new Wave71bJourney(writer);
            var other = new Wave71bJourney(peer);
            byte[] png = Files.readAllBytes(frame);
            var init = Map.of("action", "UPLOAD_INIT", "projectId", j.project, "requestId", UUID.randomUUID().toString(),
                    "fileName", "lamp.png", "mimeType", "image/png", "totalBytes", png.length, "sha256", "0".repeat(64));
            assertThat(readonly.call("media_transfer", init).at("/error/code").asText()).isEqualTo("ACCESS_DENIED");
            var transfer = writer.call("media_transfer", init).at("/data/transferId").asText();
            assertThat(transfer).isNotBlank();
            var block = Map.of("action", "UPLOAD_CHUNK", "projectId", j.project, "requestId", UUID.randomUUID().toString(),
                    "transferId", transfer, "chunkIndex", 0, "data", Base64.getEncoder().encodeToString(png));
            assertThat(peer.call("media_transfer", block).at("/error/code").asText()).isEqualTo("ACCESS_DENIED");
            assertThat(writer.call("media_transfer", block).required("ok").asBoolean()).isTrue();
            assertThat(writer.call("media_transfer", block).required("ok").asBoolean()).isTrue();
            var verify = writer.call("media_transfer", Map.of("action", "UPLOAD_COMPLETE", "projectId", j.project,
                    "requestId", UUID.randomUUID().toString(), "transferId", transfer));
            assertThat(verify.at("/error/details/field").asText()).isEqualTo("sha256");
            String image = j.upload(frame, "image/png");
            var read = readonly.call("media_get", Map.of("projectId", j.project, "mediaResourceId", image, "chunkIndex", 0));
            assertThat(Base64.getDecoder().decode(read.at("/data/data").asText())).isEqualTo(png);
            assertThat(peer.call("media_get", Map.of("projectId", other.project, "mediaResourceId", image,
                    "chunkIndex", 0)).at("/error/code").asText()).isEqualTo("RESOURCE_NOT_FOUND");
            assertThat(readonly.call("media_get", Map.of("projectId", j.project, "mediaResourceId", image,
                    "chunkIndex", 1)).at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");
        }
    }

    private void httpMedia() throws Exception {
        try (var client = new Wave71bClient.Jdk(port, credential)) {
            var journey = new Wave71bJourney(client);
            String url = client.base + "/projects/" + journey.project + "/media";
            var http = new OkHttpClient();
            byte[] data = Files.readAllBytes(clip);
            var parts = new MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("requestId", UUID.randomUUID().toString())
                    .addFormDataPart("file", "clip.mp4", RequestBody.create(data, MediaType.parse("video/mp4"))).build();
            String id;
            try (var upload = http.newCall(new Request.Builder().url(url).post(parts)
                    .header("Authorization", "Bearer " + credential).build()).execute()) {
                assertThat(upload.code()).isEqualTo(200);
                var info = client.codec.readTree(upload.body().bytes()).required("data");
                assertThat(info.required("sha256").asText()).isEqualTo(Wave71bJourney.sha(data));
                id = info.required("mediaResourceId").asText();
            }
            try (var download = http.newCall(new Request.Builder().url(url + "/" + id + "/content")
                    .header("Authorization", "Bearer " + credential).build()).execute()) {
                assertThat(download.code()).isEqualTo(200);
                assertThat(download.body().bytes()).isEqualTo(data);
            } finally {
                http.connectionPool().evictAll();
                http.dispatcher().executorService().shutdown();
            }
        }
    }
}
