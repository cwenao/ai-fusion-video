package com.stonewu.fusion.integration;

import org.junit.jupiter.api.AfterAll;
import com.stonewu.fusion.service.supervision.LocalRenderJobs;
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
import com.stonewu.fusion.security.TokenService;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.StoryboardPacingPlannerService;
import com.stonewu.fusion.service.supervision.phase2a.VlmContinuityCriticService;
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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Phase 2A 全栈端到端、媒体安全与并发互斥集成测试：
 * 真实 Spring Boot HTTP + MySQL 8.4 + Flyway V1.1.4.4.9 + Redis 7.4 + 真实 FFmpeg/FFprobe + Managed Media + Fusion MCP。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SupervisionPhase2aCapabilitiesIT {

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

    private static MeasuredVisionFixture vision;

    @AfterAll
    static void stopVision() {
        vision.stop();
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) throws Exception {
        vision = new MeasuredVisionFixture(properties, "里面有人吗？");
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
    VlmContinuityCriticService vlmCriticService;
    @Autowired
    AnimaticAndTimelineService timelineService;
    @Autowired LocalRenderJobs renderJobs;
    @Autowired
    ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void endToEndPhase2aBiblePromptCriticAnimaticTimelineAndConcurrency() throws Exception {
        // 0. 准备用户、项目、跨项目隔离对照、资产、剧本与分镜
        User user = createUser();
        CanvasActor actor = new CanvasActor(user.getId(), null);
        String jwt = tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();

        Project project = createProject(user.getId(), "Phase 2A 全链路验收短剧");
        Long projectId = project.getId();
        Project foreignProject = createProject(user.getId(), "Phase 2A 跨项目隔离验证");

        var mcpCred = mcpCredentials.issue(projectId.toString(), actor, "phase2a-rw", McpProjectCredentials.READ_WRITE, 3600);
        String mcpToken = mcpCred.token();

        Asset hero = Asset.builder()
                .userId(user.getId()).projectId(projectId).type("character").name("林舟")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        assetMapper.insert(hero);

        Script script = Script.builder().projectId(projectId).title("总剧本").ownerType(1).ownerId(user.getId()).scope(2).version(0).build();
        scriptMapper.insert(script);
        ScriptEpisode sEp = ScriptEpisode.builder().scriptId(script.getId()).episodeNumber(2).title("雨夜追击").synopsis("林舟在旧书店外廊遭遇伏击".repeat(12)).version(0).build();
        scriptEpisodeMapper.insert(sEp);
        ScriptSceneItem sScene = ScriptSceneItem.builder().scriptId(script.getId()).episodeId(sEp.getId()).sceneNumber("2-1").sceneHeading("外景 旧书店雨夜").sceneDescription("暴雨倾盆，冷蓝霓虹映在积水上。".repeat(15)).version(0).build();
        scriptSceneMapper.insert(sScene);

        Storyboard sb = Storyboard.builder().projectId(projectId).title("总分镜").version(0).build();
        storyboardMapper.insert(sb);
        StoryboardEpisode sbEp = StoryboardEpisode.builder().storyboardId(sb.getId()).scriptEpisodeId(sEp.getId()).episodeNumber(2).title("雨夜追击").version(0).build();
        storyboardEpisodeMapper.insert(sbEp);
        StoryboardScene sbScene = StoryboardScene.builder().storyboardId(sb.getId()).episodeId(sbEp.getId()).sceneNumber("2-1").sceneHeading("外景 旧书店雨夜").sortOrder(0).version(0).build();
        storyboardSceneMapper.insert(sbScene);

        // 生成真实图片、动态正常视频、黑屏死帧缺陷视频与替换视频，以及跨项目媒体
        String lookdevImgId = ingestSampleImage(projectId, actor, new Color(45, 95, 145), "lookdev.png");
        String sceneMasterImgId = ingestSampleImage(projectId, actor, new Color(32, 72, 118), "scene-master.png");
        String healthyVideo1Id = ingestGeneratedVideo(projectId, actor, false, "shot1-healthy.mp4");
        String healthyVideo2Id = ingestGeneratedVideo(projectId, actor, false, "shot2-healthy.mp4");
        String replacementVideoId = ingestGeneratedVideo(projectId, actor, false, "shot2-hotswap.mp4");
        String defectiveVideoId = ingestGeneratedVideo(projectId, actor, true, "shot-defective-black.mp4");
        String bgmWavId = ingestSampleAudio(projectId, actor, 6.0, "bgm.wav");
        String foreignMediaId = ingestSampleImage(foreignProject.getId(), actor, new Color(120, 40, 40), "foreign.png");

        StoryboardItem shot1 = StoryboardItem.builder()
                .storyboardId(sb.getId()).storyboardEpisodeId(sbEp.getId()).storyboardSceneId(sbScene.getId())
                .sortOrder(0).shotNumber("2-1-A").shotType("MCU").duration(BigDecimal.valueOf(3.0))
                .content("林舟按住潮湿门把缓慢抬头").dialogue("里面有人吗？")
                .firstFrameImageUrl(MediaReference.of(lookdevImgId)).version(0).build();
        storyboardItemMapper.insert(shot1);

        StoryboardItem shot2 = StoryboardItem.builder()
                .storyboardId(sb.getId()).storyboardEpisodeId(sbEp.getId()).storyboardSceneId(sbScene.getId())
                .sortOrder(1).shotNumber("2-1-B").shotType("CU").duration(BigDecimal.valueOf(3.2))
                .content("林舟轻推木门露出警戒眼神").dialogue("出来吧，我看见你了。")
                .firstFrameImageUrl(MediaReference.of(sceneMasterImgId)).version(0).build();
        storyboardItemMapper.insert(shot2);

        // ==================== 1. 剧集圣经 + 跨项目媒体 403 越权拦截 ====================
        var crossProjectResp = restPostRaw(jwt,
                "/api/projects/" + projectId + "/supervision/phase2a/bible/variants",
                Map.of(
                        "characterAssetId", hero.getId(),
                        "variantCode", "illegal_ref",
                        "appearanceTraits", "黑短发",
                        "referenceMediaIds", List.of(foreignMediaId)));
        assertThat(crossProjectResp.statusCode()).isEqualTo(403);
        assertThat(objectMapper.readTree(crossProjectResp.body()).at("/data/errorCode").asText())
                .isEqualTo("ACCESS_DENIED");

        // 通过 MCP 注册合法角色变体与场次 SceneRig
        JsonNode varRes = mcpCall(mcpToken, "fusion_bible_variant_upsert", Map.of(
                "projectId", String.valueOf(projectId),
                "requestId", "p2a-var-1",
                "characterAssetId", String.valueOf(hero.getId()),
                "variantCode", "battle_damaged",
                "variantName", "雨夜战损装",
                "fromEpisode", 2,
                "toEpisode", 3,
                "appearanceTraits", "黑短发湿透贴额，眉骨微疤",
                "costumeDamageTraits", "深蓝长风衣左肩划裂沾泥",
                "referenceMediaIds", List.of(lookdevImgId)));
        assertThat(varRes.at("/ok").asBoolean()).isTrue();
        assertThat(varRes.at("/data/variant/variantCode").asText()).isEqualTo("battle_damaged");

        JsonNode rigRes = mcpCall(mcpToken, "fusion_bible_scene_rig_upsert", Map.ofEntries(
                Map.entry("projectId", String.valueOf(projectId)),
                Map.entry("requestId", "p2a-rig-1"),
                Map.entry("episodeNumber", 2),
                Map.entry("sceneId", String.valueOf(sbScene.getId())),
                Map.entry("sceneCode", "2-1"),
                Map.entry("establishingMasterMediaId", sceneMasterImgId),
                Map.entry("lightingDirection", "右上方冷蓝霓虹侧逆光 + 门内暖黄补光"),
                Map.entry("colorTempTag", "冷青蓝雨夜 5600K"),
                Map.entry("axis180Rule", "林舟居左向右看，机位严守轴线南侧"),
                Map.entry("timeWeatherTag", "暴雨深夜"),
                Map.entry("characterVariantMap", Map.of(String.valueOf(hero.getId()), "battle_damaged"))));
        assertThat(rigRes.at("/ok").asBoolean()).isTrue();

        // Context Pack 单次聚合 + tokenBudgetChars 自动裁剪
        JsonNode packRes = mcpCall(mcpToken, "fusion_context_pack_get", Map.of(
                "projectId", String.valueOf(projectId),
                "episodeId", String.valueOf(sbEp.getId()),
                "sceneId", String.valueOf(sbScene.getId()),
                "shotId", String.valueOf(shot1.getId()),
                "tokenBudgetChars", 420));
        assertThat(packRes.at("/ok").asBoolean()).isTrue();
        assertThat(packRes.at("/data/activeCharacterVariants/0/variantCode").asText()).isEqualTo("battle_damaged");
        assertThat(packRes.at("/data/sceneRig/establishingMasterMediaId").asText()).isEqualTo(sceneMasterImgId);
        assertThat(packRes.at("/data/trimmed").asBoolean()).isTrue();

        // ==================== 2. 分镜时长/防割裂规划 + 连续接力链 ====================
        JsonNode planBlocked = mcpCall(mcpToken, "fusion_shot_plan_validate", Map.of(
                "projectId", String.valueOf(projectId),
                "sceneId", String.valueOf(sbScene.getId()),
                "modelProfile", "H3_DEFAULT",
                "shots", List.of(
                        Map.of("shotNumber", "BAD-1", "durationSec", 8.0,
                                "actionDescription", "林舟推门进入，然后拔剑格挡，接着转身跳窗",
                                "cameraMovement", "DOLLY_IN + DOLLY_OUT"),
                        Map.of("shotNumber", "FRAG-1", "durationSec", 1.1, "actionDescription", "看门", "cameraMovement", "STATIC_LOCK"),
                        Map.of("shotNumber", "FRAG-2", "durationSec", 1.2, "actionDescription", "抬手", "cameraMovement", "STATIC_LOCK"),
                        Map.of("shotNumber", "FRAG-3", "durationSec", 1.3, "actionDescription", "转身", "cameraMovement", "STATIC_LOCK"))));
        assertThat(planBlocked.at("/ok").asBoolean()).isTrue();
        assertThat(planBlocked.at("/data/passed").asBoolean()).isFalse();
        assertThat(planBlocked.at("/data/fragmentationAlert").asBoolean()).isTrue();
        assertThat(planBlocked.at("/data/splitProposals").size()).isEqualTo(1);

        // 建立 shot1 -> shot2 TAIL_TO_HEAD_FRAME 接力链
        JsonNode linkCreated = restPost(jwt,
                "/api/projects/" + projectId + "/supervision/phase2a/shot-plan/links",
                Map.of(
                        "sceneId", sbScene.getId(),
                        "chainGroupId", "scene-2-1-chain",
                        "sequenceOrder", 1,
                        "fromShotId", shot1.getId(),
                        "toShotId", shot2.getId(),
                        "transitionLinkMode", StoryboardPacingPlannerService.MODE_TAIL_TO_HEAD,
                        "eyelineDirection", "LEFT_TO_RIGHT",
                        "audioLeadLagMs", -300,
                        "handoffPoseNote", "右手按门把姿态无缝承接"));
        assertThat(linkCreated.at("/data/transitionLinkMode").asText()).isEqualTo("TAIL_TO_HEAD_FRAME");

        // ==================== 3. 8 维视频提示词编译与完整度门禁 ====================
        JsonNode compileShot1 = mcpCall(mcpToken, "fusion_video_prompt_compile", Map.of(
                "projectId", String.valueOf(projectId),
                "requestId", "p2a-prompt-1",
                "episodeId", String.valueOf(sbEp.getId()),
                "sceneId", String.valueOf(sbScene.getId()),
                "shotId", String.valueOf(shot1.getId()),
                "targetDurationSec", 3.0,
                "autoInheritBibleAndContinuity", true,
                "syncToStoryboard", true,
                "slots", Map.of(
                        "cameraMovement", "SLOW_DOLLY_IN（缓慢稳定前推）",
                        "initialFrameState", "0.0s 主角右手紧按潮湿铁门把手，微垂视线凝神聆听",
                        "atomicActionArc", "在 3.0s 内缓缓抬头，眉头紧锁并沉稳开口发问",
                        "endFrameHandoffState", "结束帧定格于主角右手稳扶门把、眼神直视右侧门缝的警戒姿态")));
        assertThat(compileShot1.at("/ok").asBoolean()).isTrue();
        assertThat(compileShot1.at("/data/spec/gatePassed").asBoolean()).isTrue();
        assertThat(compileShot1.at("/data/spec/completenessScore").asInt()).isGreaterThanOrEqualTo(90);
        assertThat(compileShot1.at("/data/spec/compiledPrompt").asText()).contains("battle_damaged", "冷青蓝雨夜");

        // ==================== 4. 真实 FFmpeg 抽帧宫格 + VLM 预审自愈升级 + 尾帧自动回填 ====================
        // 4A. 黑屏静止缺陷视频连续 3 次（maxSelfHealAttempts=2）：前 2 次 SELF_HEAL_REQUIRED，第 3 次 ESCALATED_TO_HUMAN
        JsonNode defectAttempt1 = mcpCall(mcpToken, "fusion_vlm_critic_evaluate", Map.of(
                "projectId", String.valueOf(projectId),
                "requestId", "vlm-def-1",
                "targetKind", "shot",
                "targetId", String.valueOf(shot2.getId()),
                "mediaResourceId", defectiveVideoId,
                "gridLayout", "2x2",
                "maxSelfHealAttempts", 2));
        assertThat(defectAttempt1.at("/ok").asBoolean()).isTrue();
        assertThat(defectAttempt1.at("/data/verdict").asText()).isEqualTo("SELF_HEAL_REQUIRED");
        assertThat(defectAttempt1.at("/data/decisionId").isNull()).isTrue();
        assertThat(defectAttempt1.at("/data/contactSheetMediaId").asText()).isNotBlank();

        JsonNode defectAttempt2 = mcpCall(mcpToken, "fusion_vlm_critic_evaluate", Map.of(
                "projectId", String.valueOf(projectId),
                "requestId", "vlm-def-2",
                "targetKind", "shot",
                "targetId", String.valueOf(shot2.getId()),
                "mediaResourceId", defectiveVideoId,
                "gridLayout", "2x2",
                "maxSelfHealAttempts", 2));
        assertThat(defectAttempt2.at("/data/verdict").asText()).isEqualTo("SELF_HEAL_REQUIRED");

        JsonNode defectAttempt3 = mcpCall(mcpToken, "fusion_vlm_critic_evaluate", Map.of(
                "projectId", String.valueOf(projectId),
                "requestId", "vlm-def-3",
                "targetKind", "shot",
                "targetId", String.valueOf(shot2.getId()),
                "mediaResourceId", defectiveVideoId,
                "gridLayout", "2x2",
                "maxSelfHealAttempts", 2));
        assertThat(defectAttempt3.at("/data/verdict").asText()).isEqualTo("ESCALATED_TO_HUMAN");
        assertThat(defectAttempt3.at("/data/decisionId").asLong()).isPositive();

        // 4B. 正常动态视频对 shot1 通过预审 -> 提取尾帧并自动回填到 shot1->shot2 接力链！
        JsonNode healthyPass = mcpCall(mcpToken, "fusion_vlm_critic_evaluate", Map.of(
                "projectId", String.valueOf(projectId),
                "requestId", "vlm-ok-1",
                "targetKind", "shot",
                "targetId", String.valueOf(shot1.getId()),
                "mediaResourceId", healthyVideo1Id,
                "gridLayout", "2x2",
                "maxSelfHealAttempts", 3));
        assertThat(healthyPass.at("/ok").asBoolean()).isTrue();
        assertThat(healthyPass.at("/data/verdict").asText()).isEqualTo("PASS");
        String extractedTailId = healthyPass.at("/data/tailFrameMediaId").asText();
        assertThat(extractedTailId).isNotBlank();

        // 编译 shot2 时自动继承 shot1 的 endFrameHandoffState 与刚刚提取的 tailFrameMediaId！
        JsonNode compileShot2 = mcpCall(mcpToken, "fusion_video_prompt_compile", Map.of(
                "projectId", String.valueOf(projectId),
                "requestId", "p2a-prompt-2",
                "episodeId", String.valueOf(sbEp.getId()),
                "sceneId", String.valueOf(sbScene.getId()),
                "shotId", String.valueOf(shot2.getId()),
                "targetDurationSec", 3.2,
                "autoInheritBibleAndContinuity", true,
                "slots", Map.of(
                        "cameraMovement", "STATIC_LOCK（稳态锁镜）",
                        "atomicActionArc", "在 3.2s 内缓缓推开木门并顺着门缝冷声警告",
                        "endFrameHandoffState", "结束帧定格于木门半开、主角侧身戒备定格姿态")));
        assertThat(compileShot2.at("/ok").asBoolean()).isTrue();
        assertThat(compileShot2.at("/data/spec/gatePassed").asBoolean()).isTrue();
        assertThat(compileShot2.at("/data/spec/referenceMediaIds/0").asText()).isEqualTo(extractedTailId);
        assertThat(compileShot2.at("/data/spec/slots/initialFrameState").asText()).contains("承接上一镜");

        // ==================== 5. 音色锚点 + 导轨时长锁 + 真实 FFmpeg 2D Animatic + ANIMATIC_PRE_VIZ 锁稿 ====================
        JsonNode castRes = mcpCall(mcpToken, "fusion_voice_cast_upsert", Map.of(
                "projectId", String.valueOf(projectId),
                "requestId", "p2a-vc-1",
                "characterAssetId", String.valueOf(hero.getId()),
                "voiceCode", "zh_male_calm_01",
                "voiceName", "沉稳男主",
                "speechRate", 1.0,
                "defaultEmotion", "警觉"));
        assertThat(castRes.at("/ok").asBoolean()).isTrue();

        JsonNode vo1Res = mcpCall(mcpToken, "fusion_dialogue_audio_bind", Map.ofEntries(
                Map.entry("projectId", String.valueOf(projectId)),
                Map.entry("requestId", "p2a-vo-1"),
                Map.entry("episodeId", String.valueOf(sbEp.getId())),
                Map.entry("sceneId", String.valueOf(sbScene.getId())),
                Map.entry("shotId", String.valueOf(shot1.getId())),
                Map.entry("characterAssetId", String.valueOf(hero.getId())),
                Map.entry("dialogueText", "里面有人吗？"),
                Map.entry("generateGuideTrack", true),
                Map.entry("guideDurationSec", 1.8),
                Map.entry("leadLagMs", 0),
                Map.entry("syncShotDuration", false)));
        assertThat(vo1Res.at("/ok").asBoolean()).isTrue();
        String vo1MediaId = vo1Res.at("/data/dialogueAudio/audioMediaId").asText();
        assertThat(vo1Res.at("/data/dialogueAudio/measuredDurationSec").asDouble()).isBetween(1.5, 2.2);

        JsonNode animaticRes = mcpCall(mcpToken, "fusion_animatic_render", Map.of(
                "projectId", String.valueOf(projectId),
                "requestId", "p2a-animatic-1",
                "episodeId", String.valueOf(sbEp.getId()),
                "sceneId", String.valueOf(sbScene.getId()),
                "title", "第2集1场 2D Animatic",
                "width", 320,
                "height", 180,
                "fps", 15,
                "submitMilestoneLock", true));
        assertThat(animaticRes.at("/ok").asBoolean()).isTrue();
        Long manifestId = animaticRes.at("/data/manifestId").asLong();
        var completed = RenderAwait.terminal(renderJobs, projectId, "ANIMATIC_2D", animaticRes.at("/data/renderJobId").asLong());
        assertThat(completed.status()).isEqualTo("COMPLETED");
        var preview = timelineService.getTimelineManifest(projectId, manifestId);
        Long animaticDecisionId = preview.animaticDecisionId();
        assertThat(preview.animaticMediaId()).isNotBlank().isEqualTo(completed.outputMediaId());
        assertThat(animaticDecisionId).isPositive();

        // 审批 ANIMATIC_PRE_VIZ 决策单 -> animaticApproved 变为 true
        restPost(jwt, "/api/supervision/projects/" + projectId + "/decisions/" + animaticDecisionId + "/decide",
                Map.of("action", "APPROVE_AND_LOCK", "note", "Animatic 节奏锁稿通过，放行 H3 生视频"));
        JsonNode readiness = restGet(jwt, "/api/projects/" + projectId
                + "/supervision/phase2a/timeline/pre-video-readiness?episodeId=" + sbEp.getId()
                + "&sceneId=" + sbScene.getId());
        assertThat(readiness.at("/data/animaticApproved").asBoolean()).isTrue();

        // ==================== 6. 多轨粗剪清单 + 真实 FFmpeg 渲染 + 时间码反查 + 单镜热替换 ====================
        String dialogueTake = ingestSampleAudio(projectId, actor, 1.8, "dialogue-take.wav");
        assertThat(dialogueTake).isNotEqualTo(vo1MediaId);
        JsonNode manifestUpsert = mcpCall(mcpToken, "fusion_timeline_manifest_upsert", Map.ofEntries(
                Map.entry("projectId", String.valueOf(projectId)),
                Map.entry("requestId", "p2a-tl-1"),
                Map.entry("episodeId", String.valueOf(sbEp.getId())),
                Map.entry("sceneId", String.valueOf(sbScene.getId())),
                Map.entry("title", "第2集1场多轨粗剪"),
                Map.entry("fps", 15),
                Map.entry("width", 320),
                Map.entry("height", 180),
                Map.entry("videoClips", List.of(
                        Map.of("shotId", String.valueOf(shot1.getId()), "shotNumber", "2-1-A",
                                "sceneId", String.valueOf(sbScene.getId()), "mediaResourceId", healthyVideo1Id,
                                "mediaKind", "VIDEO", "trimInSec", 0.0, "trimOutSec", 2.0,
                                "playbackRate", 1.0, "transitionMode", "TAIL_TO_HEAD_FRAME"),
                        Map.of("shotId", String.valueOf(shot2.getId()), "shotNumber", "2-1-B",
                                "sceneId", String.valueOf(sbScene.getId()), "mediaResourceId", healthyVideo2Id,
                                "mediaKind", "VIDEO", "trimInSec", 0.0, "trimOutSec", 2.0,
                                "playbackRate", 1.0, "transitionMode", "AUDIO_JL_BRIDGE"))),
                Map.entry("dialogueClips", List.of(
                        Map.of("shotId", String.valueOf(shot1.getId()), "mediaResourceId", dialogueTake,
                                "timelineStartSec", 0.3, "leadLagMs", -200, "durationSec", 1.8, "volume", 1.0))),
                Map.entry("bgmSfxClips", List.of(
                        Map.of("clipType", "BGM", "mediaResourceId", bgmWavId,
                                "timelineStartSec", 0.0, "durationSec", 4.0, "baseVolume", 0.6, "duckingVolume", 0.2)))));
        assertThat(manifestUpsert.at("/ok").asBoolean()).isTrue();
        Long tlId = manifestUpsert.at("/data/manifest/id").asLong();
        assertThat(tlId).isEqualTo(manifestId);

        JsonNode rcRender = mcpCall(mcpToken, "fusion_timeline_render_rough_cut", Map.of(
                "projectId", String.valueOf(projectId),
                "requestId", "p2a-rc-1",
                "manifestId", String.valueOf(tlId)));
        assertThat(rcRender.at("/ok").asBoolean()).isTrue();
        var cut = RenderAwait.terminal(renderJobs, projectId, "ROUGH_CUT", rcRender.at("/data/renderJobId").asLong());
        assertThat(cut.status()).isEqualTo("COMPLETED");
        var currentCut = timelineService.getTimelineManifest(projectId, tlId);
        assertThat(currentCut.roughCutMediaId()).isNotBlank().isEqualTo(cut.outputMediaId());
        assertThat(currentCut.roughCutStale()).isFalse();
        assertThat(currentCut.totalDurationSec()).isBetween(3.5, 4.6);

        // 时间码反查：2.7s 应命中 shot2 (2-1-B) 相对偏移 0.7s
        JsonNode tcHit = mcpCall(mcpToken, "fusion_timeline_resolve_timecode", Map.of(
                "projectId", String.valueOf(projectId),
                "manifestId", String.valueOf(tlId),
                "timecodeSec", 2.7));
        assertThat(tcHit.at("/ok").asBoolean()).isTrue();
        assertThat(tcHit.at("/data/matched").asBoolean()).isTrue();
        assertThat(tcHit.at("/data/shotId").asLong()).isEqualTo(shot2.getId());
        assertThat(tcHit.at("/data/relativeOffsetSec").asDouble()).isEqualTo(0.7);

        // 单镜热替换：保持对白 J-Cut 与 BGM 不变，仅替换 shot2 媒体并标脏粗剪
        JsonNode swapRes = mcpCall(mcpToken, "fusion_timeline_hot_swap_shot", Map.of(
                "projectId", String.valueOf(projectId),
                "requestId", "p2a-swap-1",
                "episodeId", String.valueOf(sbEp.getId()),
                "shotId", String.valueOf(shot2.getId()),
                "newMediaId", replacementVideoId));
        assertThat(swapRes.at("/ok").asBoolean()).isTrue();
        assertThat(swapRes.at("/data/roughCutStale").asBoolean()).isTrue();
        assertThat(swapRes.at("/data/newMediaId").asText()).isEqualTo(replacementVideoId);
        assertThat(swapRes.at("/data/manifest/dialogueClips").size()).isEqualTo(1);
        assertThat(swapRes.at("/data/manifest/dialogueClips/0/leadLagMs").asInt()).isEqualTo(-200);

        // ==================== 7. 并发互斥测试：同目标 VLM 预审串行序号 + 热替换乐观锁冲突 ====================
        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<VlmContinuityCriticService.CriticReportView>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await(10, TimeUnit.SECONDS);
                return vlmCriticService.evaluate(projectId,
                        new VlmContinuityCriticService.CriticEvaluateRequest(
                                "shot", shot1.getId(), healthyVideo1Id, "2x2", 3, 80, 70, List.of()),
                        actor);
            }));
        }
        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        Set<Integer> attemptNos = new HashSet<>();
        for (Future<VlmContinuityCriticService.CriticReportView> f : futures) {
            attemptNos.add(f.get(60, TimeUnit.SECONDS).attemptNo());
        }
        pool.shutdownNow();
        // 4 个并发线程严格分配互不重复的递增轮次号
        assertThat(attemptNos).hasSize(threads);

        // 过期 expectedVersion 热替换必须触发 VERSION_CONFLICT
        assertThatThrownBy(() -> timelineService.refreshShotMediaOnTimeline(
                projectId, sbEp.getId(), shot2.getId(), healthyVideo2Id, 0, user.getId()))
                .isInstanceOf(SupervisionException.class)
                .satisfies(ex -> assertThat(((SupervisionException) ex).getErrorCode()).isEqualTo("VERSION_CONFLICT"));
    }

    private User createUser() {
        User user = User.builder()
                .username("p2a_" + UUID.randomUUID().toString().substring(0, 8))
                .password("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyhash1")
                .nickname("Phase2A测试导演")
                .status(1)
                .build();
        userMapper.insert(user);
        return user;
    }

    private Project createProject(Long userId, String name) {
        Project project = Project.builder()
                .name(name)
                .ownerType(1)
                .ownerId(userId)
                .scope(2)
                .status(1)
                .version(0)
                .build();
        projectMapper.insert(project);
        return project;
    }

    private String ingestSampleImage(Long projectId, CanvasActor actor, Color color, String name) throws Exception {
        Path png = Files.createTempFile("it-img-", ".png");
        try {
            BufferedImage img = new BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            try {
                g.setColor(color);
                g.fillRect(0, 0, 320, 180);
                g.setColor(Color.WHITE);
                g.fillRect(100, 50, 120, 80);
            } finally {
                g.dispose();
            }
            ImageIO.write(img, "png", png.toFile());
            var res = mediaIntakeService.result(png, name, "image/png",
                    "it-img-" + UUID.randomUUID().toString().substring(0, 10),
                    projectId, ResourceCommandContext.user(actor, null));
            return res.id();
        } finally {
            Files.deleteIfExists(png);
        }
    }

    private String ingestGeneratedVideo(Long projectId, CanvasActor actor, boolean defectiveBlack, String name) throws Exception {
        Path mp4 = Files.createTempFile("it-vid-", ".mp4");
        try {
            List<String> cmd = defectiveBlack
                    ? List.of("ffmpeg", "-hide_banner", "-nostdin", "-y",
                    "-f", "lavfi", "-i", "color=c=black:s=320x180:d=2.2:r=15",
                    "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", mp4.toString())
                    : List.of("ffmpeg", "-hide_banner", "-nostdin", "-y",
                    "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=15:duration=2.4",
                    "-f", "lavfi", "-i", "sine=frequency=330:duration=2.4", "-c:a", "aac",
                    "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", mp4.toString());
            Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            assertThat(proc.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(proc.exitValue()).isZero();
            var res = mediaIntakeService.result(mp4, name, "video/mp4",
                    "it-vid-" + UUID.randomUUID().toString().substring(0, 10),
                    projectId, ResourceCommandContext.user(actor, null));
            return res.id();
        } finally {
            Files.deleteIfExists(mp4);
        }
    }

    private String ingestSampleAudio(Long projectId, CanvasActor actor, double durSec, String name) throws Exception {
        Path wav = Files.createTempFile("it-wav-", ".wav");
        try {
            Process proc = new ProcessBuilder(
                    "ffmpeg", "-hide_banner", "-nostdin", "-y",
                    "-f", "lavfi", "-i", "sine=frequency=330:sample_rate=44100:duration=" + durSec,
                    "-af", "volume=0.05", "-ac", "1", "-ar", "44100", wav.toString())
                    .redirectErrorStream(true).start();
            assertThat(proc.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(proc.exitValue()).isZero();
            var res = mediaIntakeService.result(wav, name, "audio/wav",
                    "it-wav-" + UUID.randomUUID().toString().substring(0, 10),
                    projectId, ResourceCommandContext.user(actor, null));
            return res.id();
        } finally {
            Files.deleteIfExists(wav);
        }
    }

    private JsonNode restGet(String jwt, String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .GET().build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).isEqualTo(200);
        return objectMapper.readTree(resp.body());
    }

    private JsonNode restPost(String jwt, String path, Object body) throws Exception {
        HttpResponse<String> resp = restPostRaw(jwt, path, body);
        assertThat(resp.statusCode()).isEqualTo(200);
        return objectMapper.readTree(resp.body());
    }

    private HttpResponse<String> restPostRaw(String jwt, String path, Object body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode mcpCall(String mcpToken, String toolName, Map<String, Object> args) throws Exception {
        Map<String, Object> rpc = Map.of(
                "jsonrpc", "2.0",
                "id", UUID.randomUUID().toString(),
                "method", "tools/call",
                "params", Map.of("name", toolName, "arguments", args));
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/api/mcp"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpToken)
                .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-06-18")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(rpc)))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).isEqualTo(200);
        return objectMapper.readTree(resp.body()).at("/result/structuredContent");
    }
}
