package com.stonewu.fusion.integration;

import org.springframework.context.ApplicationContext;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.project.ProjectMemberMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.ComputeLedgerMapper;
import com.stonewu.fusion.mapper.supervision.IdempotencyLedgerMapper;
import com.stonewu.fusion.mapper.supervision.TargetGovernanceMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VoiceCastBindingMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventOutboxMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.RepairPinpointAnnotationMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ShotRecipeMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.PerformanceDialogueTrackMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.MangaFxLayerSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.SceneAcousticRigMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.ShotReferencePackMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.SubShotSurgeryPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.VisualAnchorMatrixMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.VocalActingScoreMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.DeadEndMemoryMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.GoldenDriftAuditMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.WorldStateSnapshotMapper;
import com.stonewu.fusion.mapper.supervision.phase5b.StudioCanonLineageMapper;
import com.stonewu.fusion.mapper.supervision.phase5b.StudioIpVaultItemMapper;
import com.stonewu.fusion.mapper.system.UserMapper;
import com.stonewu.fusion.security.TokenService;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.supervision.MediaPrecheckService;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
import com.stonewu.fusion.service.supervision.phase5b.StudioIpVaultAndCanonHandoverService;
import org.flywaydb.core.Flyway;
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
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
abstract class SupervisionPhase5IntegrationSupport {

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
        properties.add("app.supervision.phase2b.outbox.poll-ms", () -> 3600000);
        properties.add("video.compose.ffmpeg-path", () -> System.getProperty("test.ffmpeg.path", "ffmpeg"));
        properties.add("video.compose.ffprobe-path", () -> System.getProperty("test.ffprobe.path", "ffprobe"));
    }

    @LocalServerPort
    int port;

    @Autowired
    ApplicationContext labelContext;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    UserMapper userMapper;
    @Autowired
    ProjectMapper projectMapper;
    @Autowired
    ProjectMemberMapper projectMemberMapper;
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
    BibleCharacterVariantMapper variantMapper;
    @Autowired
    EventOutboxMapper eventOutboxMapper;
    @Autowired
    SubShotSurgeryPlanMapper surgeryPlanMapper;
    @Autowired
    MangaFxLayerSpecMapper mangaFxMapper;
    @Autowired
    SceneAcousticRigMapper acousticRigMapper;
    @Autowired
    TokenService tokenService;
    @Autowired
    McpProjectCredentials mcpCredentials;
    @Autowired
    MediaIntakeService mediaIntakeService;
    @Autowired
    Phase2aManagedMediaHelper mediaHelper;
    @Autowired
    TargetGovernanceService governanceService;
    @Autowired
    VoiceCastBindingMapper casts;
    @Autowired
    VocalActingScoreMapper scores;
    @Autowired
    AgentWorkbenchAndWorldContinuityService workbenchService;

    private final HttpClient http = HttpClient.newHttpClient();

    @Autowired
    MediaPrecheckService precheck;
    @Autowired
    VlmCriticReportMapper critics;
    @Autowired
    VisualAnchorMatrixMapper anchors;
    @Autowired
    ShotReferencePackMapper packs;
    @Autowired
    RepairPinpointAnnotationMapper annotations;
    @Autowired
    ComputeLedgerMapper ledger;
    @Autowired
    IdempotencyLedgerMapper requests;
    @Autowired
    TargetGovernanceMapper governance;
    @Autowired
    ShotRecipeMapper recipes;
    @Autowired
    PerformanceDialogueTrackMapper dialogue;
    @Autowired
    StudioIpVaultItemMapper vault;
    @Autowired
    StudioCanonLineageMapper lineage;
    @Autowired
    WorldStateSnapshotMapper states;
    @Autowired
    DeadEndMemoryMapper memories;
    @Autowired
    GoldenDriftAuditMapper golden;
    @Autowired
    StudioIpVaultAndCanonHandoverService studio;
    @Autowired
    Flyway flyway;

    record Fixture(long project, long episode, long scene, long board) {
        String url(String path) {
            return "/api/projects/" + project + "/supervision/phase5b/" + path;
        }
    }

    User user() {
        var user = User.builder().username("p5b_" + UUID.randomUUID().toString().substring(0, 10))
                .password(UUID.randomUUID().toString()).nickname("导演").status(1).build();
        userMapper.insert(user);
        return user;
    }

    Fixture fixture(User owner, int number) {
        return fixture(1, owner.getId(), number);
    }

    Fixture fixture(int ownerType, long ownerId, int number) {
        var project = Project.builder().name("第 " + number + " 集")
                .ownerType(ownerType).ownerId(ownerId).scope(2).build();
        projectMapper.insert(project);
        var board = Storyboard.builder().projectId(project.getId()).ownerType(ownerType).ownerId(ownerId)
                .title("分镜").version(0).build();
        storyboardMapper.insert(board);
        var episode = StoryboardEpisode.builder().storyboardId(board.getId()).episodeNumber(number)
                .title("正篇").version(0).build();
        storyboardEpisodeMapper.insert(episode);
        var scene = StoryboardScene.builder().storyboardId(board.getId()).episodeId(episode.getId())
                .sceneNumber("S1").sceneHeading("山门").version(0).build();
        storyboardSceneMapper.insert(scene);
        return new Fixture(project.getId(), episode.getId(), scene.getId(), board.getId());
    }

    StoryboardItem shot(Fixture f, int i, String media) {
        var row = StoryboardItem.builder().storyboardId(f.board()).storyboardEpisodeId(f.episode())
                .storyboardSceneId(f.scene()).shotNumber("S1-" + i).content("入山").sortOrder(i)
                .duration(BigDecimal.valueOf(3)).videoUrl(MediaReference.of(media)).version(0).build();
        storyboardItemMapper.insert(row);
        return row;
    }

    String jwt(User user) {
        return tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();
    }

    void lock(Fixture f, String kind, long id, User owner) {
        governanceService.transition(f.project(), kind, id, null, TargetGovernanceState.LOCKED,
                owner.getId(), "导演确认", null, true);
    }

    long countEvents(long project, String event) {
        return eventOutboxMapper.selectCount(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, project).eq(EventOutboxEntity::getEventType, event));
    }

    StoryboardItem emptyShot(Fixture f) {
        var row = StoryboardItem.builder().storyboardId(f.board()).storyboardEpisodeId(f.episode())
                .storyboardSceneId(f.scene()).shotNumber("1").content("入场").version(0).build();
        storyboardItemMapper.insert(row);
        return row;
    }

    String intake(Path file, String name, String mime, String reqKey, Long projectId, CanvasActor actor)
            throws Exception {
        return mediaIntakeService.result(
                file, name, mime, reqKey, projectId, ResourceCommandContext.user(actor, null)).id();
    }

    void writePng(Path out, int w, int h, Color color) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, w, h);
        g.dispose();
        ImageIO.write(img, "png", out.toFile());
    }

    JsonNode restPost(String jwt, String path, Object body) throws Exception {
        HttpResponse<String> resp = rawPost(jwt, path, body);
        assertThat(resp.statusCode()).as("POST %s body=%s", path, resp.body()).isEqualTo(200);
        JsonNode root = mapper.readTree(resp.body());
        assertThat(root.path("code").asInt()).as("POST %s body=%s", path, resp.body()).isEqualTo(0);
        return root;
    }

    HttpResponse<String> rawPost(String jwt, String path, Object body) throws Exception {
        return rawRequest(jwt, "POST", path, body);
    }

    HttpResponse<String> rawRequest(String jwt, String method, String path, Object body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .method(method, HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    JsonNode callMcpRpc(String token, String method, Map<String, Object> params) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/mcp"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-06-18")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(
                        Map.of("jsonrpc", "2.0", "id", UUID.randomUUID().toString(),
                                "method", method, "params", params))))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("MCP %s body=%s", method, resp.body()).isEqualTo(200);
        JsonNode root = mapper.readTree(resp.body());
        assertThat(root.has("error")).as("MCP error: %s", resp.body()).isFalse();
        return root.path("result");
    }
}
