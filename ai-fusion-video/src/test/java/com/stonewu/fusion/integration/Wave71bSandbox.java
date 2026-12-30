package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.storage.StorageConfig;
import com.stonewu.fusion.entity.system.Role;
import com.stonewu.fusion.entity.system.UserRole;
import com.stonewu.fusion.mapper.ai.AiModelMapper;
import com.stonewu.fusion.mapper.ai.ApiConfigMapper;
import com.stonewu.fusion.mapper.storage.StorageConfigMapper;
import com.stonewu.fusion.mapper.system.RoleMapper;
import com.stonewu.fusion.mapper.system.UserRoleMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.storage.ObjectStorageConfigResolver;
import com.stonewu.fusion.service.storage.S3ClientFactory;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** 只配置隔离环境的认证身份、模型通道和存储。业务项目和内容均由外部客户端创建。 */
abstract class Wave71bSandbox extends SupervisionPhase5IntegrationSupport {
    @Container
    static final TestObjectStorage MINIO = new TestObjectStorage();
    @Autowired CredentialCipher cipher;
    @Autowired ApiConfigMapper apis;
    @Autowired AiModelMapper models;
    @Autowired StorageConfigMapper stores;
    @Autowired S3ClientFactory clients;
    @Autowired ObjectStorageConfigResolver resolver;
    HttpServer server;
    String credential;
    final List<String> clientCredentials = new ArrayList<>();
    String second;
    String third;
    String reader;
    long actorId;
    final AtomicInteger videoSubmits = new AtomicInteger();
    volatile CountDownLatch imageGate = new CountDownLatch(0);
    volatile CountDownLatch imageEntered = new CountDownLatch(0);
    String administrator;
    String imageModel;
    String textModel;
    String videoModel;
    String voiceModel;
    Path frame;
    Path wave;
    Path clip;
    volatile String expectedShot;
    final List<String> submissionKeys = new CopyOnWriteArrayList<>();

    @DynamicPropertySource
    static void sandbox(DynamicPropertyRegistry properties) {
        String key = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        properties.add("afv.security.config-encryption.master-key", () -> key);
        properties.add("afv.security.config-encryption.write-enabled", () -> true);
        properties.add("afv.security.outbound.allowlist", () -> "127.0.0.1,localhost");
        properties.add("app.supervision.orca.poll-ms", () -> 3600000);
    }

