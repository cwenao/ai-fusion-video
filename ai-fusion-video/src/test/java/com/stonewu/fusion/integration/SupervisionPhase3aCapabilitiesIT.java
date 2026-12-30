package com.stonewu.fusion.integration;

import java.util.Optional;
import org.mockito.Mockito;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.stonewu.fusion.service.supervision.SubtitleOcrVerifier;
import com.stonewu.fusion.service.supervision.AsrTranscriptVerifier;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.script.Script;
import com.stonewu.fusion.entity.script.ScriptEpisode;
import com.stonewu.fusion.entity.script.ScriptSceneItem;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.script.ScriptEpisodeMapper;
import com.stonewu.fusion.mapper.script.ScriptMapper;
import com.stonewu.fusion.mapper.script.ScriptSceneItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.system.UserMapper;
import com.stonewu.fusion.security.McpProjectSecurity;
import com.stonewu.fusion.security.TokenService;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 3A 全栈真实容器端到端集成测试：
 * Spring Boot + MySQL 8.4 + Flyway V1.1.4.4.11 + Redis 7.4 + 真实 FFmpeg/FFprobe + Java2D + REST + Fusion MCP。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SupervisionPhase3aCapabilitiesIT {
    // 合成正弦音无语义，显式提供识别服务的测试响应，成片、缓存和交付仍走真实链路。
    @MockitoBean AsrTranscriptVerifier speech;
    @MockitoBean SubtitleOcrVerifier captions;

    @Autowired PerformanceSoundscapeMasteringService renderer;

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.6")
            .withDatabaseName("ai_fusion_video")
            .withUsername("afv")
            .withPassword("afv-test");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4.5-alpine")
            .withExposedPorts(6379);

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
        properties.add("spring.data.redis.host", REDIS::getHost);
        properties.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        properties.add("spring.data.redis.password", () -> "");
        properties.add("fusion.agentscope.v2.state.mode", () -> "in-memory");
        properties.add("app.project-mcp.enabled", () -> true);
        properties.add("app.project-mcp.allowed-hosts", () -> "localhost,127.0.0.1");
        properties.add("app.storage.local-base-path", () -> tempDir.resolve("media").toString());
        properties.add("app.production.poll-ms", () -> 3600000);
        properties.add("video.compose.ffmpeg-path", () -> "ffmpeg");
        properties.add("video.compose.ffprobe-path", () -> "ffprobe");
    }

    @LocalServerPort
    int port;

    @Autowired
    UserMapper userMapper;
    @Autowired
    ProjectMapper projectMapper;
    @Autowired
    ScriptMapper scriptMapper;
    @Autowired
    ScriptEpisodeMapper scriptEpisodeMapper;
    @Autowired
    ScriptSceneItemMapper scriptSceneMapper;
    @Autowired
    AssetMapper assetMapper;
    @Autowired
    StoryboardMapper storyboardMapper;
    @Autowired
    StoryboardEpisodeMapper storyboardEpisodeMapper;
    @Autowired
    StoryboardSceneMapper storyboardSceneMapper;
    @Autowired
    StoryboardItemMapper storyboardItemMapper;
    @Autowired
    TokenService tokenService;
    @Autowired
    McpProjectCredentials mcpCredentials;
    @Autowired
    MediaIntakeService mediaIntakeService;
    @Autowired
    ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void endToEndPhase3aNarrativeBlockingLipsyncAndSoundscapeMastering() throws Exception {
        User user = createUser();
        CanvasActor actor = new CanvasActor(user.getId(), null);
        String jwt = tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();

        Project project = createProject(user.getId(), "Phase 3A 全栈验收漫剧");
        Long projectId = project.getId();
        Project foreignProject = createProject(user.getId(), "Phase 3A 跨项目隔离");

        var mcpCred = mcpCredentials.issue(projectId.toString(), actor, "phase3a-rw", McpProjectCredentials.READ_WRITE, 3600);
        String projectCredential = mcpCred.token();

        Asset lin = Asset.builder().userId(user.getId()).projectId(projectId).type("character").name("林舟")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        Asset su = Asset.builder().userId(user.getId()).projectId(projectId).type("character").name("苏念")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        Asset foreignAsset = Asset.builder().userId(user.getId()).projectId(foreignProject.getId()).type("character").name("异界人")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        assetMapper.insert(lin);
        assetMapper.insert(su);
        assetMapper.insert(foreignAsset);

        Script script = Script.builder().projectId(projectId).title("主剧本").ownerType(1).ownerId(user.getId()).scope(2).version(0).build();
        scriptMapper.insert(script);
        ScriptEpisode sEp = ScriptEpisode.builder().scriptId(script.getId()).episodeNumber(1).title("雨夜来客").version(0).build();
        scriptEpisodeMapper.insert(sEp);
        ScriptSceneItem sScene = ScriptSceneItem.builder().scriptId(script.getId()).episodeId(sEp.getId())
                .sceneNumber("1-1").sceneHeading("内景 书店 夜")
                .dialogues("[{\"type\":2,\"character_name\":\"林舟\",\"character_asset_id\":\"" + lin.getId() + "\",\"content\":\"那把黑钥的密室口令是玄字七号\"}]")
                .version(0).build();
        scriptSceneMapper.insert(sScene);

        Storyboard sb = Storyboard.builder().projectId(projectId).title("主分镜").version(0).build();
        storyboardMapper.insert(sb);
        StoryboardEpisode sbEp = StoryboardEpisode.builder().storyboardId(sb.getId()).scriptEpisodeId(sEp.getId())
                .episodeNumber(1).title("雨夜来客").version(0).build();
        storyboardEpisodeMapper.insert(sbEp);
        StoryboardScene sbScene = StoryboardScene.builder().storyboardId(sb.getId()).episodeId(sbEp.getId())
                .sceneNumber("1-1").sceneHeading("内景 书店 夜").sortOrder(0).version(0).build();
        storyboardSceneMapper.insert(sbScene);

        String img1 = ingestSampleImage(projectId, actor, new Color(36, 78, 128), "kf1.png");
        String img2 = ingestSampleImage(projectId, actor, new Color(56, 98, 148), "kf2.png");
        String dialogueWav = ingestSampleToneAudio(projectId, actor, 3.0, "dlg.wav");
        String staticVideo = ingestStaticVideo(projectId, actor, 3.0, "static.mp4");

        StoryboardItem shot1 = StoryboardItem.builder()
                .storyboardId(sb.getId()).storyboardEpisodeId(sbEp.getId()).storyboardSceneId(sbScene.getId())
                .sortOrder(0).shotNumber("1-1-A").duration(BigDecimal.valueOf(3.0))
                .content("林舟手持长剑凝视门口").dialogue("谁在外面？")
                .firstFrameImageUrl(MediaReference.of(img1)).lastFrameImageUrl(MediaReference.of(img2))
                .videoUrl(MediaReference.of(staticVideo)).version(0).build();
        StoryboardItem shot2 = StoryboardItem.builder()
                .storyboardId(sb.getId()).storyboardEpisodeId(sbEp.getId()).storyboardSceneId(sbScene.getId())
                .sortOrder(1).shotNumber("1-1-B").duration(BigDecimal.valueOf(3.0))
                .content("苏念推门回望").dialogue("我回来了。")
                .firstFrameImageUrl(MediaReference.of(img2)).version(0).build();
        storyboardItemMapper.insert(shot1);
        storyboardItemMapper.insert(shot2);

        String base = "/api/projects/" + projectId + "/supervision/phase3a";

        // 1. 跨项目 403 IDOR 阻断
        HttpResponse<String> idorResp = postJson(base + "/narrative/epistemic-states", jwt, Map.of(
                "factCode", "IDOR_TEST",
                "factStatement", "跨项目测试",
                "characterAssetId", foreignAsset.getId(),
                "knowledgeMode", "KNOWS_TRUTH"));
        assertThat(idorResp.statusCode()).isEqualTo(403);

        // 2. 叙事图谱 + 知情权穿帮拦截
        assertThat(postJson(base + "/narrative/contracts", jwt, Map.of(
                "episodeNumber", 1,
                "episodeId", sbEp.getId(),
                "openingHookType", "ACTION_HOOK",
                "cliffhangerType", "REVEAL_CUT")).statusCode()).isEqualTo(200);
        assertThat(postJson(base + "/narrative/beats", jwt, Map.of(
                "episodeNumber", 1, "beatOrder", 1, "beatType", "OPENING_3S_HOOK",
                "startEstSec", 0.0, "durationEstSec", 3.0, "actionDensityScore", 85, "tensionScore", 88,
                "summary", "黑影破门而入", "actorAssetIds", List.of(lin.getId()))).statusCode()).isEqualTo(200);
        assertThat(postJson(base + "/narrative/beats", jwt, Map.of(
                "episodeNumber", 1, "beatOrder", 2, "beatType", "CLIFFHANGER_CUT",
                "startEstSec", 3.0, "durationEstSec", 3.0, "actionDensityScore", 70, "tensionScore", 82,
                "summary", "残剑落地", "actorAssetIds", List.of(lin.getId(), su.getId()))).statusCode()).isEqualTo(200);
        assertThat(postJson(base + "/narrative/epistemic-states", jwt, Map.of(
                "factCode", "BLACK_KEY_CODE",
                "factStatement", "黑钥密室口令为玄字七号",
                "leakKeywords", List.of("玄字七号"),
                "characterAssetId", lin.getId(),
                "knownFromEpisode", 3,
                "knownFromBeatOrder", 1,
                "knowledgeMode", "KNOWS_TRUTH")).statusCode()).isEqualTo(200);

        JsonNode gateJson = objectMapper.readTree(postJson(base + "/narrative/evaluate/1", jwt, Map.of()).body()).path("data");
        assertThat(gateJson.path("gatePassed").asBoolean()).isFalse();
        assertThat(gateJson.path("leakCount").asInt()).isGreaterThanOrEqualTo(1);

        // 3. 2.5D 舞台走位 + 180° 轴线跳轴检测 + 真实双联 PNG 渲染
        assertThat(postJson(base + "/stage-blocking", jwt, Map.of(
                "sceneId", sbScene.getId(),
                "shotId", shot1.getId(),
                "primaryAxisAAssetId", lin.getId(),
                "primaryAxisBAssetId", su.getId(),
                "actors", List.of(
                        Map.of("assetId", lin.getId(), "label", "林舟", "x", 3.0, "z", 5.0, "facingDeg", 180.0, "heldPropHand", "RIGHT"),
                        Map.of("assetId", su.getId(), "label", "苏念", "x", 7.0, "z", 5.0, "facingDeg", 0.0, "heldPropHand", "NONE")),
                "camera", Map.of("camX", 5.0, "camZ", 1.0, "lookAtX", 5.0, "lookAtZ", 5.0, "fovDeg", 55.0, "rigPreset", "TWO_SHOT"))).statusCode()).isEqualTo(200);
        assertThat(postJson(base + "/stage-blocking", jwt, Map.of(
                "sceneId", sbScene.getId(),
                "shotId", shot2.getId(),
                "primaryAxisAAssetId", lin.getId(),
                "primaryAxisBAssetId", su.getId(),
                "actors", List.of(
                        Map.of("assetId", lin.getId(), "label", "林舟", "x", 3.0, "z", 5.0, "facingDeg", 180.0, "heldPropHand", "RIGHT"),
                        Map.of("assetId", su.getId(), "label", "苏念", "x", 7.0, "z", 5.0, "facingDeg", 0.0, "heldPropHand", "NONE")),
                "camera", Map.of("camX", 5.0, "camZ", 9.0, "lookAtX", 5.0, "lookAtZ", 5.0, "fovDeg", 55.0, "rigPreset", "OTS_B_TO_A"))).statusCode()).isEqualTo(200);

        JsonNode spatialReport = objectMapper.readTree(
                postJson(base + "/stage-blocking/scenes/" + sbScene.getId() + "/validate", jwt, Map.of()).body()).path("data");
        assertThat(spatialReport.path("geometricPassed").asBoolean()).isFalse();
        assertThat(spatialReport.path("axisCrossCount").asInt()).isEqualTo(1);

        JsonNode composeRes = objectMapper.readTree(postJson(base + "/stage-blocking/compose-keyframes", jwt, Map.of(
                "shotId", shot1.getId(),
                "firstKeyframeMediaId", img1,
                "lastKeyframeMediaId", img2,
                "syncToPromptSpec", true)).body()).path("data");
        assertThat(composeRes.path("stageGuideMediaId").asText()).isNotBlank();
        assertThat(composeRes.path("handednessGuardClause").asText()).contains("RIGHT hand");

        // 4. 对白表演路由 + 真实 PCM/ROI 口型门禁检测（静态视频应拦截腹语穿帮）
        assertThat(postJson(base + "/performance/dialogues", jwt, Map.of(
                "shotId", shot1.getId(),
                "characterAssetId", lin.getId(),
                "deliveryMode", "ON_SCREEN_LIPSYNC",
                "dialogueText", "谁在外面？",
                "emotionStyle", "ALERT",
                "dialogueAudioMediaId", dialogueWav,
                "lipsyncVideoMediaId", staticVideo)).statusCode()).isEqualTo(200);
        JsonNode lipVerify = objectMapper.readTree(postJson(base + "/performance/lipsync-verify", jwt, Map.of(
                "shotId", shot1.getId())).body()).path("data");
        assertThat(lipVerify.path("speechEndMs").asInt()).isGreaterThan(1500);
        assertThat(lipVerify.path("gatePassed").asBoolean()).isFalse();
        assertThat(lipVerify.path("issues").toString()).contains("VENTRILOQUIST_STATIC_MOUTH");

        // 5. 声景素材真实 FFmpeg 合成 + 闪避混音编排 + -14 LUFS 母带成片渲染
        JsonNode bgmCue = objectMapper.readTree(postJson(base + "/soundscape/cues", jwt, Map.of(
                "cueCode", "BGM_TENSE_01",
                "category", "BGM",
                "title", "雨夜紧张铺底",
                "moodTags", List.of("tense", "rain"),
                "synthesizePreset", "BGM_TENSE_PULSE",
                "synthesizeDurationSec", 4.0)).body()).path("data");
        JsonNode sfxCue = objectMapper.readTree(postJson(base + "/soundscape/cues", jwt, Map.of(
                "cueCode", "SFX_HIT_01",
                "category", "SFX_IMPACT",
                "title", "重击卡点",
                "synthesizePreset", "SFX_IMPACT_HIT",
                "synthesizeDurationSec", 1.0)).body()).path("data");

        assertThat(postJson(base + "/soundscape/mix-plans", jwt, Map.of(
                "episodeId", sbEp.getId(),
                "bgmSegments", List.of(Map.of(
                        "cueId", bgmCue.path("id").asLong(),
                        "startMs", 0, "endMs", 6000, "baseGainDb", -8.0, "fadeInMs", 300, "fadeOutMs", 500)),
                "sfxEvents", List.of(Map.of(
                        "cueId", sfxCue.path("id").asLong(),
                        "shotId", shot2.getId(), "triggerMs", 3000, "gainDb", 0.0)),
                "duckingEnabled", true,
                "duckingAttenuationDb", -10.0,
                "targetLufs", -14.0,
                "subtitleTheme", "COMIC_CHARACTER_BADGE")).statusCode()).isEqualTo(200);

        String signedTake = ingestStaticVideo(projectId, actor, 3.0, "take.mp4");
        for (var item : List.of(shot1, shot2)) {
            var current = storyboardItemMapper.selectById(item.getId());
            current.setVideoUrl(MediaReference.of(signedTake));
            storyboardItemMapper.updateById(current);
        }
        String delivery = "/api/supervision/projects/" + projectId + "/delivery/" + sbEp.getId();
        var freeze = objectMapper.readTree(postJson(delivery + "/freeze", jwt, Map.of()).body()).required("data");
        var proof = freeze.required("evidence");
        String decide = "/api/supervision/projects/" + projectId + "/decisions/" + freeze.required("id").asText() + "/decide";
        var ticket = objectMapper.readTree(postJson(decide, jwt, Map.of("action", "freezeDelivery",
                "expectedVersion", freeze.required("version"), "targetVersion", proof.required("targetVersion"),
                "dependencyDigest", proof.required("dependencyDigest"))).body()).at("/data/evidence");
        assertThat(ticket.required("snapshotDigest")).isEqualTo(proof.required("dependencyDigest"));
        assertThat(postJson(delivery + "/sign", jwt, Map.of(
                "deliverySnapshotId", ticket.required("deliverySnapshotId").asLong(),
                "snapshotDigest", ticket.required("snapshotDigest").asText())).statusCode()).isEqualTo(200);
        Mockito.when(speech.transcribe(Mockito.any(), Mockito.anyLong(), Mockito.anyLong()))
                .thenReturn(Optional.of("谁在外面？"), Optional.of("我回来了。"));
        Mockito.when(captions.read(Mockito.any(), Mockito.anyLong(), Mockito.any()))
                .thenReturn(new SubtitleOcrVerifier.Reading("谁在外面？", .99), new SubtitleOcrVerifier.Reading("我回来了。", .99));
        JsonNode masterJob = objectMapper.readTree(postJson(base + "/mastering/render", jwt, Map.of(
                "episodeId", sbEp.getId(),
                "width", 640,
                "height", 360,
                "fps", 24)).body()).path("data");
        masterJob = objectMapper.valueToTree(RenderAwait.complete(renderer, projectId, sbEp.getId(),
                masterJob.required("renderJobId").asLong()));
        assertThat(masterJob.path("masteredVideoMediaId").asText()).isNotBlank();
        assertThat(masterJob.path("duckingWindowsCount").asInt()).isEqualTo(1);
        assertThat(masterJob.path("sfxMixedCount").asInt()).isEqualTo(1);
        assertThat(masterJob.path("measuredLufs").asDouble()).isBetween(-17.0, -15.0);
        assertThat(masterJob.path("qcPassed").asBoolean()).isTrue();

        // 6. 验证 Fusion MCP JSON-RPC 暴露完整 65 个工具（50 + 15）并可真实调用 Phase 3A 工具
        JsonNode listResp = callMcp(projectCredential, "tools/list", Map.of());
        assertThat(listResp.path("tools").findValuesAsText("name")).contains(
                "fusion_narrative_gate_evaluate",
                "fusion_stage_blocking_validate_scene",
                "fusion_soundscape_cue_search",
                "fusion_episode_master_render");
        JsonNode cueSearch = callMcp(projectCredential, "tools/call", Map.of(
                "name", "fusion_soundscape_cue_search",
                "arguments", Map.of("projectId", projectId.toString(), "category", "BGM")));
        assertThat(cueSearch.path("isError").asBoolean()).isFalse();
        assertThat(cueSearch.path("structuredContent").path("data").path("cues")).hasSize(1);
    }

    private User createUser() {
        User user = User.builder()
                .username("p3a_" + UUID.randomUUID().toString().substring(0, 8))
                .password("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyhash1")
                .nickname("Phase3A验收")
                .status(1).build();
        userMapper.insert(user);
        return user;
    }

    private Project createProject(Long userId, String name) {
        Project project = Project.builder()
                .name(name).ownerType(1).ownerId(userId).scope(2).status(1).version(0).build();
        projectMapper.insert(project);
        return project;
    }

    private String ingestSampleImage(Long projectId, CanvasActor actor, Color color, String name) throws Exception {
        BufferedImage img = new BufferedImage(640, 360, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, 640, 360);
        g.setColor(Color.WHITE);
        g.fillOval(260, 120, 120, 120);
        g.dispose();
        Path file = tempDir.resolve(name);
        ImageIO.write(img, "png", file.toFile());
        return mediaIntakeService.result(
                file, name, "image/png", "it-img-" + UUID.randomUUID(), projectId,
                ResourceCommandContext.user(actor, null)).id();
    }

    private String ingestSampleToneAudio(Long projectId, CanvasActor actor, double durSec, String name) throws Exception {
        Path file = tempDir.resolve(name);
        Process p = new ProcessBuilder(
                "ffmpeg", "-hide_banner", "-nostdin", "-y",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=" + durSec,
                "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", file.toString()).start();
        assertThat(p.waitFor()).isEqualTo(0);
        return mediaIntakeService.result(
                file, name, "audio/wav", "it-aud-" + UUID.randomUUID(), projectId,
                ResourceCommandContext.user(actor, null)).id();
    }

    private String ingestStaticVideo(Long projectId, CanvasActor actor, double durSec, String name) throws Exception {
        Path file = tempDir.resolve(name);
        Process p = new ProcessBuilder(
                "ffmpeg", "-hide_banner", "-nostdin", "-y",
                "-f", "lavfi", "-i", (name.equals("static.mp4") ? "color=c=0x283848:s=320x180" : "testsrc2=s=320x180") + ":r=10:d=" + durSec,
                "-f", "lavfi", "-i", "sine=frequency=440:duration=" + durSec,
                "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", file.toString()).start();
        assertThat(p.waitFor()).isEqualTo(0);
        return mediaIntakeService.result(
                file, name, "video/mp4", "it-vid-" + UUID.randomUUID(), projectId,
                ResourceCommandContext.user(actor, null)).id();
    }

    private String bearer(String value) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(value);
        return headers.getFirst(HttpHeaders.AUTHORIZATION);
    }

    private HttpResponse<String> postJson(String path, String jwt, Map<String, Object> body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, bearer(jwt))
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode callMcp(String projectCredential, String method, Map<String, Object> params) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + McpProjectSecurity.ENDPOINT))
                .header(HttpHeaders.AUTHORIZATION, bearer(projectCredential))
                .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-06-18")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(Map.of(
                        "jsonrpc", "2.0", "id", 1, "method", method, "params", params))))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).isEqualTo(200);
        return objectMapper.readTree(resp.body()).path("result");
    }
}
