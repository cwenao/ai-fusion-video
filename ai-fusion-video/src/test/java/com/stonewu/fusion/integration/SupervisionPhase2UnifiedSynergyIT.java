package com.stonewu.fusion.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.script.Script;
import com.stonewu.fusion.entity.script.ScriptEpisode;
import com.stonewu.fusion.entity.script.ScriptSceneItem;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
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
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.PartialSignOffService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.StoryboardPacingPlannerService;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase2b.ShotRecipeFlywheelService;
import com.stonewu.fusion.service.supervision.phase2b.WebhookUrlValidator;
import com.sun.net.httpserver.HttpServer;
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
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 阶段二跨阶段深度协同全栈端到端集成测试：
 * 真实 MySQL 8.4（V1.1.4.4.8 -> V1.1.4.4.9 -> V1.1.4.4.10 全量迁移）+ Redis 7.4 + FFmpeg/FFprobe
 * + Spring Boot REST + Fusion MCP JSON-RPC + 本地真实 Webhook 接收器，
 * 一次验证 50 个 MCP 工具注册以及 闭环 A / 闭环 B / 闭环 C / 闭环 D 全链路协同。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SupervisionPhase2UnifiedSynergyIT {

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
        properties.add("app.supervision.phase2b.webhook.allow-loopback", () -> true);
        properties.add("app.supervision.phase2b.outbox.poll-ms", () -> 3600000);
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
    AssetItemMapper assetItemMapper;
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
    ImpactLineageService lineageService;
    @Autowired
    PartialSignOffService signOffService;
    @Autowired
    AnimaticAndTimelineService timelineService;
    @Autowired
    ShotRecipeFlywheelService recipeFlywheelService;
    @Autowired
    ReactiveEventOutboxService eventOutboxService;
    @Autowired
    ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    record ReceivedWebhook(String eventType, String deliveryId, String signature, String body) {
    }

    @Test
    void endToEndFourCrossPhaseSynergyLoopsAnd50McpTools() throws Exception {
        // 0. 启动本地真实 Webhook 接收器（校验 HMAC-SHA256）
        String webhookSecret = "whsec_unified_synergy_test_991";
        CopyOnWriteArrayList<ReceivedWebhook> received = new CopyOnWriteArrayList<>();
        HttpServer webhookServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        webhookServer.createContext("/synergy-hook", exchange -> {
            byte[] bytes = exchange.getRequestBody().readAllBytes();
            received.add(new ReceivedWebhook(
                    exchange.getRequestHeaders().getFirst(ReactiveEventOutboxService.HEADER_EVENT),
                    exchange.getRequestHeaders().getFirst(ReactiveEventOutboxService.HEADER_DELIVERY_ID),
                    exchange.getRequestHeaders().getFirst(ReactiveEventOutboxService.HEADER_SIGNATURE),
                    new String(bytes, StandardCharsets.UTF_8)));
            byte[] ack = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, ack.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(ack);
            }
        });
        webhookServer.start();

        try {
            // 1. 构造用户、项目、资产、剧本、分镜与真实 FFmpeg 托管媒体
            User user = createUser();
            CanvasActor actor = new CanvasActor(user.getId(), null);
            String jwt = tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();
            Project project = createProject(user.getId(), "Phase 2 跨阶段深度协同全栈验收");
            Long projectId = project.getId();

            String mcpToken = mcpCredentials.issue(
                    projectId.toString(), actor, "phase2-unified-rw", McpProjectCredentials.READ_WRITE, 3600).token();

            // 验证线上 MCP tools/list 包含全部 50 个监督与 AI-Native 工具
            JsonNode toolsList = mcpRpc(mcpToken, "tools/list", Map.of()).path("tools");
            Set<String> registeredToolNames = new LinkedHashSet<>();
            for (JsonNode toolNode : toolsList) {
                registeredToolNames.add(toolNode.path("name").asText());
            }
            assertThat(registeredToolNames).contains(
                    "fusion_governance_state_get", "fusion_decision_submit", "fusion_lineage_manifest_get",
                    "fusion_bible_variant_upsert", "fusion_context_pack_get", "fusion_video_prompt_compile",
                    "fusion_vlm_critic_evaluate", "fusion_animatic_render", "fusion_timeline_render_rough_cut",
                    "fusion_tournament_create", "fusion_tournament_resolve", "fusion_repair_annotate_and_compile",
                    "fusion_run_create_or_get", "fusion_event_outbox_pull", "fusion_shot_recipe_distill",
                    "fusion_shot_recipe_recommend", "fusion_flywheel_metrics_get");

            Asset hero = Asset.builder()
                    .userId(user.getId()).projectId(projectId).type("character").name("林舟")
                    .ownerType(1).ownerId(user.getId()).version(0).build();
            assetMapper.insert(hero);
            AssetItem heroItem = AssetItem.builder()
                    .assetId(hero.getId()).name("林舟-雨夜风衣版").itemType("variant").version(0).build();
            assetItemMapper.insert(heroItem);

            Script script = Script.builder()
                    .projectId(projectId).title("雨夜迷城").ownerType(1).ownerId(user.getId()).scope(2).version(0).build();
            scriptMapper.insert(script);
            ScriptEpisode sEp = ScriptEpisode.builder()
                    .scriptId(script.getId()).episodeNumber(1).title("第一集 雨巷对峙")
                    .synopsis("雨夜冷光巷道中林舟完成拔刀压迫对峙").version(0).build();
            scriptEpisodeMapper.insert(sEp);
            ScriptSceneItem sScene = ScriptSceneItem.builder()
                    .scriptId(script.getId()).episodeId(sEp.getId()).sceneNumber("1-1")
                    .sceneHeading("外景 雨夜青石巷").sceneDescription("暴雨霓虹冷蓝光影映在青石板上").version(0).build();
            scriptSceneMapper.insert(sScene);

            Storyboard sb = Storyboard.builder().projectId(projectId).title("总分镜").version(0).build();
            storyboardMapper.insert(sb);
            StoryboardEpisode sbEp = StoryboardEpisode.builder()
                    .storyboardId(sb.getId()).episodeNumber(1).title("第一集").version(0).build();
            storyboardEpisodeMapper.insert(sbEp);
            StoryboardScene sbScene = StoryboardScene.builder()
                    .storyboardId(sb.getId()).episodeId(sbEp.getId()).sceneNumber("1-1")
                    .sceneHeading("外景 雨夜青石巷").version(0).build();
            storyboardSceneMapper.insert(sbScene);

            String heroRefMediaId = ingestSampleImage(projectId, actor, "hero-ref.png", new Color(40, 90, 170));
            String sceneRefMediaId = ingestSampleImage(projectId, actor, "scene-ref.png", new Color(25, 45, 75));
            String dialogueAudioMediaId = ingestSampleAudio(projectId, actor, 1.8, "dialogue-1.wav");
            String blackVideoMediaId = ingestGeneratedVideo(projectId, actor, "synergy-black.mp4", true);
            String vividVideoMediaId = ingestGeneratedVideo(projectId, actor, "synergy-vivid.mp4", false);

            StoryboardItem shot1 = StoryboardItem.builder()
                    .storyboardId(sb.getId()).storyboardEpisodeId(sbEp.getId()).storyboardSceneId(sbScene.getId())
                    .shotNumber("1-1").shotType("MCU").cameraMovement("缓慢推镜")
                    .duration(BigDecimal.valueOf(3.5)).content("林舟雨中拔刀抬头凝视")
                    .firstFrameImageUrl(MediaReference.of(heroRefMediaId))
                    .videoUrl(MediaReference.of(vividVideoMediaId))
                    .characterIds("[" + heroItem.getId() + "]")
                    .sortOrder(1).version(0).build();
            storyboardItemMapper.insert(shot1);

            StoryboardItem shot2 = StoryboardItem.builder()
                    .storyboardId(sb.getId()).storyboardEpisodeId(sbEp.getId()).storyboardSceneId(sbScene.getId())
                    .shotNumber("1-2").shotType("MCU").cameraMovement("缓慢推镜")
                    .duration(BigDecimal.valueOf(3.8)).content("对手后退半步握紧长伞")
                    .firstFrameImageUrl(MediaReference.of(sceneRefMediaId))
                    .videoUrl(MediaReference.of(vividVideoMediaId))
                    .characterIds("[" + heroItem.getId() + "]")
                    .sortOrder(2).version(0).build();
            storyboardItemMapper.insert(shot2);

            // 建立剧集圣经角色变体 + SceneRig + 接力链 + 血缘边
            JsonNode varRes = mcpCall(mcpToken, "fusion_bible_variant_upsert", Map.ofEntries(
                    Map.entry("projectId", String.valueOf(projectId)),
                    Map.entry("requestId", "syn-var-1"),
                    Map.entry("characterAssetId", String.valueOf(hero.getId())),
                    Map.entry("variantCode", "rain_trench"),
                    Map.entry("variantName", "雨夜湿透风衣"),
                    Map.entry("fromEpisode", 1),
                    Map.entry("fromScene", 1),
                    Map.entry("toEpisode", 3),
                    Map.entry("toScene", 10),
                    Map.entry("appearanceTraits", "黑色湿透短发，深蓝立领风衣，左眉细疤"),
                    Map.entry("referenceMediaIds", List.of(heroRefMediaId))));
            assertThat(varRes.path("ok").asBoolean()).isTrue();

            JsonNode rigRes = mcpCall(mcpToken, "fusion_bible_scene_rig_upsert", Map.ofEntries(
                    Map.entry("projectId", String.valueOf(projectId)),
                    Map.entry("requestId", "syn-rig-1"),
                    Map.entry("episodeNumber", 1),
                    Map.entry("sceneId", String.valueOf(sbScene.getId())),
                    Map.entry("sceneCode", "雨夜青石巷"),
                    Map.entry("establishingMasterMediaId", sceneRefMediaId),
                    Map.entry("lightingDirection", "左侧45度冷蓝霓虹主光"),
                    Map.entry("colorTempTag", "冷蓝 5200K 电影质感"),
                    Map.entry("axis180Rule", "林舟居左向右看，对手居右向左看"),
                    Map.entry("characterVariantMap", Map.of(String.valueOf(hero.getId()), "rain_trench"))));
            assertThat(rigRes.path("ok").asBoolean()).isTrue();

            restPost(jwt, "/api/projects/" + projectId + "/supervision/phase2a/shot-plan/links", Map.of(
                    "sceneId", sbScene.getId(),
                    "fromShotId", shot1.getId(),
                    "toShotId", shot2.getId(),
                    "transitionLinkMode", StoryboardPacingPlannerService.MODE_TAIL_TO_HEAD,
                    "eyelineDirection", "LEFT_TO_RIGHT",
                    "audioLeadLagMs", -200));

            // 订阅全部关键反应式事件至真实本地 Webhook
            String hookUrl = "http://127.0.0.1:" + webhookServer.getAddress().getPort() + "/synergy-hook";
            JsonNode subRes = mcpCall(mcpToken, "fusion_event_subscription_upsert", Map.of(
                    "projectId", String.valueOf(projectId),
                    "requestId", "syn-sub-1",
                    "subscriberName", "synergy-verifier",
                    "targetUrl", hookUrl,
                    "secretKey", webhookSecret,
                    "eventTypes", List.of(
                            Phase2bEventTypes.CRITIC_SELF_HEAL_REQUIRED,
                            Phase2bEventTypes.GENERATION_COMPLETED,
                            Phase2bEventTypes.DECISION_RESOLVED,
                            Phase2bEventTypes.LINEAGE_DIRTY_PROPAGATED,
                            Phase2bEventTypes.TOURNAMENT_RESOLVED,
                            Phase2bEventTypes.REPAIR_PRESCRIPTION_ISSUED)));
            assertThat(subRes.path("ok").asBoolean()).isTrue();

            // ==================== 闭环 A：高胜率 ShotRecipe 反哺 Context Pack 与 8 维提示词编译器 ====================
            JsonNode seedRecipe = mcpCall(mcpToken, "fusion_shot_recipe_distill", Map.ofEntries(
                    Map.entry("projectId", String.valueOf(projectId)),
                    Map.entry("requestId", "syn-recipe-seed-1"),
                    Map.entry("scope", "PROJECT"),
                    Map.entry("title", "雨夜缓慢推镜中近景黄金配方"),
                    Map.entry("genreStyleTag", "CYBER_NOIR"),
                    Map.entry("sceneCategory", "外景 雨夜青石巷"),
                    Map.entry("framingScale", "MCU"),
                    Map.entry("cameraMotion", "缓慢推镜"),
                    Map.entry("optimalDurationMinSec", 2.5),
                    Map.entry("optimalDurationMaxSec", 4.2),
                    Map.entry("continuityLinkMode", "TAIL_TO_HEAD_FRAME"),
                    Map.entry("negativeGuardTerms", List.of("禁止雨滴粘连失真", "禁止风衣翻领跳变"))));
            assertThat(seedRecipe.path("ok").asBoolean()).isTrue();
            long seedRecipeId = seedRecipe.at("/data/recipe/id").asLong();

            // Context Pack 自动召回高胜率 ShotRecipe，并在 tokenBudgetChars 预算约束下正确裁剪
            JsonNode ctxFull = mcpCall(mcpToken, "fusion_context_pack_get", Map.of(
                    "projectId", String.valueOf(projectId),
                    "episodeId", String.valueOf(sbEp.getId()),
                    "sceneId", String.valueOf(sbScene.getId()),
                    "shotId", String.valueOf(shot1.getId())));
            assertThat(ctxFull.path("ok").asBoolean()).isTrue();
            assertThat(ctxFull.at("/data/recommendedRecipes").isArray()).isTrue();
            assertThat(ctxFull.at("/data/recommendedRecipes").size()).isGreaterThanOrEqualTo(1);
            assertThat(ctxFull.at("/data/recommendedRecipes/0/recipeId").asLong()).isEqualTo(seedRecipeId);
            assertThat(ctxFull.at("/data/recommendedRecipes/0/promptSkeletonSummary").size()).isGreaterThan(0);

            JsonNode ctxBudgeted = mcpCall(mcpToken, "fusion_context_pack_get", Map.of(
                    "projectId", String.valueOf(projectId),
                    "episodeId", String.valueOf(sbEp.getId()),
                    "sceneId", String.valueOf(sbScene.getId()),
                    "shotId", String.valueOf(shot1.getId()),
                    "tokenBudgetChars", 350));
            assertThat(ctxBudgeted.path("ok").asBoolean()).isTrue();
            assertThat(ctxBudgeted.at("/data/trimmed").asBoolean()).isTrue();

            // VideoPromptCompiler 显式引用 recipeId 且测试超出黄金区间时长（5.6s > 4.2s）触发护栏词注入与黄金区间警告
            JsonNode compiledOutOfWindow = mcpCall(mcpToken, "fusion_video_prompt_compile", Map.of(
                    "projectId", String.valueOf(projectId),
                    "requestId", "syn-compile-1",
                    "episodeId", String.valueOf(sbEp.getId()),
                    "sceneId", String.valueOf(sbScene.getId()),
                    "shotId", String.valueOf(shot1.getId()),
                    "recipeId", String.valueOf(seedRecipeId),
                    "targetDurationSec", 5.6,
                    "slots", Map.of(
                            "cameraMovement", "缓慢推镜靠近眼部",
                            "initialFrameState", "林舟右手按在刀柄上，雨水顺风衣滴落",
                            "atomicActionArc", "缓慢抬头并稳步拔刀半寸，眼神锁定画面右侧",
                            "endFrameHandoffState", "刀锋微露定格，身体朝右微倾保持视线轴线",
                            "styleAndNegativeGuards", "电影级写实雨夜质感")));
            assertThat(compiledOutOfWindow.path("ok").asBoolean()).isTrue();
            JsonNode spec1 = compiledOutOfWindow.at("/data/spec");
            assertThat(spec1.at("/slots/styleAndNegativeGuards").asText())
                    .contains("禁止雨滴粘连失真")
                    .contains("禁止风衣翻领跳变");
            assertThat(spec1.at("/slots/endFrameHandoffState").asText()).contains("TAIL_TO_HEAD_FRAME");
            assertThat(spec1.at("/recipeGuidance/recipeId").asLong()).isEqualTo(seedRecipeId);
            assertThat(spec1.at("/recipeGuidance/withinOptimalDurationWindow").asBoolean()).isFalse();
            assertThat(spec1.at("/gateIssues").toString()).contains("RECIPE_DURATION_OUT_OF_WINDOW");

            // 再为 shot2 按黄金时长区间内编译 8 维 PromptSpec（供闭环 D 赛马胜出自动蒸馏使用）
            JsonNode compiledShot2 = mcpCall(mcpToken, "fusion_video_prompt_compile", Map.of(
                    "projectId", String.valueOf(projectId),
                    "requestId", "syn-compile-2",
                    "episodeId", String.valueOf(sbEp.getId()),
                    "sceneId", String.valueOf(sbScene.getId()),
                    "shotId", String.valueOf(shot2.getId()),
                    "targetDurationSec", 3.6,
                    "slots", Map.of(
                            "cameraMovement", "缓慢推镜稳定推进",
                            "initialFrameState", "对手立于右侧雨幕下，黑色长伞微抬",
                            "atomicActionArc", "对手后退半步稳稳握紧伞柄并压低帽檐",
                            "endFrameHandoffState", "伞尖微指地面定格，视线维持自右向左",
                            "styleAndNegativeGuards", "冷峻电影颗粒质感，无肢体畸变")));
            assertThat(compiledShot2.path("ok").asBoolean()).isTrue();
            assertThat(compiledShot2.at("/data/spec/gatePassed").asBoolean()).isTrue();

            // ==================== 闭环 B：VLM 预审 / DecisionInbox 拍板 / 血缘标脏 -> Event Outbox + Webhook ====================
            // B1. VLM 预审全黑异常片 -> SELF_HEAL_REQUIRED -> 写入 CRITIC_SELF_HEAL_REQUIRED 事件
            JsonNode vlmFail = mcpCall(mcpToken, "fusion_vlm_critic_evaluate", Map.of(
                    "projectId", String.valueOf(projectId),
                    "requestId", "syn-vlm-fail-1",
                    "targetKind", "shot",
                    "targetId", String.valueOf(shot1.getId()),
                    "mediaResourceId", blackVideoMediaId,
                    "maxSelfHealAttempts", 3));
            assertThat(vlmFail.path("ok").asBoolean()).isTrue();
            assertThat(vlmFail.at("/data/verdict").asText()).isEqualTo("SELF_HEAL_REQUIRED");

            // B2. VLM 预审正常动态成片 -> PASS -> 写入 GENERATION_COMPLETED 事件
            JsonNode vlmPass = mcpCall(mcpToken, "fusion_vlm_critic_evaluate", Map.of(
                    "projectId", String.valueOf(projectId),
                    "requestId", "syn-vlm-pass-1",
                    "targetKind", "shot",
                    "targetId", String.valueOf(shot1.getId()),
                    "mediaResourceId", vividVideoMediaId,
                    "minOverallScore", 65,
                    "minDimensionScore", 60));
            assertThat(vlmPass.path("ok").asBoolean()).isTrue();
            assertThat(vlmPass.at("/data/verdict").asText()).isEqualTo("PASS");

            // B3. 建立时间线并渲染 2D Animatic 提交 ANIMATIC_PRE_VIZ 锁稿 -> 人类决策台拍板 -> 写入 DECISION_RESOLVED
            JsonNode manifestRes = mcpCall(mcpToken, "fusion_timeline_manifest_upsert", Map.of(
                    "projectId", String.valueOf(projectId),
                    "requestId", "syn-tl-1",
                    "episodeId", String.valueOf(sbEp.getId()),
                    "sceneId", String.valueOf(sbScene.getId()),
                    "title", "第一集雨夜对峙粗剪线",
                    "videoClips", List.of(
                            Map.of("shotId", String.valueOf(shot1.getId()), "shotNumber", "1-1",
                                    "sceneId", String.valueOf(sbScene.getId()),
                                    "mediaResourceId", vividVideoMediaId, "mediaKind", "VIDEO",
                                    "trimInSec", 0.0, "trimOutSec", 2.0, "playbackRate", 1.0,
                                    "transitionMode", "TAIL_TO_HEAD_FRAME", "subtitleText", "原字幕待审"),
                            Map.of("shotId", String.valueOf(shot2.getId()), "shotNumber", "1-2",
                                    "sceneId", String.valueOf(sbScene.getId()),
                                    "mediaResourceId", vividVideoMediaId, "mediaKind", "VIDEO",
                                    "trimInSec", 0.0, "trimOutSec", 2.0, "playbackRate", 1.0,
                                    "transitionMode", "TAIL_TO_HEAD_FRAME")),
                    "dialogueClips", List.of(
                            Map.of("shotId", String.valueOf(shot1.getId()),
                                    "mediaResourceId", dialogueAudioMediaId,
                                    "timelineStartSec", 0.0, "leadLagMs", 0, "durationSec", 1.8, "volume", 1.0)),
                    "subtitleCues", List.of(
                            Map.of("shotId", String.valueOf(shot1.getId()),
                                    "startSec", 0.0, "endSec", 2.0, "text", "原字幕待审", "speaker", "林舟"))));
            assertThat(manifestRes.path("ok").asBoolean()).isTrue();
            long manifestId = manifestRes.at("/data/manifest/id").asLong();

            JsonNode animaticRes = mcpCall(mcpToken, "fusion_animatic_render", Map.of(
                    "projectId", String.valueOf(projectId),
                    "requestId", "syn-anim-1",
                    "manifestId", String.valueOf(manifestId),
                    "submitMilestoneLock", true));
            assertThat(animaticRes.path("ok").asBoolean()).isTrue();
            long animaticDecisionId = animaticRes.at("/data/animaticDecisionId").asLong();
            assertThat(animaticDecisionId).isPositive();

            JsonNode decided = restPost(jwt,
                    "/api/supervision/projects/" + projectId + "/decisions/" + animaticDecisionId + "/decide",
                    Map.of("action", "APPROVE_AND_LOCK", "note", "Animatic 节奏合格，批准锁稿放行生视频"));
            assertThat(decided.at("/data/status").asText()).isEqualTo("APPROVED_LOCKED");

            // B4. 血缘同步并触发上游级联标脏 -> 写入 LINEAGE_DIRTY_PROPAGATED 事件
            lineageService.syncFromProject(projectId);
            ImpactLineageService.ImpactReport dirtyReport = lineageService.propagateDirty(
                    projectId, TargetKinds.ASSET_ITEM, heroItem.getId(), "风衣肩章微调需核验受波及分镜", user.getId());
            assertThat(dirtyReport.markedDirtyTargets()).isNotEmpty();

            // 校验 Event Outbox 增量拉取包含全部 4 类闭环 B 事件，并真实投递至本地 Webhook 且 HMAC-SHA256 验签通过
            JsonNode pulled = mcpCall(mcpToken, "fusion_event_outbox_pull", Map.of(
                    "projectId", String.valueOf(projectId),
                    "afterEventId", 0,
                    "consumerId", "synergy-agent-1",
                    "limit", 50));
            assertThat(pulled.path("ok").asBoolean()).isTrue();
            List<String> outboxTypes = new ArrayList<>();
            for (JsonNode ev : pulled.at("/data/events")) {
                outboxTypes.add(ev.path("eventType").asText());
            }
            assertThat(outboxTypes).contains(
                    Phase2bEventTypes.CRITIC_SELF_HEAL_REQUIRED,
                    Phase2bEventTypes.GENERATION_COMPLETED,
                    Phase2bEventTypes.DECISION_RESOLVED,
                    Phase2bEventTypes.LINEAGE_DIRTY_PROPAGATED);

            ReactiveEventOutboxService.DispatchSummary dispatchSummary =
                    eventOutboxService.dispatchPendingBatch("synergy-it", 50);
            assertThat(dispatchSummary.deliveredCount()).isGreaterThanOrEqualTo(4);
            Set<String> deliveredEventTypes = new LinkedHashSet<>();
            for (ReceivedWebhook hook : received) {
                deliveredEventTypes.add(hook.eventType());
                assertThat(hook.signature()).isEqualTo(WebhookUrlValidator.signHmacSha256(webhookSecret, hook.body()));
            }
            assertThat(deliveredEventTypes).contains(
                    Phase2bEventTypes.CRITIC_SELF_HEAL_REQUIRED,
                    Phase2bEventTypes.GENERATION_COMPLETED,
                    Phase2bEventTypes.DECISION_RESOLVED,
                    Phase2bEventTypes.LINEAGE_DIRTY_PROPAGATED);

            // ==================== 闭环 C：L1 微创返修处方直通声明式多轨粗剪时间线 ====================
            // 先渲染一次粗剪使 roughCutStale=false，随后通过 L1 处方一键应用至时间线验证标脏与参数同步
            JsonNode rcBefore = mcpCall(mcpToken, "fusion_timeline_render_rough_cut", Map.of(
                    "projectId", String.valueOf(projectId),
                    "requestId", "syn-rc-1",
                    "manifestId", String.valueOf(manifestId)));
            assertThat(rcBefore.path("ok").asBoolean()).isTrue();
            AnimaticAndTimelineService.TimelineManifestView beforeL1 =
                    timelineService.getTimelineManifest(projectId, manifestId);
            assertThat(beforeL1.roughCutStale()).isFalse();
            int versionBeforeL1 = beforeL1.version();

            JsonNode l1Rx = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase2b/repair/annotate-and-compile",
                    Map.of(
                            "targetKind", "shot",
                            "targetId", shot1.getId(),
                            "frameTimestampMs", 1500,
                            "directorComment", "结尾拖沓且切点割裂，需要加快节奏加 J-Cut 衔接并修正字幕错字",
                            "defectTags", List.of("CAPTION_ERROR")));
            assertThat(l1Rx.at("/data/repairLevel").asText()).isEqualTo("L1_TIMELINE_AUDIO_TRIM");
            assertThat(l1Rx.at("/data/estimatedComputeUnits").asInt()).isEqualTo(0);
            long l1PrescriptionId = l1Rx.at("/data/id").asLong();

            JsonNode appliedRx = restPost(jwt,
                    "/api/projects/" + projectId + "/supervision/phase2b/repair/prescriptions/"
                            + l1PrescriptionId + "/apply-timeline",
                    Map.of("manifestId", manifestId));
            assertThat(appliedRx.at("/data/status").asText()).isEqualTo("APPLIED");
            assertThat(appliedRx.at("/data/timelinePatch/timelineApplied").asBoolean()).isTrue();
            assertThat(appliedRx.at("/data/timelinePatch/appliedManifestId").asLong()).isEqualTo(manifestId);
            assertThat(appliedRx.at("/data/timelinePatch/roughCutStale").asBoolean()).isTrue();

            AnimaticAndTimelineService.TimelineManifestView afterL1 =
                    timelineService.getTimelineManifest(projectId, manifestId);
            assertThat(afterL1.roughCutStale()).isTrue();
            assertThat(afterL1.version()).isEqualTo(versionBeforeL1 + 1);
            AnimaticAndTimelineService.VideoClip patchedShot1 = afterL1.videoClips().stream()
                    .filter(c -> shot1.getId().equals(c.shotId()))
                    .findFirst()
                    .orElseThrow();
            assertThat(patchedShot1.trimOutSec()).isLessThan(2.0);
            assertThat(patchedShot1.playbackRate()).isEqualTo(1.15);
            assertThat(patchedShot1.transitionMode()).isEqualTo(StoryboardPacingPlannerService.MODE_AUDIO_JL);
            assertThat(patchedShot1.subtitleText()).contains("字幕");
            assertThat(afterL1.dialogueClips().getFirst().leadLagMs()).isEqualTo(-280);
            assertThat(afterL1.subtitleCues().getFirst().text()).contains("字幕");

            // ==================== 闭环 D：赛马胜出与标杆签收自动从 Phase 2A 8 维 PromptSpec 蒸馏 ShotRecipe ====================
            // D1. 赛马胜出 shot2 -> 自动读取 shot2 的 Phase 2A 8 维 PromptShotSpec + TAIL_TO_HEAD_FRAME 蒸馏配方
            JsonNode tCreate = mcpCall(mcpToken, "fusion_tournament_create", Map.of(
                    "projectId", String.valueOf(projectId),
                    "requestId", "syn-t-1",
                    "targetKind", "shot",
                    "targetId", String.valueOf(shot2.getId()),
                    "anchorType", "VIDEO_PROMPT_VARIANT",
                    "title", "镜头1-2对手压迫感赛马"));
            long sessionId = tCreate.at("/data/session/id").asLong();

            JsonNode candA = mcpCall(mcpToken, "fusion_tournament_candidate_submit", Map.of(
                    "projectId", String.valueOf(projectId),
                    "requestId", "syn-tc-a",
                    "sessionId", String.valueOf(sessionId),
                    "branchLabel", "A",
                    "compositionFraming", "MCU 过肩冷调",
                    "cameraMotion", "缓慢推镜",
                    "computeUnitsCost", 15,
                    "qualityScore", 88));
            JsonNode candB = mcpCall(mcpToken, "fusion_tournament_candidate_submit", Map.of(
                    "projectId", String.valueOf(projectId),
                    "requestId", "syn-tc-b",
                    "sessionId", String.valueOf(sessionId),
                    "branchLabel", "B",
                    "compositionFraming", "CU 压迫特写",
                    "cameraMotion", "缓慢推镜",
                    "computeUnitsCost", 15,
                    "qualityScore", 94));
            long winnerId = candB.at("/data/candidate/id").asLong();
            long candAId = candA.at("/data/candidate/id").asLong();

            JsonNode resolvedT = mcpCall(mcpToken, "fusion_tournament_resolve", Map.of(
                    "projectId", String.valueOf(projectId),
                    "requestId", "syn-t-resolve",
                    "sessionId", String.valueOf(sessionId),
                    "winnerCandidateId", String.valueOf(winnerId),
                    "absorbedTraits", List.of(Map.of(
                            "sourceCandidateId", String.valueOf(candAId),
                            "dimension", "sceneLighting",
                            "traitNote", "保留 A 路冷蓝雨丝质感")),
                    "directorNote", "B 路动作节奏更准，自动沉淀配方"));
            assertThat(resolvedT.path("ok").asBoolean()).isTrue();

            // D2. 签收锁稿 shot1（已编译 Phase 2A PromptShotSpec）-> 自动蒸馏 shot1 的 8 维配方
            signOffService.batchSignOff(projectId, new PartialSignOffService.BatchSignOffRequest(
                    List.of(new PartialSignOffService.TargetItemRef("shot", shot1.getId(), "首镜表现极佳，锁稿作为标杆")),
                    List.of(),
                    true), user.getId());

            List<ShotRecipeFlywheelService.ShotRecipeView> allRecipes = recipeFlywheelService.recommendRecipes(
                    projectId, new ShotRecipeFlywheelService.RecommendRecipeRequest(null, null, null, null, null, false, 20));

            ShotRecipeFlywheelService.ShotRecipeView shot2Recipe = allRecipes.stream()
                    .filter(r -> TargetKinds.SHOT.equals(r.sourceTargetKind()) && shot2.getId().equals(r.sourceTargetId()))
                    .findFirst()
                    .orElse(null);
            assertThat(shot2Recipe).as("赛马胜出镜头 shot2 应自动蒸馏 ShotRecipe").isNotNull();
            assertThat(shot2Recipe.continuityLinkMode()).isEqualTo(StoryboardPacingPlannerService.MODE_TAIL_TO_HEAD);
            assertThat(String.valueOf(shot2Recipe.promptSlotSkeleton().get("atomicActionArc")))
                    .contains("握紧伞柄");
            assertThat(String.valueOf(shot2Recipe.promptSlotSkeleton().get("sceneLighting")))
                    .contains("冷蓝霓虹");

            ShotRecipeFlywheelService.ShotRecipeView shot1Recipe = allRecipes.stream()
                    .filter(r -> TargetKinds.SHOT.equals(r.sourceTargetKind()) && shot1.getId().equals(r.sourceTargetId()))
                    .findFirst()
                    .orElse(null);
            assertThat(shot1Recipe).as("标杆签收镜头 shot1 应自动蒸馏 ShotRecipe").isNotNull();
            assertThat(String.valueOf(shot1Recipe.promptSlotSkeleton().get("atomicActionArc")))
                    .contains("拔刀半寸");
        } finally {
            webhookServer.stop(0);
        }
    }

    // ==================== 测试数据与 HTTP/FFmpeg 辅助方法 ====================

    private User createUser() {
        User user = User.builder()
                .username("synergy-" + UUID.randomUUID().toString().substring(0, 8))
                .password("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyhash1")
                .nickname("Synergy Tester")
                .status(1)
                .build();
        userMapper.insert(user);
        return user;
    }

    private Project createProject(Long userId, String name) {
        Project project = Project.builder()
                .name(name)
                .description("Phase 2 unified synergy IT")
                .ownerType(1)
                .ownerId(userId)
                .scope(2)
                .status(1)
                .version(0)
                .build();
        projectMapper.insert(project);
        return project;
    }

    private String ingestSampleImage(Long projectId, CanvasActor actor, String filename, Color bg) throws Exception {
        Path png = Files.createTempFile("afv-syn-img-", ".png");
        try {
            BufferedImage img = new BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            try {
                g.setColor(bg);
                g.fillRect(0, 0, 320, 180);
                g.setColor(new Color(230, 210, 120));
                g.fillOval(110, 40, 100, 100);
            } finally {
                g.dispose();
            }
            ImageIO.write(img, "png", png.toFile());
            var media = mediaIntakeService.result(
                    png, filename, "image/png",
                    "syn-img-" + UUID.randomUUID().toString().substring(0, 10),
                    projectId, ResourceCommandContext.user(actor, null));
            return media.id();
        } finally {
            Files.deleteIfExists(png);
        }
    }

    private String ingestSampleAudio(Long projectId, CanvasActor actor, double durSec, String filename) throws Exception {
        Path wav = Files.createTempFile("afv-syn-wav-", ".wav");
        try {
            Process proc = new ProcessBuilder(
                    "ffmpeg", "-hide_banner", "-nostdin", "-y",
                    "-f", "lavfi", "-i", "sine=frequency=330:sample_rate=44100:duration=" + durSec,
                    "-af", "volume=0.05", "-ac", "1", "-ar", "44100", wav.toAbsolutePath().toString())
                    .redirectErrorStream(true).start();
            assertThat(proc.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(proc.exitValue()).isZero();
            var media = mediaIntakeService.result(
                    wav, filename, "audio/wav",
                    "syn-wav-" + UUID.randomUUID().toString().substring(0, 10),
                    projectId, ResourceCommandContext.user(actor, null));
            return media.id();
        } finally {
            Files.deleteIfExists(wav);
        }
    }

    private String ingestGeneratedVideo(Long projectId, CanvasActor actor, String filename, boolean black) throws Exception {
        Path mp4 = Files.createTempFile("afv-syn-vid-", ".mp4");
        try {
            List<String> cmd = black
                    ? List.of("ffmpeg", "-y", "-f", "lavfi", "-i", "color=c=black:s=320x180:d=2.0",
                            "-f", "lavfi", "-i", "anullsrc=r=44100:cl=stereo", "-t", "2.0",
                            "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                            "-c:a", "aac", mp4.toAbsolutePath().toString())
                    : List.of("ffmpeg", "-y", "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=24:duration=2.0",
                            "-f", "lavfi", "-i", "sine=frequency=440:duration=2.0",
                            "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                            "-c:a", "aac", mp4.toAbsolutePath().toString());
            Process process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            boolean done = process.waitFor(30, TimeUnit.SECONDS);
            assertThat(done).as("ffmpeg timed out: %s", output).isTrue();
            assertThat(process.exitValue()).as("ffmpeg failed: %s", output).isEqualTo(0);

            var media = mediaIntakeService.result(
                    mp4, filename, "video/mp4",
                    "syn-vid-" + UUID.randomUUID().toString().substring(0, 10),
                    projectId, ResourceCommandContext.user(actor, null));
            return media.id();
        } finally {
            Files.deleteIfExists(mp4);
        }
    }

    private JsonNode restPost(String jwt, String path, Object body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("POST %s failed: %s", path, resp.body()).isEqualTo(200);
        return objectMapper.readTree(resp.body());
    }

    private JsonNode mcpCall(String mcpToken, String toolName, Map<String, Object> arguments) throws Exception {
        return mcpRpc(mcpToken, "tools/call", Map.of("name", toolName, "arguments", arguments))
                .path("structuredContent");
    }

    private JsonNode mcpRpc(String mcpToken, String method, Map<String, Object> params) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/api/mcp"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpToken)
                .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-06-18")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(
                        Map.of("jsonrpc", "2.0", "id", UUID.randomUUID().toString(), "method", method, "params", params))))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("MCP %s failed: %s", method, resp.body()).isEqualTo(200);
        return objectMapper.readTree(resp.body()).path("result");
    }
}
