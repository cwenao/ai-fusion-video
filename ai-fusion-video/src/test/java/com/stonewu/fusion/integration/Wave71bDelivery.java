package com.stonewu.fusion.integration;

import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import com.stonewu.fusion.service.supervision.SubtitleOcrVerifier;
import com.stonewu.fusion.service.supervision.AsrTranscriptVerifier;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 固定四秒山门剧本，每单从建项前计时。站内仅开放围读、动态分镜及最终交付签署。 */
abstract class Wave71bDelivery extends Wave71bSandbox {
    @MockitoSpyBean AsrTranscriptVerifier speech;
    @MockitoSpyBean SubtitleOcrVerifier captions;

    static final Duration DEADLINE = Duration.ofMinutes(3);

    record Delivery(String stack, String project, int calls, String sha, double seconds, long elapsedMs) {
    }

    Delivery deliver(Wave71bClient client) throws Exception {
        try (client) {
            long started = System.nanoTime();
            var journey = new Wave71bJourney(client);
            var decisions = journey.prepare(frame, wave);
            assertThat(decisions).hasSize(2);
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
            RenderAwait.recognizeFixture(speech, captions, "再见");
            var master = journey.write("episode_master_render", Map.of("episodeId", journey.episode,
                    "width", 640, "height", 360, "fps", 24)).required("job");
            master = publishMaster(journey.project, journey.episode, master);
            assertThat(master.required("qcPassed").asBoolean()).isTrue();
            byte[] bytes = journey.download(master.required("masteredVideoMediaId").asText());
            var file = Files.createTempFile(tempDir, "master-", ".mp4");
            Files.write(file, bytes);
            var probe = client.codec.readTree(process("ffprobe", "-v", "error", "-count_frames", "-show_entries",
                    "stream=codec_type,codec_name,nb_read_frames:format=duration", "-of", "json", file.toString()));
            assertThat(probe.required("streams").findValuesAsText("codec_type"))
                    .containsExactlyInAnyOrder("video", "audio", "subtitle");
            assertThat(probe.required("streams").findValuesAsText("codec_name"))
                    .containsExactlyInAnyOrder("h264", "aac", "mov_text");
            for (var stream : probe.required("streams")) {
                assertThat(stream.required("nb_read_frames").asInt()).isPositive();
            }
            double seconds = probe.at("/format/duration").asDouble();
            assertThat(seconds).isBetween(3.95, 4.10);
            assertThat(journey.call("decision_list", Map.of("status", "PENDING")).required("items").size()).isZero();
            var elapsed = Duration.ofNanos(System.nanoTime() - started);
            assertThat(elapsed).isLessThan(DEADLINE);
            System.out.printf("COLD %s project=%s calls=%d chars=%d bytes=%d t35=%d t40=%d master=%d sha256=%s duration=%s%n",
                    client.getClass().getSimpleName(), journey.project, client.calls, client.chars, client.bytes,
                    client.tokens35, client.tokens40, bytes.length, Wave71bJourney.sha(bytes), probe.at("/format/duration").asText());
            return new Delivery(client.getClass().getSimpleName(), journey.project, client.calls,
                    Wave71bJourney.sha(bytes), seconds, elapsed.toMillis());
        }
    }
}
