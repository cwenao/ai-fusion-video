package com.stonewu.fusion.integration;

import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.net.http.HttpRequest;
import java.net.URI;
import java.time.Duration;
import org.awaitility.Awaitility;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.dto.supervision.phase5b.Phase5b.Category;
import com.stonewu.fusion.dto.supervision.phase5b.Phase5b.Fork;
import com.stonewu.fusion.dto.supervision.phase5b.Phase5b.Promote;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VoiceCastBindingEntity;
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
import com.stonewu.fusion.entity.team.Team;
import com.stonewu.fusion.entity.team.TeamMember;
import com.stonewu.fusion.mapper.team.TeamMapper;
import com.stonewu.fusion.mapper.team.TeamMemberMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.model.CanvasException;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.MediaPrecheckService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2a.SeriesBibleService;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import javax.imageio.ImageIO;

import java.awt.Color;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.springframework.data.redis.cache.RedisCacheManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SupervisionPhase5bCapabilitiesIT extends SupervisionPhase5IntegrationSupport {
    @Autowired
    TeamMapper teams;
    @Autowired
    TeamMemberMapper members;
    @Autowired
    SeriesBibleService bible;
    @Autowired
    RedisCacheManager redis;

    private JsonNode contextVariants(String credential, Fixture target) throws Exception {
        var reply = callMcpRpc(credential, "tools/call", Map.of("name", "fusion_context_pack_get",
                "arguments", Map.of("projectId", String.valueOf(target.project()), "episodeId", String.valueOf(target.episode()))));
        assertThat(reply.at("/structuredContent/ok").asBoolean()).as(reply.toString()).isTrue();
        return reply.at("/structuredContent/data/activeCharacterVariants");
    }

    private String warmBible(Fixture source, Fixture target, CanvasActor actor) throws Exception {
        var credential = mcpCredentials.issue(String.valueOf(target.project()), actor, "context",
                McpProjectCredentials.READ, 3600).token();
        assertThat(bible.listCharacterVariants(target.project(), null, null, null)).isEmpty();
        assertThat(contextVariants(credential, target)).isEmpty();
        // 同类内部调用绕过 Spring 缓存代理，显式预热并确认 Redis 中确实存在两个项目的键。
        assertThat(bible.listAllCharacterVariants(source.project())).isNotEmpty();
        assertThat(bible.listAllCharacterVariants(target.project())).isEmpty();
        var cache = redis.getCache("supervisionPhase2aBible");
        assertThat(cache.get(target.project())).isNotNull();
        assertThat(cache.get(source.project())).isNotNull();
        return credential;
    }

    private void verifyBible(Fixture source, Fixture target, String credential, long variant) throws Exception {
        var cache = redis.getCache("supervisionPhase2aBible");
        assertThat(cache.get(target.project())).isNull();
        assertThat(cache.get(source.project())).isNotNull();
        assertThat(bible.listAllCharacterVariants(target.project())).extracting(SeriesBibleService.CharacterVariantView::id)
                .containsExactly(variant);
        assertThat(bible.listCharacterVariants(target.project(), null, 1, 1))
                .extracting(SeriesBibleService.CharacterVariantView::id).containsExactly(variant);
        assertThat(contextVariants(credential, target).at("/0/id").asLong()).isEqualTo(variant);
    }


    @Test
    void realMediaAndDirectorDecisionsUseMeasuredTimeAndNeverSpend() throws Exception {
        flyway.validate();
        assertThat(Arrays.stream(flyway.info().applied()).map(m -> m.getVersion().toString()))
                .containsSubsequence("1.1.4.4.16", "1.1.4.4.17");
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
        var protectedProject = fixture(owner, 2);
        var protectedShot = emptyShot(protectedProject);
        lock(protectedProject, TargetKinds.SHOT, protectedShot.getId(), owner);
        var protectedClip = intake(path, "copy.mp4", "video/mp4", "locked-source", protectedProject.project(), actor);
        projectMemberMapper.insert(ProjectMember.builder().projectId(protectedProject.project()).userId(editor.getId()).role(3).build());
        var check = restPost(jwt(editor), "/api/supervision/projects/" + protectedProject.project() + "/prechecks/run",
                Map.of("targetKind", "shot", "targetId", protectedShot.getId(), "mediaResourceId", protectedClip));
        assertThat(check.at("/data/governanceState").asText()).isEqualTo("LOCKED");
        assertThat(governanceService.getSnapshot(protectedProject.project(), TargetKinds.SHOT, protectedShot.getId()).state())
                .isEqualTo("LOCKED");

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
            if (item == green) {
                BlindLabelFixture.measuredPrecheck(labelContext, f.project(), item.getId(), media);
                BlindLabelFixture.calibrate(labelContext, f.project(), item.getId(), media, actor);
                continue;
            }
            critics.insert(VlmCriticReportEntity.builder().projectId(f.project()).targetKind(TargetKinds.SHOT)
                    .targetId(item.getId()).mediaResourceId(media).providerMode("LOCAL_DETERMINISTIC")
                    .overallScore(30).verdict("SELF_HEAL_REQUIRED")
                    .defectFramesJson(mapper.writeValueAsString(List.of(Map.of(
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
        assertThat(refused.body()).contains("HUMAN_APPROVAL_REQUIRED", "请由项目管理员亲自确认");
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
        var request = Map.of("episodeId", f.episode(), "previewId", preview,
                "frameTimeMs", 2500, "defect", "IDENTITY_BLEED", "box", List.of(.1, .1, .3, .2));
        // 锁稿发生在生成审片单之后，概览和提交都必须反映实时父级保护。
        lock(f, TargetKinds.STORYBOARD_EPISODE, f.episode(), owner);
        assertThat(studio.overview(f.project(), f.episode(), actor).redlineProtection().episodeLocked()).isTrue();
        var locked = rawPost(jwt(owner), redline, request);
        assertThat(locked.statusCode()).isEqualTo(403);
        assertThat(locked.body()).contains("HUMAN_APPROVAL_REQUIRED", "已锁稿", "一次性破锁授权");
        unlock(f, owner, TargetKinds.STORYBOARD_EPISODE, f.episode());
        lock(f, TargetKinds.STORYBOARD_SCENE, f.scene(), owner);
        assertThat(studio.overview(f.project(), f.episode(), actor).redlineProtection().lockedShotIds())
                .containsExactlyInAnyOrder(red.getId(), mask.getId());
        assertThat(rawPost(jwt(owner), redline, request).statusCode()).isEqualTo(403);
        unlock(f, owner, TargetKinds.STORYBOARD_SCENE, f.scene());
        lock(f, TargetKinds.SHOT, red.getId(), owner);
        assertThat(studio.overview(f.project(), f.episode(), actor).redlineProtection().lockedShotIds())
                .containsExactly(red.getId());
        ObjectNode body = mapper.valueToTree(request);
        body.put("projectId", String.valueOf(f.project())).put("episodeId", String.valueOf(f.episode()))
                .put("previewId", String.valueOf(preview)).put("requestId", "single-use-redline");
        var call = Map.<String, Object>of("name", "fusion_canvas_redline_to_prescription", "arguments", body);
        // 锁稿本身产生业务修订，旧审片必须作废。重新生成后仍验证一次性授权只能用一次。
        var refreshed = restPost(jwt(owner), f.url("attention-triage/build"), Map.of("episodeId", f.episode())).path("data");
        body.put("previewId", refreshed.at("/previews/0/id").asText());
        var approval = governanceService.issueOverrideAuthorization(f.project(), null, TargetKinds.SHOT, red.getId(),
                "SINGLE_USE", owner.getId(), "本次画框", 10);
        body.put("overrideToken", approval.getAuthToken());
        var repaired = callMcpRpc(token, "tools/call", call).at("/structuredContent/data");
        assertThat(storyboardItemMapper.selectById(red.getId()).getVideoLocked()).isTrue();
        body.put("requestId", "repeat-single-use-redline");
        assertThat(callMcpRpc(token, "tools/call", call).toString()).contains("HUMAN_APPROVAL_REQUIRED");
        var decisionGrant = governanceService.issueOverrideAuthorization(f.project(), null, TargetKinds.SHOT, red.getId(),
                "SINGLE_USE", owner.getId(), "授权本次画框返修", 10);
        var authorize = HttpRequest.newBuilder(URI.create("http://localhost:" + port + f.url("attention-triage/decide")))
                .header("Authorization", "Bearer " + jwt(owner)).header("Content-Type", "application/json")
                .header("X-Fusion-Override-Token", decisionGrant.getAuthToken())
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(Map.of(
                        "episodeId", f.episode(), "previewId", refreshed.at("/previews/0/id").asLong(),
                        "revision", refreshed.path("revision").asText(), "decision", "AUTHORIZE_PAID_L15",
                        "humanAction", true)))).build();
        var http = HttpClient.newHttpClient();
        var accepted = http.send(authorize, HttpResponse.BodyHandlers.ofString());
        assertThat(accepted.statusCode()).as(accepted.body()).isEqualTo(200);
        assertThat(http.send(authorize, HttpResponse.BodyHandlers.ofString()).statusCode()).isIn(403, 409);
        unlock(f, owner, TargetKinds.SHOT, red.getId());
        var annotation = annotations.selectById(repaired.path("linkedAnnotationId").asLong());
        assertThat(annotation.getRegionWidth()).isEqualByComparingTo("0.3000");
        assertThat(annotation.getFrameTimestampMs()).isEqualTo(2500);
        var plan = surgeryPlanMapper.selectById(repaired.path("compiledL15PlanId").asLong());
        assertThat(mapper.readTree(plan.getKeepRangesJson()).at("/0/endMs").asLong()).isEqualTo(2500);
        assertThat(mapper.readTree(plan.getDefectRangesJson()).at("/0/startMs").asLong()).isEqualTo(2500);
        assertThat(rawPost(jwt(owner), f.url("attention-triage/decide"), Map.of("episodeId", f.episode(),
                "previewId", refreshed.at("/previews/0/id").asLong(), "revision", refreshed.path("revision").asText(),
                "decision", "AUTHORIZE_PAID_L15", "humanAction", true)).statusCode()).isEqualTo(409);
        result = restPost(jwt(owner), f.url("attention-triage/build"), Map.of("episodeId", f.episode())).path("data");
        long updatedPreview = result.at("/previews/0/id").asLong();
        var authorizedPlan = restPost(jwt(owner), redline, Map.of("episodeId", f.episode(), "previewId", updatedPreview,
                "frameTimeMs", 2500, "defect", "IDENTITY_BLEED", "box", List.of(.1, .2, .3, .4)));
        restPost(jwt(owner), f.url("attention-triage/decide"), Map.of("episodeId", f.episode(), "previewId", updatedPreview,
                "revision", result.path("revision").asText(), "decision", "AUTHORIZE_PAID_L15", "humanAction", true));
        // 本用例没有外部视觉复验服务，异步返修必须交回人工，不能伪造晋升。
        Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            long planId = authorizedPlan.at("/data/compiledL15PlanId").asLong();
            assertThat(surgeryPlanMapper.selectById(planId).getStatus()).isEqualTo("REVIEW_REQUIRED");
        });
        long second = result.at("/previews/1/id").asLong();
        var fx = restPost(jwt(owner), redline, Map.of("episodeId", f.episode(), "previewId", second,
                "frameTimeMs", 1050, "defect", "MOMENTUM_REVERSE", "box", List.of(.2, .3, .3, .4))).path("data");
        assertThat(mangaFxMapper.selectById(fx.path("compiledMangaFxId").asLong()).getShotId()).isEqualTo(mask.getId());
        restPost(jwt(owner), f.url("attention-triage/decide"), Map.of("episodeId", f.episode(), "previewId", second,
                "revision", result.path("revision").asText(), "decision", "ADOPT_ZERO_COST_PREVIEW", "humanAction", true));
        assertThat(storyboardItemMapper.selectById(mask.getId()).getVideoUrl())
                .isEqualTo(MediaReference.of(result.at("/previews/1/previewMediaId").asText()));
        assertThat(countEvents(f.project(), "ATTENTION_TRIAGE_DECIDED")).isEqualTo(4);
        assertThat(ledger.selectCount(null)).isEqualTo(before);
    }

    private void unlock(Fixture f, User owner, String kind, long id) {
        governanceService.issueOverrideAuthorization(f.project(), null, kind, id, "UNLOCK", owner.getId(), "确认解锁", 10);
    }

    @Test
    void teamVaultIsolatesMatchingPersonalIdsOtherTeamsAndViewersAndMapsInventoryOnlyAssets() throws Exception {
        var owner = user();
        var viewer = user();
        var team = Team.builder().id(owner.getId()).name("工作室").ownerUserId(owner.getId()).build();
        teams.insert(team);
        var other = Team.builder().name("另一工作室").ownerUserId(owner.getId()).build();
        teams.insert(other);
        members.insert(TeamMember.builder().teamId(team.getId()).userId(owner.getId()).role(1).build());
        members.insert(TeamMember.builder().teamId(team.getId()).userId(viewer.getId()).role(3).build());
        var author = new CanvasActor(owner.getId(), team.getId());
        var reader = new CanvasActor(viewer.getId(), team.getId());
        var personal = fixture(owner, 1);
        var source = fixture(2, team.getId(), 6);
        var target = fixture(2, team.getId(), 1);
        var outside = fixture(2, other.getId(), 1);
        projectMemberMapper.insert(ProjectMember.builder().projectId(outside.project()).userId(owner.getId()).role(3).build());
        String token = jwt(owner);
        var sameCode = promoteRig(personal, owner);
        var rig = SceneAcousticRigEntity.builder().projectId(source.project()).sceneId(source.scene())
                .spacePreset("DRY_STUDIO").build();
        acousticRigMapper.insert(rig);
        lock(source, TargetKinds.STORYBOARD_SCENE, source.scene(), owner);
        var promote = new Promote(Category.SCENE_ACOUSTIC_RIG, rig.getId(), "rig-" + personal.project(), "录音棚", List.of());
        String readToken = jwt(viewer);
        assertThat(rawPost(readToken, source.url("studio-ip-vault/promote"), promote).statusCode()).isEqualTo(403);
        var item = restPost(token, source.url("studio-ip-vault/promote"), promote).path("data");
        long itemId = item.path("id").asLong();
        assertThat(item.path("ownerType").asInt()).isEqualTo(2);
        assertThat(item.path("ownerId").asLong()).isEqualTo(owner.getId());
        assertThat(studio.overview(target.project(), null, author).vault()).singleElement()
                .satisfies(v -> assertThat(v.id()).isEqualTo(itemId));
        assertThat(studio.overview(personal.project(), null, author).vault()).singleElement()
                .satisfies(v -> assertThat(v.id()).isEqualTo(sameCode));
        var readOnly = studio.overview(target.project(), null, reader);
        assertThat(readOnly.canEdit()).isFalse();
        assertThat(readOnly.vaultAvailable()).isFalse();
        assertThat(readOnly.vault()).isEmpty();
        assertThatThrownBy(() -> mcpCredentials.issue(String.valueOf(target.project()), reader, "权限",
                McpProjectCredentials.READ_WRITE, 3600)).isInstanceOfSatisfying(CanvasException.class,
                        error -> assertThat(error.getCode()).isEqualTo(403));
        for (var dest : List.of(personal, outside, target)) {
            String caller = dest == target ? readToken : token;
            assertThat(rawPost(caller, dest.url("studio-ip-vault/fork"), Map.of(
                    "vaultItemId", itemId, "targetId", dest.scene())).statusCode()).isEqualTo(403);
            assertThat(rawPost(caller, dest.url("season-canon/handover"), Map.of("sourceProjectId", source.project(),
                    "sourceFinalEpisodeId", source.episode(), "targetEntryEpisodeId", dest.episode())).statusCode())
                    .isEqualTo(403);
        }
        assertThat(vault.selectById(itemId).getForkCount()).isZero();
        // 只授予目标项目编辑权，上季仍为只读。
        projectMemberMapper.insert(ProjectMember.builder().projectId(target.project()).userId(viewer.getId()).role(3).build());
        var fork = restPost(readToken, target.url("studio-ip-vault/fork"),
                Map.of("vaultItemId", itemId, "targetId", target.scene())).path("data");
        assertThat(fork.path("ownerType").asInt()).isEqualTo(2);
        var prop = Asset.builder().projectId(source.project()).userId(owner.getId()).type("prop").name("钥匙")
                .ownerType(2).ownerId(team.getId()).build();
        assetMapper.insert(prop);
        String old = "ASSET:" + prop.getId();
        String key = "STORYBOARD_SCENE:" + source.scene();
        String lower = "asset:" + prop.getId();
        var exit = workbenchService.applyWorldStateDelta(source.project(),
                new AgentWorkbenchAndWorldContinuityService.WorldStateDeltaRequest(
                        6, key, "山门", null, "HEALTHY", List.of(lower, "信"), "清晨", null, "HEALTHY",
                        List.of(old), List.of(), "山门", Map.of(), "日间", true), owner.getId(), true);
        assertThat(exit.propInventory()).containsExactlyInAnyOrder(old, "信");
        lock(source, TargetKinds.STORYBOARD_EPISODE, source.episode(), owner);

        // 历史离场记录可能含小写键。先验证跨项目引用被拒，再验证同项目引用重映射。
        var foreignProp = Asset.builder().projectId(personal.project()).userId(owner.getId()).type("prop").name("私钥匙")
                .ownerType(1).ownerId(owner.getId()).build();
        assetMapper.insert(foreignProp);
        String foreignKey = "asset:" + foreignProp.getId();
        var forbidden = rawPost(token, "/api/projects/" + source.project() + "/supervision/phase4b/world-state/delta",
                Map.of("episodeNo", 6, "entityKey", key, "propAcquire", List.of(foreignKey)));
        assertThat(forbidden.statusCode()).isEqualTo(403);
        var legacy = states.selectById(exit.id());
        legacy.setPropInventoryJson(mapper.writeValueAsString(List.of(foreignKey, "信")));
        states.updateById(legacy);
        var denied = rawPost(readToken, target.url("season-canon/handover"), Map.of("sourceProjectId", source.project(),
                "sourceFinalEpisodeId", source.episode(), "targetEntryEpisodeId", target.episode(),
                "targetBindings", Map.of(key, "STORYBOARD_SCENE:" + target.scene())));
        assertThat(denied.statusCode()).isEqualTo(403);
        assertThat(denied.body()).contains("ACCESS_DENIED");
        legacy.setPropInventoryJson(mapper.writeValueAsString(List.of(lower, "信")));
        states.updateById(legacy);
        var handover = restPost(readToken, target.url("season-canon/handover"), Map.of("sourceProjectId", source.project(),
                "sourceFinalEpisodeId", source.episode(), "targetEntryEpisodeId", target.episode(),
                "targetBindings", Map.of(key, "STORYBOARD_SCENE:" + target.scene()))).path("data");
        var copied = assetMapper.selectOne(Wrappers.<Asset>lambdaQuery().eq(Asset::getProjectId, target.project()));
        assertThat(copied.getOwnerType()).isEqualTo(2);
        assertThat(copied.getOwnerId()).isEqualTo(team.getId());
        assertThat(copied.getUserId()).isEqualTo(viewer.getId());
        String mapped = "ASSET:" + copied.getId();
        assertThat(mapper.readTree(handover.path("inheritedManifestJson").asText()).path("bindings").path(old).asText())
                .isEqualTo(mapped);
        var entry = states.selectOne(Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                .eq(WorldStateSnapshotEntity::getProjectId, target.project()));
        assertThat(mapper.readValue(entry.getPropInventoryJson(), String[].class)).containsExactlyInAnyOrder(mapped, "信");
        assertThat(studio.overview(target.project(), null, reader).lineage()).hasSize(2)
                .allSatisfy(row -> assertThat(row.getOwnerType()).isEqualTo(2));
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
                variant.getId(), "INJURED", List.of("剑"), List.of(), "CAVE", Map.of(key, 3), "黎明", true), owner.getId(), true);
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
        String context = warmBible(a, b, actor);
        var audit = restPost(token, path, request).path("data");
        assertThat(audit.path("lineageKind").asText()).isEqualTo("SEASON_CANON_HANDOVER");
        var entry = states.selectOne(Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                .eq(WorldStateSnapshotEntity::getProjectId, b.project()));
        assertThat(entry.getBoundaryType()).isEqualTo("ENTRY");
        assertThat(entry.getEpisodeNo()).isEqualTo(1);
        assertThat(entry.getEntityKey()).isNotEqualTo(key);
        assertThat(entry.getActiveVariantId()).isNotEqualTo(variant.getId());
        verifyBible(a, b, context, entry.getActiveVariantId());
        assertThat(variantMapper.selectById(entry.getActiveVariantId()).getAppearanceTraits()).isEqualTo("左臂绷带");
        assertThat(entry.getInjuryStateTag()).isEqualTo("INJURED");
        assertThat(entry.getPropInventoryJson()).contains("剑", "钥匙");
        assertThat(entry.getRelationshipTensionJson()).contains(entry.getEntityKey(), "3").doesNotContain("\"" + key + "\"");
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
                var request = new Fork(i % 2 == 0 ? left : right, scene.getId(), null, null);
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
        String context = warmBible(a, b, actor);
        var audit = studio.forkVaultItemToProject(b.project(), new Fork(item.id(), next.getId(), targetShot.getId(), null), actor);
        var created = mapper.readTree(audit.getInheritedManifestJson()).path("created");
        var clone = anchors.selectById(created.path("anchorMatrixId").asLong());
        verifyBible(a, b, context, clone.getTargetId());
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
        studio.forkVaultItemToProject(b.project(), new Fork(formula, target.getId(), null, null), actor);
        var copiedRecipe = recipes.selectOne(Wrappers.<ShotRecipeEntity>lambdaQuery()
                .eq(ShotRecipeEntity::getProjectId, b.project()));
        assertThat(copiedRecipe.getSourceTargetId()).isEqualTo(target.getId());
        assertThat(copiedRecipe.getScope()).isEqualTo("PROJECT");
        assertThat(copiedRecipe.getSourceStepId()).isNull();
    }
}
