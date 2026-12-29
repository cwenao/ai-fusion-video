package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.*;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.storage.StorageConfig;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.entity.supervision.phase4a.*;
import com.stonewu.fusion.mapper.ai.AiModelMapper;
import com.stonewu.fusion.mapper.ai.ApiConfigMapper;
import com.stonewu.fusion.mapper.storage.StorageConfigMapper;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.storage.ObjectStorageConfigResolver;
import com.stonewu.fusion.service.storage.S3ClientFactory;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.phase2a.VlmContinuityCriticService;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;

import java.net.InetSocketAddress;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.*;

abstract class SupervisionWave72Support extends Wave71aSupport {
    @Container
    static final TestObjectStorage STORE = new TestObjectStorage();

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry properties) {
        String key = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        properties.add("afv.security.config-encryption.master-key", () -> key);
        properties.add("afv.security.config-encryption.write-enabled", () -> true);
        properties.add("afv.security.outbound.allowlist", () -> "127.0.0.1," + STORE.getHost() + ":" + STORE.getMappedPort(9000));
    }

    @Autowired DeliverySnapshotService delivery;
    @Autowired DeliverySnapshotMapper frozen;
    @Autowired OrphanArtifactMapper orphans;
    @Autowired PerformanceSoundscapeMasteringService mastering;
    @Autowired VocalProsodyAndAcousticService acting;
    @Autowired VlmContinuityCriticService critic;
    @Autowired MultimodalRecheckHistoryMapper history;
    @Autowired ShotExecutionCompiler compiler;
    @Autowired PhysicalTabooMapper taboos;
    @Autowired AiModelMapper models;
    @Autowired ApiConfigMapper apis;
    @Autowired CredentialCipher cipher;
    @Autowired BlindLabelCalibrationService labels;
    @Autowired StorageConfigMapper stores;
    @Autowired ObjectStorageConfigResolver resolver;
    @Autowired S3ClientFactory clients;

    CanvasActor actor;
    HttpServer server;
    AiModel vision;
    String transcript = "";
    String tabooLabel = "杯子悬浮";
    volatile String verdict = "PASS";
    final List<JsonNode> requestsSeen = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setup() {
        actor = new CanvasActor(owner.getId(), null);
        if (stores.selectCount(Wrappers.<StorageConfig>query().eq("bucket_name", "delivery-test")) == 0) {
            var config = StorageConfig.builder().name("交付验收").type("s3").provider("minio")
                    .endpoint(STORE.endpoint()).bucketName("delivery-test").region("us-east-1")
                    .accessKey(cipher.write(TestObjectStorage.USER)).secretKey(cipher.write(TestObjectStorage.PASSWORD))
                    .basePath("formal").isDefault(true).build();
            stores.insert(config);
            clients.getClient(resolver.resolve(config)).createBucket(r -> r.bucket(config.getBucketName()));
        }
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
        if (vision != null) {
            models.deleteById(vision.getId());
        }
    }

    String video(int seconds) throws Exception {
        var file = Files.createTempFile(tempDir, "source-", ".mp4");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "testsrc2=size=320x180:rate=12:duration=" + seconds,
                "-f", "lavfi", "-i", "sine=frequency=440:duration=" + seconds, "-c:v", "libx264",
                "-pix_fmt", "yuv420p", "-c:a", "aac", file.toString()), 60);
        return mediaHelper.ingestGuide(f.project(), file, "clip.mp4", "video/mp4", "formal", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
    }

    void measureRules(JsonNode content, JsonNode result) throws IOException {
    }

    void channel() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                var request = mapper.readTree(exchange.getRequestBody());
                requestsSeen.add(request.at("/messages/1/content"));
                var result = mapper.createObjectNode();
                for (String key : List.of("characterConsistency", "sceneLightingContinuity", "framingCameraAdherence",
                        "actionBeatCompletion", "motionAnatomyIntegrity", "overallScore")) {
                    result.put(key, 96);
                }
                result.put("transcript", transcript);
                result.putArray("defectFrames");
                var checks = result.putObject("checks");
                for (String key : List.of("transcription", "timbre", "lipsync", "subtitle", "dynamics")) {
                    checks.put(key, "PASS");
                }
                var check = result.putArray("tabooChecks").addObject().put("code", "PROP").put("label", tabooLabel)
                        .put("verdict", verdict);
                if (!"UNKNOWN".equals(verdict)) {
                    check.put("evidenceTimestampSec", 1);
                }
                measureRules(request.at("/messages/1/content"), result);
                result.set("strata", mapper.valueToTree(BlindLabelFixture.STRATA));
                byte[] data = mapper.writeValueAsBytes(Map.of("choices", List.of(Map.of("message",
                        Map.of("content", result.toString())))));
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        server.start();
        var api = ApiConfig.builder().name("隔离复检通道").platform("openai_compatible")
                .apiUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .apiKey(cipher.write(UUID.randomUUID().toString())).build();
        apis.insert(api);
        vision = AiModel.builder().name("隔离复检").code("vision-" + f.project()).status(1).modelType(1)
                .supportVision(true).apiConfigId(api.getId()).modelProtocol("openai").config("{}").build();
        models.insert(vision);
    }

    VlmContinuityCriticService.CriticReportView review(StoryboardItem shot, String video) {
        var req = new VlmContinuityCriticService.CriticEvaluateRequest("shot", shot.getId(), video,
                "2x2", 2, 80, 70, List.of(), false, List.of(), "B_TRANSITION", null);
        return critic.evaluate(f.project(), req, actor);
    }

}
