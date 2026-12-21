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
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 五项核心能力端到端集成与运行态验收测试（真实 Spring Boot HTTP + MySQL 8.4 + Flyway V1.1.4.4.8 + Redis + FFmpeg + Fusion MCP）
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SupervisionFiveCapabilitiesIT {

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
    ResourceCommandService resourceCommandService;
    @Autowired
    TargetGovernanceService governanceService;
    @Autowired
    TargetLeaseService leaseService;
    @Autowired
    IdempotencyLedgerService idempotencyLedger;
    @Autowired
    BudgetObservabilityService budgetService;
    @Autowired
    CanvasJson json;
    @Autowired
    ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void endToEndFiveCapabilitiesOverRealRestAndMcp() throws Exception {
        // 0. 准备真实用户、JWT、MCP 写凭证与项目创作数据
        User user = User.builder()
                .username("director_" + UUID.randomUUID().toString().substring(0, 6))
                .password("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyhash1")
                .nickname("总导演")
                .status(1)
                .build();
        userMapper.insert(user);
        CanvasActor actor = new CanvasActor(user.getId(), null);
        String jwt = tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();

        Project project = Project.builder()
                .name("五能力验收短剧")
                .ownerType(1)
                .ownerId(user.getId())
                .scope(2)
                .status(1)
                .version(0)
                .build();
        projectMapper.insert(project);
        Long projectId = project.getId();

        var mcpCred = mcpCredentials.issue(projectId.toString(), actor, "验收写凭证", McpProjectCredentials.READ_WRITE, 3600);
        String mcpToken = mcpCred.token();

        Script script = Script.builder()
                .projectId(projectId)
                .title("总剧本")
                .ownerType(1)
                .ownerId(user.getId())
                .scope(2)
                .version(0)
                .build();
        scriptMapper.insert(script);

        ScriptEpisode sEp = ScriptEpisode.builder()
                .scriptId(script.getId())
                .episodeNumber(1)
                .title("第 1 集")
                .version(0)
                .build();
        scriptEpisodeMapper.insert(sEp);

        Asset heroAsset = Asset.builder()
                .userId(user.getId())
                .projectId(projectId)
                .type("character")
                .name("林舟")
                .ownerType(1)
                .ownerId(user.getId())
                .version(0)
                .build();
        assetMapper.insert(heroAsset);

        AssetItem heroItem = AssetItem.builder()
                .assetId(heroAsset.getId())
                .itemType("front")
                .name("林舟-雨夜风衣")
                .aiPrompt("冷色调雨夜风衣立绘")
                .imageUrl("/media/hero.png")
                .version(0)
                .build();
        assetItemMapper.insert(heroItem);

        ScriptSceneItem scene1 = ScriptSceneItem.builder()
                .scriptId(script.getId())
                .episodeId(sEp.getId())
                .sceneNumber("1-1")
                .sceneHeading("外景 旧书店 雨夜")
                .characterAssetIds(json.write(List.of(heroAsset.getId())))
                .version(0)
                .build();
        scriptSceneMapper.insert(scene1);

        ScriptSceneItem scene2Missing = ScriptSceneItem.builder()
                .scriptId(script.getId())
                .episodeId(sEp.getId())
                .sceneNumber("1-2")
                .sceneHeading("内景 阁楼 深夜")
                .sceneAssetId(999999L) // 故意制造悬空引用
                .version(0)
                .build();
        scriptSceneMapper.insert(scene2Missing);

        Storyboard board = Storyboard.builder()
                .projectId(projectId)
                .scriptId(script.getId())
                .title("总分镜")
                .ownerType(1)
                .ownerId(user.getId())
                .version(0)
                .build();
        storyboardMapper.insert(board);

        StoryboardEpisode bEp = StoryboardEpisode.builder()
                .storyboardId(board.getId())
                .scriptEpisodeId(sEp.getId())
                .episodeNumber(1)
                .title("第 1 集分镜")
                .version(0)
                .build();
        storyboardEpisodeMapper.insert(bEp);

        StoryboardScene bScene1 = StoryboardScene.builder()
                .storyboardId(board.getId())
                .episodeId(bEp.getId())
                .sceneNumber("1-1")
                .sceneHeading("外景 旧书店 雨夜")
                .version(0)
                .build();
        storyboardSceneMapper.insert(bScene1);

        // 镜头 1（不依赖 heroItem，后续验证血缘标脏绝不误伤）
        StoryboardItem shot1Independent = StoryboardItem.builder()
                .storyboardId(board.getId())
                .storyboardEpisodeId(bEp.getId())
                .storyboardSceneId(bScene1.getId())
                .shotNumber("S01")
                .content("雨滴敲打书店玻璃特写")
                .videoPrompt("慢动作雨滴滑落旧书店橱窗")
                .generatedVideoUrl("/media/shot1.mp4")
                .version(0)
                .build();
        storyboardItemMapper.insert(shot1Independent);

        // 镜头 2（重复镜头号 S01 + 依赖 heroItem）
        StoryboardItem shot2Dependent = StoryboardItem.builder()
                .storyboardId(board.getId())
                .storyboardEpisodeId(bEp.getId())
                .storyboardSceneId(bScene1.getId())
                .shotNumber("S01")
                .content("林舟推门进入书店")
                .videoPrompt("林舟身穿雨衣推开木门")
                .characterIds(json.write(List.of(heroItem.getId())))
                .generatedVideoUrl("/media/shot2.mp4")
                .version(0)
                .build();
        storyboardItemMapper.insert(shot2Dependent);

        // 镜头 3（依赖 heroItem，后续用于血缘级联标脏验证）
        StoryboardItem shot3Dependent = StoryboardItem.builder()
                .storyboardId(board.getId())
                .storyboardEpisodeId(bEp.getId())
                .storyboardSceneId(bScene1.getId())
                .shotNumber("S03")
                .content("林舟拿起桌上信封")
                .videoPrompt("中景，林舟伸手拿起旧信封")
                .characterIds(json.write(List.of(heroItem.getId())))
                .generatedVideoUrl("/media/shot3.mp4")
                .version(0)
                .build();
        storyboardItemMapper.insert(shot3Dependent);

        // =========================================================================
        // 能力一：乐观锁、TTL 并发租约、幂等账本、锁稿防覆写与授权放行
        // =========================================================================

        // 1.1 乐观锁版本冲突
        var transOk = mcpCall(mcpToken, "fusion_governance_state_transition", Map.of(
                "projectId", projectId.toString(),
                "requestId", "tr-1",
                "targetKind", "assetItem",
                "targetId", heroItem.getId().toString(),
                "expectedVersion", 0,
                "targetState", "IN_REVIEW"));
        assertThat(transOk.at("/ok").asBoolean()).isTrue();
        assertThat(transOk.at("/data/governance/version").asInt()).isEqualTo(1);

        // 携带过期 expectedVersion=0 必须确定性拒绝 VERSION_CONFLICT
        var versionConflict = mcpCall(mcpToken, "fusion_governance_state_transition", Map.of(
                "projectId", projectId.toString(),
                "requestId", "tr-stale",
                "targetKind", "assetItem",
                "targetId", heroItem.getId().toString(),
                "expectedVersion", 0,
                "targetState", "DRAFT"));
        assertThat(versionConflict.at("/ok").asBoolean()).isFalse();
        assertThat(versionConflict.at("/error/code").asText()).isEqualTo("VERSION_CONFLICT");

        // 1.2 幂等账本：相同 requestId 重放直接返回原回执；参数指纹不同报错 REQUEST_CONFLICT
        var replay = idempotencyLedger.executeIdempotent(projectId, user.getId(), "GEN_TEST", "idem-1",
                Map.of("target", 1), () -> new IdempotencyLedgerService.LedgerResult("run-001", json.object(Map.of("runId", "run-001")), false));
        assertThat(replay.replayed()).isFalse();
        var replay2 = idempotencyLedger.executeIdempotent(projectId, user.getId(), "GEN_TEST", "idem-1",
                Map.of("target", 1), () -> new IdempotencyLedgerService.LedgerResult("run-002", json.object(Map.of("runId", "run-002")), false));
        assertThat(replay2.replayed()).isTrue();
        assertThat(replay2.runId()).isEqualTo("run-001");
        assertThatThrownBy(() -> idempotencyLedger.executeIdempotent(projectId, user.getId(), "GEN_TEST", "idem-1",
                Map.of("target", 999), () -> new IdempotencyLedgerService.LedgerResult("run-003", json.object(Map.of()), false)))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                .isEqualTo("REQUEST_CONFLICT");

        // 1.3 目标级 TTL 租约：worker-A 申请 -> worker-B 冲突拦截（含 ResourceCommandService 写入拦截）-> 续期 -> 释放后放行
        var leaseA = mcpCall(mcpToken, "fusion_governance_lease_acquire", Map.of(
                "projectId", projectId.toString(),
                "requestId", "lease-a-1",
                "holderId", "worker-A",
                "dispatchId", "dispatch-01",
                "ttlSeconds", 120,
                "targets", List.of(Map.of("targetKind", "assetItem", "targetId", heroItem.getId().toString()))));
        assertThat(leaseA.at("/ok").asBoolean()).isTrue();
        String leaseTokenA = leaseA.at("/data/leases/0/leaseToken").asText();

        var leaseConflict = mcpCall(mcpToken, "fusion_governance_lease_acquire", Map.of(
                "projectId", projectId.toString(),
                "requestId", "lease-b-1",
                "holderId", "worker-B",
                "targets", List.of(Map.of("targetKind", "assetItem", "targetId", heroItem.getId().toString()))));
        assertThat(leaseConflict.at("/error/code").asText()).isEqualTo("LEASE_CONFLICT");

        // worker-B 直接通过 ResourceCommandService 写入同一目标被 GovernanceMutationObserver 确定性拦截
        assertThatThrownBy(() -> SupervisionRequestContext.runWith(
                new SupervisionRequestContext.Scope("worker-B", "d-2", null, false),
                () -> resourceCommandService.patch(
                        new ResourcePatchCommand("patch-conflict-1", CanvasValueType.ASSET_ITEM, heroItem.getId(),
                                0, json.object(Map.of("name", "非法覆写")), 0),
                        ResourceCommandContext.user(actor, null))))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                .isEqualTo("LEASE_CONFLICT");

        // 续期并释放租约
        var renewed = mcpCall(mcpToken, "fusion_governance_lease_renew", Map.of(
                "projectId", projectId.toString(),
                "requestId", "lease-a-renew",
                "leaseToken", leaseTokenA,
                "holderId", "worker-A",
                "ttlSeconds", 240));
        assertThat(renewed.at("/ok").asBoolean()).isTrue();

        var released = mcpCall(mcpToken, "fusion_governance_lease_release", Map.of(
                "projectId", projectId.toString(),
                "requestId", "lease-a-release",
                "leaseToken", leaseTokenA,
                "holderId", "worker-A"));
        assertThat(released.at("/ok").asBoolean()).isTrue();

        // =========================================================================
        // 能力二：确定性 4 维 Gate 缺陷检出 + 真实 FFmpeg 媒体多模态预检
        // =========================================================================
        var badGate = mcpCall(mcpToken, "fusion_governance_gate_check", Map.of(
                "projectId", projectId.toString(),
                "requireMediaReady", true));
        assertThat(badGate.at("/ok").asBoolean()).isTrue();
        assertThat(badGate.at("/data/passed").asBoolean()).isFalse();
        assertThat(badGate.at("/data/metrics/missingSceneIds").toString()).contains(scene2Missing.getId().toString());
        assertThat(badGate.at("/data/metrics/danglingReferenceCount").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(badGate.at("/data/metrics/duplicateShotCount").asInt()).isGreaterThanOrEqualTo(1);

        // 修复上述缺陷后再次核验：补齐分镜场次 1-2、清除悬空引用、修正重复镜号 S02
        scene2Missing.setSceneAssetId(heroAsset.getId());
        scriptSceneMapper.updateById(scene2Missing);
        StoryboardScene bScene2 = StoryboardScene.builder()
                .storyboardId(board.getId())
                .episodeId(bEp.getId())
                .sceneNumber("1-2")
                .sceneHeading("内景 阁楼 深夜")
                .version(0)
                .build();
        storyboardSceneMapper.insert(bScene2);
        StoryboardItem shot4Scene2 = StoryboardItem.builder()
                .storyboardId(board.getId())
                .storyboardEpisodeId(bEp.getId())
                .storyboardSceneId(bScene2.getId())
                .shotNumber("S04")
                .content("阁楼台灯下拆信")
                .videoPrompt("暖黄台灯照亮拆信双手")
                .generatedVideoUrl("/media/shot4.mp4")
                .version(0)
                .build();
        storyboardItemMapper.insert(shot4Scene2);
        shot2Dependent.setShotNumber("S02");
        storyboardItemMapper.updateById(shot2Dependent);

        var goodGate = restPost(jwt, "/api/supervision/projects/" + projectId + "/gates/evaluate",
                Map.of("requireMediaReady", true));
        assertThat(goodGate.at("/data/passed").asBoolean()).isTrue();
        assertThat(goodGate.at("/data/metrics/scriptSceneCoveragePct").asDouble()).isEqualTo(100.0);
        assertThat(goodGate.at("/data/metrics/danglingReferenceCount").asInt()).isZero();
        assertThat(goodGate.at("/data/metrics/duplicateShotCount").asInt()).isZero();

        // 2.2 真实 FFmpeg/FFprobe 成片技术预检（合格视频 vs 黑屏静音废片）
        Path okVideo = tempDir.resolve("ok-shot1.mp4");
        runFfmpeg("-f", "lavfi", "-i", "testsrc2=size=320x180:rate=24:duration=2",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=2",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", okVideo.toString());
        var precheckOk = restPost(jwt, "/api/supervision/projects/" + projectId + "/prechecks/run", Map.of(
                "targetKind", "shot",
                "targetId", shot1Independent.getId(),
                "mediaUrl", "/media/shot1.mp4",
                "localFilePath", okVideo.toString(),
                "expectedDurationSec", 2.0,
                "expectAudio", true));
        assertThat(precheckOk.at("/data/passed").asBoolean()).isTrue();
        assertThat(precheckOk.at("/data/governanceState").asText()).isEqualTo("IN_REVIEW");

        Path blackVideo = tempDir.resolve("bad-shot4.mp4");
        runFfmpeg("-f", "lavfi", "-i", "color=c=black:s=320x180:r=24:d=2",
                "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo",
                "-t", "2", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", blackVideo.toString());
        var precheckBad = restPost(jwt, "/api/supervision/projects/" + projectId + "/prechecks/run", Map.of(
                "targetKind", "shot",
                "targetId", shot4Scene2.getId(),
                "mediaUrl", "/media/shot4.mp4",
                "localFilePath", blackVideo.toString(),
                "expectAudio", true));
        assertThat(precheckBad.at("/data/passed").asBoolean()).isFalse();
        assertThat(precheckBad.at("/data/status").asText()).isEqualTo("PRECHECK_FAILED");
        assertThat(precheckBad.at("/data/defectCodes").toString()).contains("BLACK_SCREEN_DETECTED");

        // =========================================================================
        // 能力三：人类决策台锁稿 -> 触发能力一防覆写拦截 -> 人类签发单次覆写授权 -> 放行
        // =========================================================================
        var milestone = mcpCall(mcpToken, "fusion_decision_submit", Map.of(
                "projectId", projectId.toString(),
                "requestId", "dec-asset-lock",
                "decisionType", "MILESTONE_LOCK",
                "category", "ASSET_LOOKDEV",
                "title", "林舟定妆基准图定稿锁稿",
                "targetKind", "assetItem",
                "targetId", heroItem.getId().toString()));
        assertThat(milestone.at("/ok").asBoolean()).isTrue();
        long lockDecisionId = milestone.at("/data/decision/id").asLong();

        // 人类在决策台执行“批准并锁稿”
        var approvedLock = restPost(jwt, "/api/supervision/projects/" + projectId + "/decisions/" + lockDecisionId + "/decide",
                Map.of("action", "APPROVE_AND_LOCK", "note", "风衣质感与眼神光定妆合格，锁稿作为全剧标杆"));
        assertThat(approvedLock.at("/data/status").asText()).isEqualTo("APPROVED_LOCKED");

        // 未携带授权直接修改已锁稿的 heroItem -> 必须拦截 LOCKED_OVERWRITE_FORBIDDEN
        assertThatThrownBy(() -> resourceCommandService.patch(
                new ResourcePatchCommand("overwrite-blocked", CanvasValueType.ASSET_ITEM, heroItem.getId(),
                        0, json.object(Map.of("name", "私自篡改定妆")), 0),
                ResourceCommandContext.user(actor, null)))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                .isEqualTo("LOCKED_OVERWRITE_FORBIDDEN");

        // Agent 发起打破锁稿覆写申请 -> 人类签发单次覆写令牌 -> 携带令牌修改成功
        var overrideReq = mcpCall(mcpToken, "fusion_decision_submit", Map.of(
                "projectId", projectId.toString(),
                "requestId", "dec-override-1",
                "decisionType", "EXCEPTION_ESCALATION",
                "category", "LOCKED_OVERRIDE",
                "title", "申请微调林舟雨夜风衣领口细节",
                "targetKind", "assetItem",
                "targetId", heroItem.getId().toString()));
        long overrideDecisionId = overrideReq.at("/data/decision/id").asLong();

        var overrideGranted = restPost(jwt, "/api/supervision/projects/" + projectId + "/decisions/" + overrideDecisionId + "/decide",
                Map.of("action", "GRANT_OVERRIDE", "grantMode", "SINGLE_USE", "note", "允许单次微调领口"));
        String overrideToken = overrideGranted.at("/data/overrideToken").asText();
        assertThat(overrideToken).startsWith("ovr-");

        // Agent 通过 MCP 查询到已签发的覆写令牌
        var queriedDecision = mcpCall(mcpToken, "fusion_decision_get", Map.of(
                "projectId", projectId.toString(),
                "decisionId", Long.toString(overrideDecisionId)));
        assertThat(queriedDecision.at("/data/decision/overrideToken").asText()).isEqualTo(overrideToken);

        // =========================================================================
        // 能力四：全链路血缘同步、批量局部签收、上游变更级联标脏（不误伤无关已锁镜头）、最小重跑清单
        // =========================================================================
        var syncedLineage = mcpCall(mcpToken, "fusion_lineage_sync", Map.of(
                "projectId", projectId.toString(),
                "requestId", "lin-sync-1"));
        assertThat(syncedLineage.at("/ok").asBoolean()).isTrue();
        assertThat(syncedLineage.at("/data/edgeCount").asInt()).isGreaterThanOrEqualTo(4);

        // 批量局部签收：一键放行并锁稿 shot1（独立）与 shot3（依赖 heroItem）；同时结构化打回 shot2
        var signOff = restPost(jwt, "/api/supervision/projects/" + projectId + "/signoff/batch", Map.of(
                "approvals", List.of(
                        Map.of("targetKind", "shot", "targetId", shot1Independent.getId(), "note", "镜头1合格锁稿"),
                        Map.of("targetKind", "shot", "targetId", shot3Dependent.getId(), "note", "镜头3合格锁稿")),
                "rejections", List.of(
                        Map.of("targetKind", "shot", "targetId", shot2Dependent.getId(),
                                "defectTags", List.of("CHARACTER_COLLAPSE", "LIP_SYNC_MISMATCH"),
                                "timecode", "00:01.2",
                                "note", "角色侧脸崩坏且口型偏慢")),
                "lockApproved", true));
        assertThat(signOff.at("/data/approvedTargets")).hasSize(2);
        assertThat(signOff.at("/data/rejectedTargets")).hasSize(1);

        // 验证修订 Diff 对照视图（打回后立即查看）
        var diff = restGet(jwt, "/api/supervision/projects/" + projectId
                + "/signoff/diff?targetKind=shot&targetId=" + shot2Dependent.getId());
        assertThat(diff.at("/data/revisions")).isNotEmpty();
        assertThat(diff.at("/data/governance/state").asText()).isEqualTo("REJECTED");

        // 携带人类签发的单次覆写令牌修改上游 heroItem -> 自动触发下游血缘级联标脏！
        SupervisionRequestContext.runWith(
                new SupervisionRequestContext.Scope("worker-A", "d-3", overrideToken, false),
                () -> resourceCommandService.patch(
                        new ResourcePatchCommand("patch-with-override", CanvasValueType.ASSET_ITEM, heroItem.getId(),
                                0, json.object(Map.of("name", "林舟-雨夜风衣v2")), 0),
                        ResourceCommandContext.user(actor, null)));

        // 验证：受波及的 shot3 自动变为 DIRTY，而未受波及的已锁镜头 shot1 保持 LOCKED 不受影响！
        var shot3Gov = governanceService.getSnapshot(projectId, TargetKinds.SHOT, shot3Dependent.getId());
        var shot1Gov = governanceService.getSnapshot(projectId, TargetKinds.SHOT, shot1Independent.getId());
        assertThat(shot3Gov.state()).isEqualTo(TargetGovernanceState.DIRTY.name());
        assertThat(shot3Gov.dirtySourceKind()).isEqualTo(TargetKinds.ASSET_ITEM);
        assertThat(shot3Gov.dirtySourceId()).isEqualTo(heroItem.getId());
        assertThat(shot1Gov.state()).isEqualTo(TargetGovernanceState.LOCKED.name());

        // 验证最小重跑清单（含受波及的 shot2/shot3 与预检失败的 shot4，绝不包含已锁的 shot1！）
        var manifest = mcpCall(mcpToken, "fusion_lineage_manifest_get", Map.of("projectId", projectId.toString()));
        assertThat(manifest.at("/ok").asBoolean()).isTrue();
        assertThat(manifest.at("/data/totalRerunTargets").asInt()).isGreaterThanOrEqualTo(2);
        String manifestJson = manifest.toString();
        assertThat(manifestJson).contains(shot3Dependent.getId().toString());
        assertThat(manifestJson).contains(shot4Scene2.getId().toString());
        assertThat(manifestJson).doesNotContain("\"targetId\":" + shot1Independent.getId());

        // =========================================================================
        // 能力五：审美回流记忆读取、工序漏斗大盘、算力超预算硬拦截与提额解锁
        // =========================================================================
        var aestheticCtx = mcpCall(mcpToken, "fusion_aesthetic_context_get", Map.of("projectId", projectId.toString()));
        assertThat(aestheticCtx.at("/ok").asBoolean()).isTrue();
        assertThat(aestheticCtx.at("/data/exemplars")).isNotEmpty();
        assertThat(aestheticCtx.at("/data/avoidanceRules")).isNotEmpty();
        assertThat(aestheticCtx.at("/data/promptConstraintBlock").asText()).contains("CHARACTER_COLLAPSE");

        // 配置严格预算上限为 60 单元，单条视频消耗 50 单元
        restPut(jwt, "/api/supervision/projects/" + projectId + "/budget", Map.of(
                "maxComputeUnits", 60,
                "warningThresholdPct", 80,
                "imageUnitCost", 10,
                "videoUnitCost", 50,
                "hardStopEnabled", true));

        // 第一次消耗 50 单元成功
        budgetService.checkAndConsume(projectId, "STORYBOARD_VIDEO", 1, "run-v1", "req-v1", user.getId());

        // 第二次再请求 1 条视频（50+50 > 60）必须触发 BUDGET_EXCEEDED 硬拦截并自动生成决策台审批单！
        SupervisionException budgetEx = null;
        try {
            budgetService.checkAndConsume(projectId, "STORYBOARD_VIDEO", 1, "run-v2", "req-v2", user.getId());
        } catch (SupervisionException ex) {
            budgetEx = ex;
        }
        assertThat(budgetEx).isNotNull();
        assertThat(budgetEx.getErrorCode()).isEqualTo("BUDGET_EXCEEDED");
        long budgetDecisionId = Long.parseLong(budgetEx.getDetails().get("decisionId").toString());

        // 人类在决策台批准追加 200 算力单元
        var topUp = restPost(jwt, "/api/supervision/projects/" + projectId + "/decisions/" + budgetDecisionId + "/decide",
                Map.of("action", "APPROVE_BUDGET_TOPUP", "approvedBudgetUnits", 200, "note", "批准追加本集补拍算力"));
        assertThat(topUp.at("/data/status").asText()).isEqualTo("BUDGET_APPROVED");

        // 提额后再次发起视频生成扣减放行成功！
        var afterTopUp = budgetService.checkAndConsume(projectId, "STORYBOARD_VIDEO", 1, "run-v2", "req-v2", user.getId());
        assertThat(afterTopUp.consumedUnits()).isEqualTo(100);
        assertThat(afterTopUp.maxComputeUnits()).isEqualTo(260);

        // 查询实时工序漏斗与算力可观测大盘（REST + MCP）
        var funnel = mcpCall(mcpToken, "fusion_observability_funnel_get", Map.of("projectId", projectId.toString()));
        assertThat(funnel.at("/ok").asBoolean()).isTrue();
        assertThat(funnel.at("/data/budget/consumedUnits").asInt()).isEqualTo(100);
        assertThat(funnel.at("/data/budget/videoRuns").asInt()).isEqualTo(2);
        assertThat(funnel.at("/data/topDefects")).isNotEmpty();
    }

    private JsonNode restGet(String jwt, String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .GET()
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).withFailMessage("GET %s failed: %s", path, resp.body()).isEqualTo(200);
        return objectMapper.readTree(resp.body());
    }

    private JsonNode restPost(String jwt, String path, Object body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).withFailMessage("POST %s failed: %s", path, resp.body()).isEqualTo(200);
        return objectMapper.readTree(resp.body());
    }

    private JsonNode restPut(String jwt, String path, Object body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .PUT(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).withFailMessage("PUT %s failed: %s", path, resp.body()).isEqualTo(200);
        return objectMapper.readTree(resp.body());
    }

    private JsonNode mcpCall(String mcpToken, String toolName, Map<String, Object> arguments) throws Exception {
        Map<String, Object> rpc = Map.of(
                "jsonrpc", "2.0",
                "id", UUID.randomUUID().toString(),
                "method", "tools/call",
                "params", Map.of("name", toolName, "arguments", arguments));
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/mcp"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpToken)
                .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-06-18")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(rpc)))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).withFailMessage("MCP %s failed: %s", toolName, resp.body()).isEqualTo(200);
        return objectMapper.readTree(resp.body()).at("/result/structuredContent");
    }

    private void runFfmpeg(String... args) throws Exception {
        String[] cmd = new String[args.length + 4];
        cmd[0] = "ffmpeg";
        cmd[1] = "-v";
        cmd[2] = "error";
        cmd[3] = "-y";
        System.arraycopy(args, 0, cmd, 4, args.length);
        Process process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        int exit = process.waitFor();
        assertThat(exit).withFailMessage("ffmpeg 生成样本失败: " + output).isZero();
    }
}
