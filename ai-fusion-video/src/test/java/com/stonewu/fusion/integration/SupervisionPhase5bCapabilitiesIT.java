package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.dto.supervision.phase5b.Phase5b.Category;
import com.stonewu.fusion.dto.supervision.phase5b.Phase5b.Fork;
import com.stonewu.fusion.dto.supervision.phase5b.Phase5b.Promote;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VoiceCastBindingEntity;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ShotRecipeEntity;
import com.stonewu.fusion.entity.supervision.phase3a.PerformanceDialogueTrackEntity;
import com.stonewu.fusion.entity.supervision.phase4a.MangaFxLayerSpecEntity;
import com.stonewu.fusion.entity.supervision.phase4a.SceneAcousticRigEntity;
import com.stonewu.fusion.entity.supervision.phase4a.ShotReferencePackEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VisualAnchorMatrixEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VocalActingScoreEntity;
import com.stonewu.fusion.entity.supervision.phase4b.DeadEndMemoryEntity;
import com.stonewu.fusion.entity.supervision.phase4b.GoldenDriftAuditEntity;
import com.stonewu.fusion.entity.supervision.phase4b.WorldStateSnapshotEntity;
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
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
import com.stonewu.fusion.service.supervision.phase5b.StudioIpVaultAndCanonHandoverService;
import org.flywaydb.core.Flyway;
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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SupervisionPhase5bCapabilitiesIT {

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

    private record Fixture(long project, long episode, long scene, long board) {
        String url(String path) {
            return "/api/projects/" + project + "/supervision/phase5b/" + path;
        }
    }

    private User user() {
        var user = User.builder().username("p5b_" + UUID.randomUUID().toString().substring(0, 10))
                .password(UUID.randomUUID().toString()).nickname("导演").status(1).build();
        userMapper.insert(user);
        return user;
    }

    private Fixture fixture(User owner, int number) {
        var project = Project.builder().name("第 " + number + " 集").ownerType(1).ownerId(owner.getId()).scope(2).build();
        projectMapper.insert(project);
        var board = Storyboard.builder().projectId(project.getId()).ownerType(1).ownerId(owner.getId())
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

    private StoryboardItem shot(Fixture f, int i, String media) {
        var row = StoryboardItem.builder().storyboardId(f.board()).storyboardEpisodeId(f.episode())
                .storyboardSceneId(f.scene()).shotNumber("S1-" + i).content("入山").sortOrder(i)
                .duration(BigDecimal.valueOf(3)).videoUrl(MediaReference.of(media)).version(0).build();
        storyboardItemMapper.insert(row);
        return row;
    }

    private String jwt(User user) {
        return tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();
    }

    private void lock(Fixture f, String kind, long id, User owner) {
        governanceService.transition(f.project(), kind, id, null, TargetGovernanceState.LOCKED,
                owner.getId(), "导演确认", null, true);
    }

    private long countEvents(long project, String event) {
        return eventOutboxMapper.selectCount(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, project).eq(EventOutboxEntity::getEventType, event));
    }

    @Test
    void realMediaAndDirectorDecisionsUseMeasuredTimeAndNeverSpend() throws Exception {
        flyway.validate();
        assertThat(Arrays.stream(flyway.info().applied()).map(m -> m.getVersion().toString()))
                .contains("1.1.4.4.16");
        User owner = user();
        User editor = user();
        var actor = new CanvasActor(owner.getId(), null);
        Fixture f = fixture(owner, 1);
        projectMemberMapper.insert(ProjectMember.builder().projectId(f.project()).userId(editor.getId()).role(3).build());
        var path = tempDir.resolve("moving.mp4");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "testsrc2=s=480x270:r=25:d=3",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=3", "-c:v", "libx264",
                "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", path.toString()), 60);
        String media = intake(path, "moving.mp4", "video/mp4", "triage-source", f.project(), actor);
        var green = shot(f, 1, media);
        var amber = shot(f, 2, media);
        // 未完成口型核验的真实初始形态，不能用 0–0 作为红灯时间窗。
        dialogue.insert(PerformanceDialogueTrackEntity.builder().projectId(f.project()).shotId(amber.getId())
                .deliveryMode("ON_SCREEN_LIPSYNC").lipsyncVideoMediaId(media).speechStartMs(0).speechEndMs(0)
                .gatePassed(0).build());
        var red = shot(f, 3, media);
        var mask = shot(f, 4, media);
        var prop = Asset.builder().projectId(f.project()).ownerType(1).ownerId(owner.getId())
                .userId(owner.getId()).type("prop").name("剑").build();
        assetMapper.insert(prop);
        Path image = tempDir.resolve("sword.png");
        writePng(image, 180, 240, Color.BLUE);
        String propId = intake(image, "sword.png", "image/png", "triage-prop", f.project(), actor);
        anchors.insert(VisualAnchorMatrixEntity.builder().projectId(f.project()).targetKind("PROP")
                .targetId(prop.getId()).propDetailMediaId(propId).completenessScore(100).gatePassed(1).build());
        packs.insert(ShotReferencePackEntity.builder().projectId(f.project()).shotId(green.getId())
                .readinessPassed(1).selectedSlotBindingsJson(mapper.writeValueAsString(List.of(Map.of(
                        "targetKind", "PROP", "targetId", prop.getId(), "mediaId", propId, "slotKind", "PROP_DETAIL")))).build());
        assertThat(precheck.runPrecheck(new MediaPrecheckService.PrecheckRequest(f.project(), TargetKinds.SHOT,
                green.getId(), media, null, 3.0, null, null, true, owner.getId()), actor).passed()).isTrue();
        for (var item : List.of(green, red, mask)) {
            boolean pass = item == green;
            critics.insert(VlmCriticReportEntity.builder().projectId(f.project()).targetKind(TargetKinds.SHOT)
                    .targetId(item.getId()).mediaResourceId(media).providerMode("LOCAL_DETERMINISTIC")
                    .overallScore(pass ? 98 : 30).verdict(pass ? "PASS" : "SELF_HEAL_REQUIRED")
                    .defectFramesJson(pass ? "[]" : mapper.writeValueAsString(List.of(Map.of(
                            "timestampSec", item == red ? 2.85 : 1.2, "code", "IDENTITY_BLEED")))).build());
        }
        var before = ledger.selectCount(null);
        var result = restPost(jwt(owner), f.url("attention-triage/build"), Map.of("episodeId", f.episode())).path("data");
        var strip = mediaHelper.copyManagedMediaToTemp(f.project(), result.path("greenContactStripMediaId").asText(),
                actor, "strip-", ".png");
        var reel = mediaHelper.copyManagedMediaToTemp(f.project(), result.path("amberHighlightReelMediaId").asText(),
                actor, "reel-", ".mp4");
        try {
            var png = ImageIO.read(strip.toFile());
            assertThat(png.getWidth()).isEqualTo(960);
            assertThat(png.getHeight()).isEqualTo(212);
            int[] head = png.getRGB(0, 0, 320, 180, null, 0, 320);
            int[] mid = png.getRGB(320, 0, 320, 180, null, 0, 320);
            int[] tail = png.getRGB(640, 0, 320, 180, null, 0, 320);
            assertThat(Arrays.equals(head, mid) || Arrays.equals(mid, tail) || Arrays.equals(head, tail)).isFalse();
            for (int column = 0; column < 3; column++) {
                assertThat(Arrays.stream(png.getRGB(column * 320, 180, 320, 32, null, 0, 320))
                        .filter(pixel -> pixel == Color.WHITE.getRGB()).count()).isGreaterThan(25);
            }
            var probe = mediaHelper.probeFile(reel);
            assertThat(probe.hasVideo() && probe.hasAudio()).isTrue();
            assertThat(probe.durationSec()).isBetween(1.95, 2.1);
            assertThat(result.path("amberReelDurationMs").asInt()).isBetween(1950, 90000);
        } finally {
            mediaHelper.deleteQuietly(strip);
            mediaHelper.deleteQuietly(reel);
        }
        assertThat(result.path("previews")).hasSize(2);
        JsonNode first = result.at("/previews/0");
        assertThat(first.path("paidCreditCost").decimalValue()).isEqualByComparingTo("0");
        assertThat(first.path("zeroCostStrategy").asText()).isEqualTo("L1_TAIL_TRIM");
        var clip = mediaHelper.copyManagedMediaToTemp(f.project(), first.path("previewMediaId").asText(), actor, "red-", ".mp4");
        try {
            assertThat(mediaHelper.probeFile(clip).durationSec()).isBetween(2.6, 2.8);
        } finally {
            mediaHelper.deleteQuietly(clip);
        }
        var decision = Map.of("episodeId", f.episode(), "revision", result.path("revision").asText(),
                "decision", "SIGN_OFF_GREEN", "humanAction", true);
        var refused = rawPost(jwt(owner), f.url("attention-triage/decide"), Map.of("episodeId", f.episode(),
                "revision", result.path("revision").asText(), "decision", "SIGN_OFF_GREEN", "humanAction", false));
        assertThat(refused.statusCode()).isEqualTo(403);
        assertThat(refused.body()).contains("HUMAN_APPROVAL_REQUIRED");
        var denied = rawPost(jwt(editor), f.url("attention-triage/decide"), decision);
        assertThat(denied.statusCode()).isEqualTo(403);
        assertThat(denied.body()).contains("HUMAN_APPROVAL_REQUIRED");
        var token = mcpCredentials.issue(String.valueOf(f.project()), actor, "triage", McpProjectCredentials.READ_WRITE, 3600).token();
        var rpc = callMcpRpc(token, "tools/call", Map.of("name", "fusion_attention_triage_decide",
                "arguments", Map.of("projectId", String.valueOf(f.project()), "episodeId", String.valueOf(f.episode()),
                        "decision", "SIGN_OFF_GREEN", "revision", result.path("revision").asText(),
                        "humanAction", true, "requestId", "triage-protect-1")));
        assertThat(rpc.toString()).contains("HUMAN_APPROVAL_REQUIRED");
        restPost(jwt(owner), f.url("attention-triage/decide"), decision);
        assertThat(storyboardItemMapper.selectById(green.getId()).getVideoLocked()).isTrue();
        assertThat(rawPost(jwt(owner), f.url("attention-triage/decide"), decision).statusCode()).isEqualTo(409);
        String redline = f.url("canvas-redline/to-prescription");
        long preview = first.path("id").asLong();
        assertThat(rawPost(jwt(owner), redline, Map.of("episodeId", f.episode(), "previewId", preview,
                "frameTimeMs", 2500, "defect", "IDENTITY_BLEED", "box", List.of(.8, .1, .3, .2))).statusCode()).isEqualTo(400);
        var invalid = rawPost(jwt(owner), redline, Map.of("episodeId", f.episode(), "previewId", preview,
                "frameTimeMs", 0.5, "defect", "IDENTITY_BLEED", "box", List.of(.1, .2, .3, .4)));
        assertThat(invalid.statusCode()).isEqualTo(400);
        assertThat(invalid.body()).contains("BAD_REQUEST");
        var repaired = restPost(jwt(owner), redline, Map.of("episodeId", f.episode(), "previewId", preview,
                "frameTimeMs", 2500, "defect", "IDENTITY_BLEED", "box", List.of(.1, .1, .3, .2))).path("data");
        var annotation = annotations.selectById(repaired.path("linkedAnnotationId").asLong());
        assertThat(annotation.getRegionWidth()).isEqualByComparingTo("0.3000");
        assertThat(annotation.getFrameTimestampMs()).isEqualTo(2500);
        var plan = surgeryPlanMapper.selectById(repaired.path("compiledL15PlanId").asLong());
        assertThat(mapper.readTree(plan.getKeepRangesJson()).at("/0/endMs").asLong()).isEqualTo(2500);
        assertThat(mapper.readTree(plan.getDefectRangesJson()).at("/0/startMs").asLong()).isEqualTo(2500);
        restPost(jwt(owner), f.url("attention-triage/decide"), Map.of("episodeId", f.episode(), "previewId", preview,
                "revision", result.path("revision").asText(), "decision", "AUTHORIZE_PAID_L15", "humanAction", true));
        long second = result.at("/previews/1/id").asLong();
        var fx = restPost(jwt(owner), redline, Map.of("episodeId", f.episode(), "previewId", second,
                "frameTimeMs", 1050, "defect", "MOMENTUM_REVERSE", "box", List.of(.2, .3, .3, .4))).path("data");
        assertThat(mangaFxMapper.selectById(fx.path("compiledMangaFxId").asLong()).getShotId()).isEqualTo(mask.getId());
        restPost(jwt(owner), f.url("attention-triage/decide"), Map.of("episodeId", f.episode(), "previewId", second,
                "revision", result.path("revision").asText(), "decision", "ADOPT_ZERO_COST_PREVIEW", "humanAction", true));
        assertThat(storyboardItemMapper.selectById(mask.getId()).getVideoUrl())
                .isEqualTo(MediaReference.of(result.at("/previews/1/previewMediaId").asText()));
        assertThat(countEvents(f.project(), "ATTENTION_TRIAGE_DECIDED")).isEqualTo(3);
        assertThat(ledger.selectCount(null)).isEqualTo(before);
    }

    @Test
    void vaultRejectsDraftsAndOtherOwnersEvenForEditorsAndIsolatesClones() throws Exception {
        User owner = user();
        Fixture a = fixture(owner, 7);
        Fixture b = fixture(owner, 1);
        Fixture other = fixture(user(), 1);
        projectMemberMapper.insert(ProjectMember.builder().projectId(other.project()).userId(owner.getId()).role(3).build());
        String token = jwt(owner);
        var actor = new CanvasActor(owner.getId(), null);
        var rig = SceneAcousticRigEntity.builder().projectId(a.project()).sceneId(a.scene()).spacePreset("CAVE")
                .reverbWetRatio(new BigDecimal("0.625")).build();
        acousticRigMapper.insert(rig);
        var promote = Map.of("sourceAssetId", rig.getId(), "assetCategory", "SCENE_ACOUSTIC_RIG",
                "vaultCode", "CAVE_1", "title", "山洞回声", "genreTags", List.of("悬疑"));
        assertThat(rawPost(token, a.url("studio-ip-vault/promote"), promote).statusCode()).isEqualTo(409);
        lock(a, TargetKinds.STORYBOARD_SCENE, a.scene(), owner);
        var item = restPost(token, a.url("studio-ip-vault/promote"), promote).path("data");
        long id = item.path("id").asLong();
        var payload = vault.selectById(id).getCanonicalPayloadJson();
        assertThat(studio.overview(b.project(), null, actor).vault()).hasSize(1);
        assertThat(studio.overview(other.project(), null, actor).vault()).isEmpty();
        var forbidden = rawPost(token, other.url("studio-ip-vault/fork"), Map.of("vaultItemId", id, "targetId", other.scene()));
        assertThat(forbidden.statusCode()).isEqualTo(403);
        assertThat(forbidden.body()).contains("ACCESS_DENIED");
        assertThat(rawPost(token, other.url("studio-ip-vault/promote"), promote).statusCode()).isEqualTo(403);
        var fork = Map.of("vaultItemId", id, "targetId", b.scene());
        var audit = restPost(token, b.url("studio-ip-vault/fork"), fork).path("data");
        assertThat(audit.path("lineageKind").asText()).isEqualTo("VAULT_ASSET_FORK");
        long cloneId = mapper.readTree(audit.path("inheritedManifestJson").asText()).at("/created/sceneAcousticRigId").asLong();
        var copy = acousticRigMapper.selectById(cloneId);
        assertThat(copy.getId()).isNotEqualTo(rig.getId());
        assertThat(copy.getProjectId()).isEqualTo(b.project());
        assertThat(copy.getReverbWetRatio()).isEqualByComparingTo("0.625");
        copy.setReverbWetRatio(BigDecimal.ZERO);
        acousticRigMapper.updateById(copy);
        assertThat(acousticRigMapper.selectById(rig.getId()).getReverbWetRatio()).isEqualByComparingTo("0.625");
        assertThat(rawPost(token, b.url("studio-ip-vault/fork"), fork).statusCode()).isEqualTo(409);
        assertThat(vault.selectById(id).getCanonicalPayloadJson()).isEqualTo(payload);
        assertThat(vault.selectById(id).getForkCount()).isEqualTo(1);
        assertThat(studio.overview(b.project(), null, actor).lineage()).hasSize(1);
        String readOnly = mcpCredentials.issue(String.valueOf(b.project()), actor, "overview", McpProjectCredentials.READ, 3600).token();
        long before = lineage.selectCount(null);
        long receipts = requests.selectCount(null);
        long governanceCount = governance.selectCount(null);
        var read = callMcpRpc(readOnly, "tools/call", Map.of("name", "fusion_phase5b_overview_get",
                "arguments", Map.of("projectId", String.valueOf(b.project()))));
        assertThat(read.toString()).contains("CAVE_1").doesNotContain("canonicalPayloadJson");
        assertThat(lineage.selectCount(null)).isEqualTo(before);
        assertThat(requests.selectCount(null)).isEqualTo(receipts);
        assertThat(governance.selectCount(null)).isEqualTo(governanceCount);
    }

    @Test
    void canonRollbackThenLockedExitBecomesIndependentEntryWithBaselineAndBlacklist() throws Exception {
        User owner = user();
        Fixture a = fixture(owner, 12);
        Fixture b = fixture(owner, 1);
        Fixture other = fixture(user(), 1);
        projectMemberMapper.insert(ProjectMember.builder().projectId(other.project()).userId(owner.getId()).role(3).build());
        String token = jwt(owner);
        var actor = new CanvasActor(owner.getId(), null);
        var character = Asset.builder().projectId(a.project()).ownerType(1).ownerId(owner.getId())
                .userId(owner.getId()).type("character").name("阿雨").build();
        assetMapper.insert(character);
        var variant = BibleCharacterVariantEntity.builder().projectId(a.project()).characterAssetId(character.getId())
                .variantCode("BATTLE").variantName("战损").appearanceTraits("左臂绷带").build();
        variantMapper.insert(variant);
        String key = "ASSET:" + character.getId();
        workbenchService.applyWorldStateDelta(a.project(), new AgentWorkbenchAndWorldContinuityService.WorldStateDeltaRequest(
                12, key, "RIDGE", variant.getId(), "HEALTHY", List.of("钥匙"), "雨夜",
                variant.getId(), "INJURED", List.of("剑"), List.of(), "CAVE", Map.of("宿敌", 3), "黎明", true), owner.getId(), true);
        memories.insert(DeadEndMemoryEntity.builder().projectId(a.project()).scopeTargetKey(key).stageCode("VIDEO_PROMPT")
                .signatureHash("wrong-shirt").failedMutationSummary("服色错误").rejectionCode("COLOR")
                .avoidanceDirective("保持青衣").build());
        Path image = tempDir.resolve("base.png");
        writePng(image, 120, 160, Color.RED);
        String base = intake(image, "base.png", "image/png", "golden-baseline", a.project(), actor);
        golden.insert(GoldenDriftAuditEntity.builder().projectId(a.project()).episodeNo(12).baselineEpisodeNo(1)
                .diagnosisJson(mapper.writeValueAsString(Map.of("baselineMediaId", base))).build());
        var request = Map.of("sourceProjectId", a.project(), "sourceFinalEpisodeId", a.episode(),
                "targetEntryEpisodeId", b.episode());
        var foreign = rawPost(token, other.url("season-canon/handover"), request);
        assertThat(foreign.statusCode()).isEqualTo(403);
        assertThat(foreign.body()).contains("ACCESS_DENIED");
        String path = b.url("season-canon/handover");
        assertThat(rawPost(token, path, request).statusCode()).isEqualTo(409);
        lock(a, TargetKinds.STORYBOARD_EPISODE, a.episode(), owner);
        // 在状态、角色落库后触发唯一键冲突，验证整个交接事务回滚。
        var existing = GoldenDriftAuditEntity.builder().projectId(b.project()).episodeNo(1).baselineEpisodeNo(1).build();
        golden.insert(existing);
        assertThat(rawPost(token, path, request).statusCode()).isEqualTo(409);
        assertThat(workbenchService.listWorldStateSnapshots(b.project(), 1)).isEmpty();
        assertThat(variantMapper.selectCount(Wrappers.<BibleCharacterVariantEntity>lambdaQuery()
                .eq(BibleCharacterVariantEntity::getProjectId, b.project()))).isZero();
        assertThat(countEvents(b.project(), "SEASON_CANON_HANDOVER_COMPLETED")).isZero();
        assertThat(studio.overview(b.project(), null, actor).lineage()).isEmpty();
        golden.deleteById(existing.getId());
        var audit = restPost(token, path, request).path("data");
        assertThat(audit.path("lineageKind").asText()).isEqualTo("SEASON_CANON_HANDOVER");
        var entry = states.selectOne(Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                .eq(WorldStateSnapshotEntity::getProjectId, b.project()));
        assertThat(entry.getBoundaryType()).isEqualTo("ENTRY");
        assertThat(entry.getEpisodeNo()).isEqualTo(1);
        assertThat(entry.getEntityKey()).isNotEqualTo(key);
        assertThat(entry.getActiveVariantId()).isNotEqualTo(variant.getId());
        assertThat(variantMapper.selectById(entry.getActiveVariantId()).getAppearanceTraits()).isEqualTo("左臂绷带");
        assertThat(entry.getInjuryStateTag()).isEqualTo("INJURED");
        assertThat(entry.getPropInventoryJson()).contains("剑", "钥匙");
        assertThat(entry.getRelationshipTensionJson()).contains("宿敌", "3");
        assertThat(entry.getLocationSceneCode()).isEqualTo("CAVE");
        assertThat(entry.getLocked()).isEqualTo(1);
        var baseline = mapper.readTree(golden.selectOne(Wrappers.<GoldenDriftAuditEntity>lambdaQuery()
                .eq(GoldenDriftAuditEntity::getProjectId, b.project())).getDiagnosisJson());
        assertThat(baseline.at("/baselineHistogram/0/15").asDouble()).isEqualTo(1);
        assertThat(mediaHelper.normalizeAndVerifyProjectMedia(b.project(), baseline.path("baselineMediaId").asText()))
                .isNotEqualTo(base);
        assertThat(workbenchService.listDeadEndMemories(b.project(), entry.getEntityKey(), "VIDEO_PROMPT", true)).hasSize(1);
        assertThat(rawPost(token, path, request).statusCode()).isEqualTo(409);
        assertThat(countEvents(b.project(), "SEASON_CANON_HANDOVER_COMPLETED")).isEqualTo(1);
    }

    @Test
    void concurrentOppositeForksSerializeSharedSourcesAndCountEveryClone() throws Exception {
        var owner = user();
        var actor = new CanvasActor(owner.getId(), null);
        var a = fixture(owner, 1);
        var b = fixture(owner, 1);
        long left = promoteRig(a, owner);
        long right = promoteRig(b, owner);
        var gate = new CountDownLatch(1);
        var tasks = new ArrayList<Future<Long>>();
        try (var pool = Executors.newFixedThreadPool(4)) {
            for (int i = 0; i < 4; i++) {
                var destination = i % 2 == 0 ? b : a;
                var scene = StoryboardScene.builder().storyboardId(destination.board()).episodeId(destination.episode())
                        .sceneHeading("新场景").sceneNumber("F" + i).version(0).build();
                storyboardSceneMapper.insert(scene);
                var request = new Fork(i % 2 == 0 ? left : right, scene.getId(), null);
                tasks.add(pool.submit(() -> {
                    gate.await();
                    return studio.forkVaultItemToProject(destination.project(), request, actor).getId();
                }));
            }
            gate.countDown();
            var ids = new HashSet<Long>();
            for (var task : tasks) {
                ids.add(task.get(20, TimeUnit.SECONDS));
            }
            assertThat(ids).hasSize(4);
        }
        assertThat(vault.selectById(left).getForkCount()).isEqualTo(2);
        assertThat(vault.selectById(right).getForkCount()).isEqualTo(2);
    }

    private long promoteRig(Fixture f, User owner) {
        var rig = SceneAcousticRigEntity.builder().projectId(f.project()).sceneId(f.scene()).spacePreset("DRY_STUDIO").build();
        acousticRigMapper.insert(rig);
        lock(f, TargetKinds.STORYBOARD_SCENE, f.scene(), owner);
        return studio.promote(f.project(), new Promote(Category.SCENE_ACOUSTIC_RIG, rig.getId(),
                "rig-" + f.project(), "录音棚", List.of()), new CanvasActor(owner.getId(), null)).id();
    }

    @Test
    void characterForkRebindsPortraitVoiceAndPerformanceToTargetWithNoSharedMediaReferences() throws Exception {
        var owner = user();
        var actor = new CanvasActor(owner.getId(), null);
        var a = fixture(owner, 1);
        var b = fixture(owner, 1);
        var hero = Asset.builder().projectId(a.project()).ownerType(1).ownerId(owner.getId())
                .userId(owner.getId()).type("character").name("初代").build();
        var next = Asset.builder().projectId(b.project()).ownerType(1).ownerId(owner.getId())
                .userId(owner.getId()).type("character").name("续季").build();
        assetMapper.insert(hero);
        assetMapper.insert(next);
        Path png = tempDir.resolve("portrait.png");
        writePng(png, 190, 230, Color.GREEN);
        String portrait = intake(png, "portrait.png", "image/png", "p5-portrait", a.project(), actor);
        Path wav = tempDir.resolve("voice.wav");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "sine=frequency=520:duration=1", wav.toString()), 30);
        String sample = intake(wav, "voice.wav", "audio/wav", "p5-voice", a.project(), actor);
        var variant = BibleCharacterVariantEntity.builder().projectId(a.project()).characterAssetId(hero.getId())
                .variantCode("FIRST").variantName("初代").appearanceTraits("蓝衣")
                .referenceMediaIdsJson(mapper.writeValueAsString(List.of(portrait))).build();
        variantMapper.insert(variant);
        var look = VisualAnchorMatrixEntity.builder().targetKind("CHARACTER_VARIANT").targetId(variant.getId())
                .projectId(a.project()).gatePassed(1).completenessScore(100).frontMediaId(portrait)
                .side3qMediaId(portrait).backMediaId(portrait).expressionGridMediaId(portrait).build();
        anchors.insert(look);
        casts.insert(VoiceCastBindingEntity.builder().projectId(a.project()).characterAssetId(hero.getId())
                .voiceCode("voice").voiceName("主角").sampleMediaId(sample).build());
        var sourceShot = emptyShot(a);
        var targetShot = emptyShot(b);
        scores.insert(VocalActingScoreEntity.builder().projectId(a.project()).shotId(sourceShot.getId())
                .episodeId(a.episode()).speakerCharacterId(hero.getId()).prosodyGatePassed(1)
                .sourceAudioMediaId(sample).dialogueText("再见").emotionTag("SAD").build());
        lock(a, TargetKinds.ASSET, hero.getId(), owner);
        var item = studio.promote(a.project(), new Promote(Category.CHARACTER_ANCHOR_MATRIX, look.getId(),
                "character", "蓝衣", List.of()), actor);
        var audit = studio.forkVaultItemToProject(b.project(), new Fork(item.id(), next.getId(), targetShot.getId()), actor);
        var created = mapper.readTree(audit.getInheritedManifestJson()).path("created");
        var clone = anchors.selectById(created.path("anchorMatrixId").asLong());
        assertThat(clone.getFrontMediaId()).isNotEqualTo(portrait);
        assertThat(clone.getSide3qMediaId()).isEqualTo(clone.getFrontMediaId());
        assertThat(variantMapper.selectById(clone.getTargetId()).getCharacterAssetId()).isEqualTo(next.getId());
        var copiedCast = casts.selectOne(Wrappers.<VoiceCastBindingEntity>lambdaQuery()
                .eq(VoiceCastBindingEntity::getProjectId, b.project()));
        assertThat(copiedCast.getSampleMediaId()).isNotEqualTo(sample);
        var score = scores.selectOne(Wrappers.<VocalActingScoreEntity>lambdaQuery()
                .eq(VocalActingScoreEntity::getShotId, targetShot.getId()));
        assertThat(score.getSpeakerCharacterId()).isEqualTo(next.getId());
        assertThat(score.getSourceAudioMediaId()).isEqualTo(copiedCast.getSampleMediaId());
        assertThat(score.getEmotionTag()).isEqualTo("SAD");
    }

    @Test
    void projectMcpForkReplaysOnceAndResetsRenderedStateAndRecipeProvenance() throws Exception {
        var owner = user();
        var actor = new CanvasActor(owner.getId(), null);
        var a = fixture(owner, 1);
        var b = fixture(owner, 1);
        var source = emptyShot(a);
        var target = emptyShot(b);
        var fx = MangaFxLayerSpecEntity.builder().projectId(a.project()).shotId(source.getId())
                .panelLayout("TRIPLE_STEP_ZOOM").speedlineStyle("RADIAL_FOCUS")
                .impactFlashFramesJson("[{\"startFrame\":1,\"endFrame\":3,\"invert\":true}]")
                .appliedToTimeline(1).build();
        mangaFxMapper.insert(fx);
        var recipe = ShotRecipeEntity.builder().projectId(a.project()).title("追车")
                .genreStyleTag("悬疑").sceneCategory("外景").framingScale("MS").cameraMotion("推")
                .promptSlotSkeletonJson("{}").sourceTargetKind(TargetKinds.SHOT).sourceTargetId(source.getId()).build();
        recipes.insert(recipe);
        lock(a, TargetKinds.SHOT, source.getId(), owner);
        long preset = studio.promote(a.project(), new Promote(Category.ACTION_MANGA_PRESET, fx.getId(),
                "fx", "动作", List.of()), actor).id();
        String token = mcpCredentials.issue(String.valueOf(b.project()), actor, "fork", McpProjectCredentials.READ_WRITE, 3600).token();
        var payload = Map.of("name", "fusion_studio_ip_vault_fork", "arguments", Map.of(
                "projectId", String.valueOf(b.project()), "vaultItemId", String.valueOf(preset),
                "targetId", target.getId().toString(), "requestId", "phase5b-fx-clone"));
        var initial = callMcpRpc(token, "tools/call", payload);
        assertThat(initial.toString()).contains("VAULT_ASSET_FORK");
        assertThat(callMcpRpc(token, "tools/call", payload).toString()).contains("replayed");
        assertThat(vault.selectById(preset).getForkCount()).isEqualTo(1);
        var copied = mangaFxMapper.selectOne(Wrappers.<MangaFxLayerSpecEntity>lambdaQuery()
                .eq(MangaFxLayerSpecEntity::getShotId, target.getId()));
        assertThat(copied.getPanelLayout()).isEqualTo("TRIPLE_STEP_ZOOM");
        assertThat(copied.getAppliedToTimeline()).isZero();
        long formula = studio.promote(a.project(), new Promote(Category.PROVEN_SHOT_RECIPE, recipe.getId(),
                "drive", "配方", List.of()), actor).id();
        studio.forkVaultItemToProject(b.project(), new Fork(formula, target.getId(), null), actor);
        var copiedRecipe = recipes.selectOne(Wrappers.<ShotRecipeEntity>lambdaQuery()
                .eq(ShotRecipeEntity::getProjectId, b.project()));
        assertThat(copiedRecipe.getSourceTargetId()).isEqualTo(target.getId());
        assertThat(copiedRecipe.getScope()).isEqualTo("PROJECT");
        assertThat(copiedRecipe.getSourceStepId()).isNull();
    }

    private StoryboardItem emptyShot(Fixture f) {
        var row = StoryboardItem.builder().storyboardId(f.board()).storyboardEpisodeId(f.episode())
                .storyboardSceneId(f.scene()).shotNumber("1").content("入场").version(0).build();
        storyboardItemMapper.insert(row);
        return row;
    }

    private String intake(Path file, String name, String mime, String reqKey, Long projectId, CanvasActor actor)
            throws Exception {
        return mediaIntakeService.result(
                file, name, mime, reqKey, projectId, ResourceCommandContext.user(actor, null)).id();
    }

    private void writePng(Path out, int w, int h, Color color) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, w, h);
        g.dispose();
        ImageIO.write(img, "png", out.toFile());
    }

    private JsonNode restPost(String jwt, String path, Object body) throws Exception {
        HttpResponse<String> resp = rawPost(jwt, path, body);
        assertThat(resp.statusCode()).as("POST %s body=%s", path, resp.body()).isEqualTo(200);
        JsonNode root = mapper.readTree(resp.body());
        assertThat(root.path("code").asInt()).as("POST %s body=%s", path, resp.body()).isEqualTo(0);
        return root;
    }

    private HttpResponse<String> rawPost(String jwt, String path, Object body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode callMcpRpc(String token, String method, Map<String, Object> params) throws Exception {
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