    @BeforeEach
    void infrastructure() throws Exception {
        flyway.validate();
        var account = user();
        actorId = account.getId();
        second = mcpCredentials.issue("all", new CanvasActor(actorId, null), "接收方",
                McpProjectCredentials.READ_WRITE, 3600).token();
        third = mcpCredentials.issue("all", new CanvasActor(actorId, null), "旁观方",
                McpProjectCredentials.READ_WRITE, 3600).token();
        var admin = labelContext.getBean(RoleMapper.class).selectOne(Wrappers.<Role>lambdaQuery()
                .eq(Role::getCode, "admin"));
        var membership = new UserRole();
        membership.setUserId(account.getId());
        membership.setRoleId(admin.getId());
        labelContext.getBean(UserRoleMapper.class).insert(membership);
        reader = mcpCredentials.issue("all", new CanvasActor(actorId, null), "只读验收",
                McpProjectCredentials.READ, 3600).token();
        administrator = jwt(account);
        for (int i = 1; i <= 6; i++) {
            clientCredentials.add(mcpCredentials.issue("all", new CanvasActor(actorId, null), "冷启动 " + i,
                    McpProjectCredentials.READ_WRITE, 3600).token());
        }
        credential = mcpCredentials.issue("all", new CanvasActor(account.getId(), null),
                "隔离客户端", McpProjectCredentials.READ_WRITE, 3600).token();
        var store = StorageConfig.builder().name("隔离桶").type("s3").provider("minio").endpoint(MINIO.endpoint())
                .bucketName("wave71b").region("us-east-1").basePath("media").isDefault(true)
                .accessKey(cipher.write(TestObjectStorage.USER)).secretKey(cipher.write(TestObjectStorage.PASSWORD)).build();
        stores.insert(store);
        clients.getClient(resolver.resolve(store)).createBucket(request -> request.bucket(store.getBucketName()));
        frame = Files.createTempFile(tempDir, "frame", ".png");
        wave = Files.createTempFile(tempDir, "wave", ".wav");
        clip = Files.createTempFile(tempDir, "clip", ".mp4");
        process("ffmpeg", "-y", "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=12",
                "-frames:v", "1", "-threads", "1", frame.toString());
        process("ffmpeg", "-y", "-v", "error", "-f", "lavfi", "-i", "sine=frequency=370:duration=4", wave.toString());
        process("ffmpeg", "-y", "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=12:duration=4",
                "-i", wave.toString(), "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", clip.toString());
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                String path = exchange.getRequestURI().getPath();
                String key = exchange.getRequestHeaders().getFirst("X-Fusion-Submission-Key");
                if (key != null) {
                    submissionKeys.add(key);
                }
                byte[] request = exchange.getRequestBody().readAllBytes();
                String mime = "application/json";
                byte[] payload;
                if (path.endsWith("/chat/completions")) {
                    var input = mapper.readTree(request);
                    if (input.has("response_format")) {
                        payload = vision(input);
                    } else {
                        mime = "text/event-stream";
                        payload = chat(input);
                    }
                } else if (path.startsWith("/v1beta/models/")) {
                    var inline = Map.of("mimeType", "audio/wav", "data", Base64.getEncoder().encodeToString(Files.readAllBytes(wave)));
                    payload = mapper.writeValueAsBytes(Map.of("candidates", List.of(Map.of("content",
                            Map.of("parts", List.of(Map.of("inlineData", inline)))))));
                } else if (path.startsWith("/v1/images/")) {
                    imageEntered.countDown();
                    try {
                        if (!imageGate.await(30, TimeUnit.SECONDS)) {
                            exchange.sendResponseHeaders(504, -1);
                            return;
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IOException(interrupted);
                    }
                    payload = mapper.writeValueAsBytes(Map.of("data", List.of(Map.of("b64_json",
                            Base64.getEncoder().encodeToString(Files.readAllBytes(frame))))));
                } else if (path.endsWith("/content")) {
                    boolean thumbnail = "variant=thumbnail".equals(exchange.getRequestURI().getQuery());
                    mime = thumbnail ? "image/png" : "video/mp4";
                    payload = Files.readAllBytes(thumbnail ? frame : clip);
                } else if (path.startsWith("/v1/videos")) {
                    if ("POST".equals(exchange.getRequestMethod())) {
                        videoSubmits.incrementAndGet();
                    }
                    payload = mapper.writeValueAsBytes(Map.of("id", UUID.randomUUID().toString(), "status", "completed", "seconds", "4"));
                } else {
                    exchange.sendResponseHeaders(404, -1);
                    return;
                }
                exchange.getResponseHeaders().set("Content-Type", mime);
                exchange.sendResponseHeaders(200, payload.length);
                exchange.getResponseBody().write(payload);
            }
        });
        server.start();
        imageModel = model("image-sandbox", 2);
        textModel = model("text-sandbox", 1);
        videoModel = model("sora-2", 3);
        voiceModel = model("gemini-2.5-flash-preview-tts", 4);
    }

    void verifyVisionInput(JsonNode input) {
        assertThat(input.toString()).contains("input_audio", "image/png");
    }

    private byte[] vision(JsonNode input) throws IOException {
        verifyVisionInput(input);
        var result = mapper.createObjectNode();
        for (String key : List.of("characterConsistency", "sceneLightingContinuity", "framingCameraAdherence",
                "actionBeatCompletion", "motionAnatomyIntegrity", "overallScore")) {
            result.put(key, 96);
        }
        result.putArray("defectFrames");
        result.put("previous", "PASS").put("next", "PASS").put("originalCheck", "PASS")
                .put("ocr", "再见").put("ocrConfidence", 0.99);
        var checks = result.putObject("checks");
        for (String key : List.of("transcription", "timbre", "lipsync", "subtitle", "dynamics")) {
            checks.put(key, "PASS");
        }
        result.set("strata", mapper.valueToTree(Map.of("dialect", "普通话", "art_style", "写实",
                "multi_character_frame", "否", "occlusion", "无")));
        return mapper.writeValueAsBytes(Map.of("choices", List.of(Map.of("message", Map.of("content", result.toString())))));
    }

    private byte[] chat(JsonNode body) throws IOException {
        var messages = body.path("messages");
        var last = messages.get(messages.size() - 1);
        boolean root = body.path("tools").findValuesAsText("name").contains("generate_storyboard_video");
        boolean result = "tool".equals(last.path("role").asText());
        var delta = mapper.createObjectNode().put("role", "assistant");
        long id = Long.parseLong(expectedShot);
        if (result && !last.path("tool_call_id").asText().startsWith("lookup-")) {
            delta.put("content", "收到执行结果。");
        } else {
            var call = delta.putArray("tool_calls").addObject().put("index", 0).put("type", "function");
            var function = call.putObject("function");
            if (root) {
                call.put("id", "child-" + id);
                function.put("name", "generate_storyboard_video").put("arguments",
                        mapper.writeValueAsString(Map.of("message", "storyboardItemId: " + id + "。")));
            } else if (!result) {
                call.put("id", "lookup-" + id);
                function.put("name", "get_storyboard_item").put("arguments",
                        mapper.writeValueAsString(Map.of("storyboardItemId", id)));
            } else {
                call.put("id", "video-" + id);
                var shot = mapper.readTree(last.path("content").asText());
                function.put("name", "generate_video").put("arguments", mapper.writeValueAsString(Map.of(
                        "reviewTargetId", id, "expectedVersion", shot.required("version").asInt(),
                        "ratio", "16:9", "resolution", "1280x720", "duration", 4, "prompt", "少年提灯抬头")));
            }
        }
        var chunk = mapper.createObjectNode().put("id", UUID.randomUUID().toString())
                .put("object", "chat.completion.chunk").put("model", body.path("model").asText()).put("created", 1);
        chunk.putArray("choices").addObject().put("index", 0).putNull("finish_reason").set("delta", delta);
        var end = chunk.deepCopy();
        ((ObjectNode) end.at("/choices/0")).put("finish_reason", delta.has("tool_calls") ? "tool_calls" : "stop")
                .putObject("delta");
        return ("data: " + chunk + "\n\ndata: " + end + "\n\ndata: [DONE]\n\n").getBytes(StandardCharsets.UTF_8);
    }

    static String process(String... args) throws Exception {
        var process = new ProcessBuilder(args).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        assertThat(process.waitFor()).as(output).isZero();
        return output;
    }

    private String model(String code, int type) {
        var api = ApiConfig.builder().name("隔离回环").platform(type == 4 ? "gemini" : "openai_compatible")
                .apiUrl("http://127.0.0.1:" + server.getAddress().getPort()).apiKey(cipher.write(UUID.randomUUID().toString())).build();
        apis.insert(api);
        String config = type == 3 ? """
                {"supportFirstFrame":true,"referenceImageInputFormats":["data_uri"],"asyncTaskPollIntervalSeconds":1}
                """ : type == 2 ? """
                {"supportReferenceImages":true,"referenceImageInputFormats":["data_uri"]}
                """ : "{}";
        var model = AiModel.builder().name(code).code(code).status(1).modelType(type)
                .apiConfigId(api.getId()).supportVision(type == 1)
                .modelProtocol(type == 4 ? "gemini" : "openai").config(config).build();
        models.insert(model);
        return model.getId().toString();
    }

    JsonNode publishMaster(String project, String episode, JsonNode queued) {
        var job = RenderAwait.complete(labelContext.getBean(PerformanceSoundscapeMasteringService.class),
                Long.parseLong(project), Long.parseLong(episode), queued.required("renderJobId").asLong());
        var service = labelContext.getBean(DeliverySnapshotService.class);
        var ticket = service.require(job.projectId(), job.episodeId(), null, null);
        assertThat(service.publish(job.projectId(), job.episodeId(), ticket, null, job.masteredVideoMediaId())).isTrue();
        return mapper.valueToTree(job);
    }

    void reviewDelivery(String project, String episode, String run) throws Exception {
        String path = "/api/supervision/projects/" + project + "/delivery/" + episode;
        var request = restPost(administrator, path + "/freeze?runId=" + run, Map.of()).required("data");
        var proof = request.required("evidence");
        String decision = "/api/supervision/projects/" + project + "/decisions/" + request.required("id").asText();
        var frozen = restPost(administrator, decision + "/decide", Map.of("action", "freezeDelivery",
                "expectedVersion", request.required("version"), "targetVersion", proof.required("targetVersion"),
                "dependencyDigest", proof.required("dependencyDigest"))).at("/data/evidence");
        assertThat(frozen.required("snapshotDigest")).isEqualTo(proof.required("dependencyDigest"));
        var snapshot = mapper.createObjectNode().setAll(Map.of("snapshotDigest", frozen.required("snapshotDigest"),
                "deliverySnapshotId", frozen.required("deliverySnapshotId")));
        assertThat(snapshot.required("snapshotDigest").asText()).hasSize(64);
        var signed = restPost(administrator, path + "/sign", snapshot).required("data");
        var expected = mapper.createObjectNode();
        expected.set("deliverySnapshotId", snapshot.required("deliverySnapshotId"));
        expected.set("snapshotDigest", snapshot.required("snapshotDigest"));
        expected.put("legalDisclaimer", "内部双签不替代法定广告审查");
        expected.put("autoPublishEnabled", false);
        assertThat(signed).isEqualTo(expected);
    }

    void sign(String project, JsonNode ticket) throws Exception {
        var path = "/api/supervision/projects/" + project + "/decisions/" + ticket.required("decisionId").asText() + "/decide";
        restPost(administrator, path, Map.of("action", "APPROVE_AND_LOCK",
                "expectedVersion", ticket.required("decisionVersion").asInt(), "targetVersion", ticket.required("targetVersion").asInt(),
                "dependencyDigest", ticket.required("dependencyDigest").asText()));
    }

    @AfterEach
    void shutdown() {
        if (server != null) {
            server.stop(0);
        }
    }
}
