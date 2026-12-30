package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.*;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.OverrideAuthorizationEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ShotRecipeEntity;
import com.stonewu.fusion.entity.supervision.phase4a.MangaFxLayerSpecEntity;
import com.stonewu.fusion.entity.supervision.phase4a.SceneAcousticRigEntity;
import com.stonewu.fusion.entity.supervision.phase4a.ShotReferencePackEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VisualAnchorMatrixEntity;
import com.stonewu.fusion.entity.supervision.phase4b.RetentionShotAttributionEntity;
import com.stonewu.fusion.entity.supervision.phase4b.WorldStateSnapshotEntity;
import com.stonewu.fusion.entity.supervision.phase5a.ActionSequenceStripEntity;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.supervision.OverrideAuthorizationMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeBeatNodeMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.RetentionShotAttributionMapper;
import com.stonewu.fusion.mapper.supervision.phase5a.ActionSequenceStripMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.MediaPrecheckService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService.WorldStateDeltaRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class SupervisionPhase5UnifiedSynergyIT extends SupervisionPhase5IntegrationSupport {
    @Autowired
    private ApprovalDependencyDigestService dependencies;

    @Autowired
    ActionSequenceStripMapper strips;
    @Autowired
    NarrativeBeatNodeMapper beats;
    @Autowired
    RetentionShotAttributionMapper retention;
    @Autowired
    ProductionRunRuntimeService runs;
    @Autowired
    TargetLeaseService leases;
    @Autowired
    OverrideAuthorizationMapper overrides;
    @Autowired
    BudgetObservabilityService budgets;
    @Autowired
    DecisionInboxService decisions;

    private User member(Fixture f, int role) {
        var member = user();
        projectMemberMapper.insert(ProjectMember.builder().projectId(f.project()).userId(member.getId()).role(role).build());
        return member;
    }

    private void approvalRequired(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(403);
        var error = mapper.readTree(response.body());
        assertThat(error.at("/data/errorCode").asText()).isEqualTo("HUMAN_APPROVAL_REQUIRED");
        assertThat(response.body()).doesNotContain("ovr-");
    }

    @Test
    void editorsMaySubmitButOnlyManagersCanGrantOverridesUnlockLockOrRaiseBudgets() throws Exception {
        var owner = user();
        var f = fixture(owner, 1);
        var editor = jwt(member(f, 3));
        var viewer = jwt(member(f, 4));
        var admin = jwt(member(f, 2));
        var locked = emptyShot(f);
        var draft = emptyShot(f);
        lock(f, TargetKinds.SHOT, locked.getId(), owner);
        String base = "/api/supervision/projects/" + f.project();
        int max = budgets.getBudgetStatus(f.project()).maxComputeUnits();
        var original = governanceService.getSnapshot(f.project(), TargetKinds.SHOT, locked.getId());
        var requests = List.of(
                Map.of("action", "GRANT_OVERRIDE", "grantMode", "SINGLE_USE"),
                Map.of("action", "UNLOCK"),
                Map.of("action", "APPROVE_AND_LOCK"),
                Map.of("action", "APPROVE_BUDGET_TOPUP", "approvedBudgetUnits", 75));
        var paths = new ArrayList<String>();
        for (var request : requests) {
            boolean milestone = "APPROVE_AND_LOCK".equals(request.get("action"));
            boolean topUp = "APPROVE_BUDGET_TOPUP".equals(request.get("action"));
            var item = restPost(editor, base + "/decisions", Map.of(
                    "decisionType", milestone ? "MILESTONE_LOCK" : "EXCEPTION_ESCALATION",
                    "category", milestone ? "EPISODE_CUT" : topUp ? "BUDGET_EXCEEDED" : "LOCKED_OVERRIDE",
                    "title", "申请导演确认", "targetKind", "shot", "targetId", milestone ? draft.getId() : locked.getId()));
            long id = item.at("/data/id").asLong();
            String path = base + "/decisions/" + id + "/decide";
            paths.add(path);
            for (var token : List.of(editor, viewer)) {
                approvalRequired(rawPost(token, path, request));
            }
            assertThat(decisions.get(f.project(), id).status()).isEqualTo("PENDING");
        }
        approvalRequired(rawRequest(editor, "PUT", base + "/budget", Map.of("maxComputeUnits", max + 75)));
        approvalRequired(rawRequest(editor, "PUT", "/api/projects/" + f.project() + "/supervision/phase2b/budget-pools",
                Map.of("productionQuota", max + 75)));
        assertThat(overrides.selectCount(Wrappers.<OverrideAuthorizationEntity>lambdaQuery()
                .eq(OverrideAuthorizationEntity::getProjectId, f.project()))).isZero();
        assertThat(governanceService.getSnapshot(f.project(), TargetKinds.SHOT, locked.getId())).isEqualTo(original);
        assertThat(governanceService.getSnapshot(f.project(), TargetKinds.SHOT, draft.getId()).state()).isEqualTo("DRAFT");
        assertThat(budgets.getBudgetStatus(f.project()).maxComputeUnits()).isEqualTo(max);
        assertThat(countEvents(f.project(), "DECISION_RESOLVED")).isZero();

        assertThat(restPost(admin, paths.get(0), requests.get(0)).at("/data/overrideGrantId").asText())
                .matches("grant-[0-9a-f]{32}");
        restPost(jwt(owner), paths.get(1), requests.get(1));
        assertThat(governanceService.getSnapshot(f.project(), TargetKinds.SHOT, locked.getId()).state()).isEqualTo("DRAFT");
        restPost(admin, paths.get(2), requests.get(2));
        assertThat(governanceService.getSnapshot(f.project(), TargetKinds.SHOT, draft.getId()).state()).isEqualTo("LOCKED");
        restPost(jwt(owner), paths.get(3), requests.get(3));
        assertThat(budgets.getBudgetStatus(f.project()).maxComputeUnits()).isEqualTo(max + 75);
    }

    @Test
    void editorsCanSubmitDraftsAndCandidatesButCannotSignOffOrChooseWinnersThroughAlternateEntries() throws Exception {
        var owner = user();
        var f = fixture(owner, 1);
        var writer = member(f, 3);
        var editor = jwt(writer);
        var admin = jwt(member(f, 2));
        var shot = emptyShot(f);
        String base = "/api/supervision/projects/" + f.project();
        String phase = "/api/projects/" + f.project() + "/supervision/phase";
        String transition = base + "/governance/transition";
        restPost(editor, transition, Map.of("targetKind", "shot", "targetId", shot.getId(), "targetState", "IN_REVIEW"));
        for (String state : List.of("APPROVED", "LOCKED")) {
            approvalRequired(rawPost(editor, transition,
                    Map.of("targetKind", "shot", "targetId", shot.getId(), "targetState", state)));
        }
        var review = dependencies.target(f.project(), "shot", shot.getId());
        var approve = Map.of("approvals", List.of(Map.of("targetKind", "shot", "targetId", shot.getId(),
                        "targetVersion", review.targetVersion(), "dependencyDigest", review.dependencyDigest())),
                "lockApproved", true);
        approvalRequired(rawPost(editor, base + "/signoff/batch", approve));
        approvalRequired(rawRequest(editor, "PUT", phase + "3b/autonomy/policy", Map.of("enabled", true)));
        approvalRequired(rawPost(editor, phase + "3b/autonomy/evaluate", Map.of("targetKind", "shot",
                "targetId", shot.getId(), "shotTier", "B_TRANSITION", "rawVlmScore", 100)));
        var hero = Asset.builder().projectId(f.project()).ownerType(1).ownerId(owner.getId())
                .userId(owner.getId()).type("character").name("阿宁").build();
        assetMapper.insert(hero);
        var look = BibleCharacterVariantEntity.builder().projectId(f.project()).characterAssetId(hero.getId())
                .variantCode("FIRST").variantName("初代").appearanceTraits("蓝衣").build();
        variantMapper.insert(look);
        approvalRequired(rawPost(editor, phase + "4a/anchors",
                Map.of("targetKind", "CHARACTER_VARIANT", "targetId", look.getId(), "lockBaseline", true)));
        approvalRequired(rawPost(editor, phase + "4a/scale-lineups/compose", Map.of("boardCode", "CAST",
                "members", List.of(Map.of("targetId", look.getId(), "heightCm", 172)), "lockBoard", true)));
        approvalRequired(rawPost(editor, phase + "4b/world-state/delta",
                Map.of("episodeNo", 1, "entityKey", "SHOT:" + shot.getId(), "lockExitSnapshot", true)));
        String tournaments = phase + "2b/tournaments";
        long session = restPost(editor, tournaments, Map.of("targetKind", "shot", "targetId", shot.getId(),
                "anchorType", "ACTION_STORYBOARD", "title", "分镜赛马")).at("/data/id").asLong();
        String tournament = tournaments + "/" + session;
        long winner = restPost(editor, tournament + "/candidates", Map.of("branchLabel", "A")).at("/data/id").asLong();
        restPost(editor, tournament + "/candidates", Map.of("branchLabel", "B"));
        var choice = Map.of("winnerCandidateId", winner);
        approvalRequired(rawPost(editor, tournament + "/resolve", choice));
        for (String action : List.of("BATCH_SIGN_OFF_RANGE", "SWAP_TOURNAMENT_WINNER")) {
            approvalRequired(rawPost(editor, phase + "3b/screening/actions", Map.of("actionType", action,
                    "fallbackShotId", shot.getId(), "directorComment", "选定 A", "tournamentSessionId", session,
                    "winnerCandidateId", winner)));
        }
        var denied = callMcpRpc(credential(f, writer), "tools/call", Map.of("name", "fusion_tournament_resolve",
                "arguments", Map.of("projectId", String.valueOf(f.project()), "requestId", "editor-resolve",
                        "sessionId", String.valueOf(session), "winnerCandidateId", String.valueOf(winner))));
        assertThat(denied.at("/structuredContent/error/code").asText()).isEqualTo("HUMAN_APPROVAL_REQUIRED");
        assertThat(governanceService.getSnapshot(f.project(), TargetKinds.SHOT, shot.getId()).state()).isEqualTo("IN_REVIEW");
        assertThat(countEvents(f.project(), "TOURNAMENT_RESOLVED")).isZero();
        assertThat(restPost(admin, tournament + "/resolve", choice).at("/data/winnerCandidateId").asLong()).isEqualTo(winner);
        assertThat(restPost(jwt(owner), base + "/signoff/batch", approve)
                .at("/data/approvedTargets/0/state").asText()).isEqualTo("LOCKED");
        restPost(editor, base + "/lineage/edges", Map.of("upstreamKind", "storyboardScene", "upstreamId", f.scene(),
                "downstreamKind", "shot", "downstreamId", shot.getId()));
        var dirty = Map.of("sourceKind", "storyboardScene", "sourceId", f.scene());
        approvalRequired(rawPost(editor, base + "/lineage/propagate", dirty));
        var repair = callMcpRpc(credential(f, writer), "tools/call", Map.of("name", "fusion_repair_annotate_and_compile",
                "arguments", Map.of("projectId", String.valueOf(f.project()), "requestId", "editor-repair",
                        "targetKind", "shot", "targetId", shot.getId().toString(), "directorComment", "打回上游拆镜",
                        "upstreamSourceKind", "storyboardScene", "upstreamSourceId", String.valueOf(f.scene()))));
        assertThat(repair.at("/structuredContent/error/code").asText()).isEqualTo("HUMAN_APPROVAL_REQUIRED");
        assertThat(storyboardItemMapper.selectById(shot.getId()).getVideoLocked()).isTrue();
        restPost(admin, base + "/lineage/propagate", dirty);
        assertThat(governanceService.getSnapshot(f.project(), TargetKinds.SHOT, shot.getId()).state()).isEqualTo("DIRTY");
    }


    private String url(Fixture f, String path) {
        return "/api/projects/" + f.project() + "/supervision/phase5a/" + path;
    }

    private String credential(Fixture f, User owner) {
        return mcpCredentials.issue(String.valueOf(f.project()), new CanvasActor(owner.getId(), null),
                "unified", McpProjectCredentials.READ_WRITE, 3600).token();
    }

    private long promoteScene(Fixture source, User owner, String code) throws Exception {
        var rig = SceneAcousticRigEntity.builder().projectId(source.project()).sceneId(source.scene())
                .spacePreset("CAVE").build();
        acousticRigMapper.insert(rig);
        lock(source, TargetKinds.STORYBOARD_SCENE, source.scene(), owner);
        return restPost(jwt(owner), source.url("studio-ip-vault/promote"), Map.of(
                "sourceAssetId", rig.getId(), "assetCategory", "SCENE_ACOUSTIC_RIG",
                "title", "山洞回声", "vaultCode", code)).at("/data/id").asLong();
    }

    @Test
    void mBudgetWarningsUseOnlyOwnedReusableAssetsAndApprovalDerivesExactlyOnce() throws Exception {
        flyway.validate();
        var owner = user();
        var f = fixture(owner, 1);
        var foreign = user();
        var other = fixture(foreign, 3);
        var item = promoteScene(fixture(owner, 2), owner, "CAVE_OK");
        var outside = promoteScene(other, foreign, "CAVE_PRIVATE");
        projectMemberMapper.insert(ProjectMember.builder().projectId(other.project()).userId(owner.getId()).role(3).build());
        var token = jwt(owner);
        assertThat(rawPost(token, f.url("studio-ip-vault/fork"), Map.of(
                "vaultItemId", outside, "targetId", f.scene())).statusCode()).isEqualTo(403);
        var shot = emptyShot(f);
        retention.insert(RetentionShotAttributionEntity.builder().projectId(f.project()).episodeId(f.episode())
                .shotId(shot.getId()).telemetryId(1L).startMs(0L).endMs(1200L).attributionClass("DROP_OFF_SPIKE")
                .playbookRecommendation("开场加速").build());
        var blocks = List.of(new Block("S1", "VISUAL_ACTION", null, null,
                List.of(new AssetDeclaration("scene", "山洞")), "冲进山洞", null, 1500, null, null));
        String compile = url(f, "script-ir/compile-and-gate");
        var blocked = restPost(token, compile, new Compile(f.episode(), 0, 5.0, 0, 0, 0, blocks));
        assertThat(blocked.at("/data/script/gateStatus").asText()).isEqualTo("BLOCKED");
        assertThat(blocked.at("/data/script/retentionRiskWarningsJson").asText())
                .contains("DROP_OFF_SPIKE", "开场加速", "CAVE_OK").doesNotContain("CAVE_PRIVATE");
        assertThat(vault.selectById(item).getForkCount()).isZero();
        var passed = restPost(token, compile, new Compile(f.episode(), 1, 5.0, 0, 1, 0, blocks));
        assertThat(passed.at("/data/script/gateStatus").asText()).isEqualTo("PASSED");
        var mcp = credential(f, owner);
        var denied = callMcpRpc(mcp, "tools/call", Map.of("name", "fusion_script_ir_lock_and_derive",
                "arguments", Map.of("projectId", String.valueOf(f.project()), "episodeId", String.valueOf(f.episode()),
                        "scriptVersion", 2, "requestId", "unapproved-script")));
        assertThat(denied.toString()).contains("HUMAN_APPROVAL_REQUIRED");
        assertThat(countEvents(f.project(), "SCRIPT_IR_LOCKED_AND_DERIVED")).isZero();
        assertThat(beats.selectForUpdate(f.project(), 1, 1)).isNull();
        var locked = restPost(token, url(f, "script-ir/lock-and-derive"), new Lock(f.episode(), 2));
        assertThat(locked.at("/data/extractionDraft/0/name").asText()).isEqualTo("山洞");
        assertThat(beats.selectForUpdate(f.project(), 1, 1).getSummary()).contains("冲进山洞");
        assertThat(countEvents(f.project(), "SCRIPT_IR_LOCKED_AND_DERIVED")).isOne();
        var before = List.of(requests.selectCount(null), governance.selectCount(null), ledger.selectCount(null),
                eventOutboxMapper.selectCount(null), lineage.selectCount(null));
        for (String name : List.of("fusion_phase5a_overview_get", "fusion_phase5b_overview_get")) {
            var result = callMcpRpc(mcp, "tools/call", Map.of("name", name,
                    "arguments", Map.of("projectId", String.valueOf(f.project()))));
            assertThat(result.path("isError").asBoolean()).isFalse();
            assertThat(result.toString()).contains(name.contains("5a") ? "LOCKED" : "CAVE_OK");
        }
        assertThat(List.of(requests.selectCount(null), governance.selectCount(null), ledger.selectCount(null),
                eventOutboxMapper.selectCount(null), lineage.selectCount(null))).isEqualTo(before);
    }

    private List<StoryboardItem> readyShots(User owner, Fixture f) throws Exception {
        var actor = new CanvasActor(owner.getId(), null);
        var path = tempDir.resolve("source-" + f.project() + ".mp4");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "testsrc2=s=320x180:r=25:d=3",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=3", "-c:v", "libx264",
                "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", path.toString()), 60);
        String media = intake(path, "moving.mp4", "video/mp4", "clip-" + f.project(), f.project(), actor);
        var prop = Asset.builder().projectId(f.project()).ownerType(1).ownerId(owner.getId())
                .userId(owner.getId()).type("prop").name("剑").build();
        assetMapper.insert(prop);
        var png = tempDir.resolve("blade-" + f.project() + ".png");
        writePng(png, 180, 240, Color.BLUE);
        String frame = intake(png, "blade.png", "image/png", "key-" + f.project(), f.project(), actor);
        anchors.insert(VisualAnchorMatrixEntity.builder().projectId(f.project()).targetKind("PROP")
                .targetId(prop.getId()).propDetailMediaId(frame).completenessScore(100).gatePassed(1).build());
        var shots = new ArrayList<StoryboardItem>();
        for (int index = 1; index <= 3; index++) {
            var shot = shot(f, index, media);
            shot.setFirstFrameImageUrl(MediaReference.of(frame));
            shot.setLastFrameImageUrl(MediaReference.of(frame));
            shot.setVideoPrompt("挥剑斩击，刺杀");
            storyboardItemMapper.updateById(shot);
            packs.insert(ShotReferencePackEntity.builder().projectId(f.project()).shotId(shot.getId())
                    .readinessPassed(1).selectedSlotBindingsJson(mapper.writeValueAsString(List.of(Map.of(
                            "targetKind", "PROP", "targetId", prop.getId(), "mediaId", frame, "slotKind", "PROP_DETAIL")))).build());
            assertThat(precheck.runPrecheck(new MediaPrecheckService.PrecheckRequest(f.project(), TargetKinds.SHOT,
                    shot.getId(), media, null, 3.0, null, null, true, owner.getId()), actor).passed()).isTrue();
            BlindLabelFixture.measuredPrecheck(labelContext, f.project(), shot.getId(), media);
            if (shots.isEmpty()) {
                BlindLabelFixture.calibrate(labelContext, f.project(), shot.getId(), media, actor);
            }
            critics.insert(BlindLabelFixture.report(labelContext, f.project(), shot.getId(), media, true));
            shots.add(shot);
        }
        return shots;
    }

    private Sequence chain(Fixture f, List<StoryboardItem> shots, String code, boolean blocked) {
        return new Sequence(f.episode(), code, "山门交锋", List.of(
                new Motion(shots.getFirst().getId(), "WIND_UP", 0d, 0d, 20d, "NONE", "举剑"),
                new Motion(shots.get(1).getId(), "DASH", blocked ? 180d : 5d, 8d, 80d, "NONE", "突进"),
                new Motion(shots.getLast().getId(), "CLASH", 8d, 9d, 95d, "NONE", "碰撞")),
                new TimeRemap(.5, 2.0, "THREES", 140));
    }

    private JsonNode triage(String token, Fixture f) throws Exception {
        return restPost(token, f.url("attention-triage/build"), Map.of("episodeId", f.episode())).path("data");
    }

    private Map<String, Object> sign(Fixture f, JsonNode triage) {
        return Map.of("episodeId", f.episode(), "revision", triage.path("revision").asText(),
                "decision", "SIGN_OFF_GREEN", "humanAction", true);
    }

    @Test
    void noBlockedChainCanBeSignedAndRedlineInvalidatesEveryAffectedRenderAtomically() throws Exception {
        var owner = user();
        var f = fixture(owner, 1);
        var token = jwt(owner);
        var shots = readyShots(owner, f);
        String path = url(f, "action-sequence/upsert-and-gate");
        var accepted = chain(f, shots, "passed", false);
        var before = ledger.selectCount(null);
        var row = restPost(token, path, accepted).path("data");
        assertThat(mapper.readTree(row.path("compiledMotionSlotsJson").asText()).at("/1/slots").size()).isEqualTo(8);
        var output = restPost(token, url(f, "action-hitstop/render"), new Render("passed", accepted.timeRemapSpec()));
        assertThat(output.at("/data/renderedSequenceMediaId").asText()).isNotBlank();
        for (var shot : shots) {
            var fresh = storyboardItemMapper.selectById(shot.getId());
            assertThat(fresh.getFirstFrameImageUrl()).isEqualTo(shot.getFirstFrameImageUrl());
            assertThat(fresh.getLastFrameImageUrl()).isEqualTo(shot.getLastFrameImageUrl());
        }
        var old = triage(token, f);
        assertThat(old.at("/shots/0/color").asText()).isEqualTo("GREEN");
        var rejected = restPost(token, path, chain(f, shots, "reverse", true));
        assertThat(rejected.at("/data/momentumGateStatus").asText()).isEqualTo("BLOCKED");
        assertThat(rawPost(token, f.url("attention-triage/decide"), sign(f, old)).statusCode()).isEqualTo(409);
        var current = triage(token, f);
        assertThat(current.path("previews").size()).isEqualTo(3);
        for (var shot : current.path("shots")) {
            assertThat(shot.path("color").asText()).isEqualTo("RED");
            assertThat(shot.path("reasons").toString()).contains("reverse", "动势反向");
        }
        for (var preview : current.path("previews")) {
            assertThat(preview.path("paidCreditCost").decimalValue()).isZero();
            assertThat(preview.path("defectWindowStartMs").asInt()).isZero();
        }
        long preview = current.at("/previews/0/id").asLong();
        var box = Map.of("episodeId", f.episode(), "previewId", preview, "frameTimeMs", 750,
                "defect", "MOMENTUM_REVERSE", "box", List.of(.1, .2, .3, .4));
        var lease = SupervisionTestActor.as(owner.getId(), () -> leases.acquire(f.project(), List.of(new TargetLeaseService.LeaseTarget(
                TargetKinds.STORYBOARD_SCENE, f.scene())), "director", "editing", 60, "调整场次")).getFirst();
        var redline = f.url("canvas-redline/to-prescription");
        var other = fixture(user(), 1);
        projectMemberMapper.insert(ProjectMember.builder().projectId(other.project()).userId(owner.getId()).role(3).build());
        ObjectNode foreignBox = mapper.valueToTree(box);
        foreignBox.put("episodeId", other.episode());
        assertThat(rawPost(token, other.url("canvas-redline/to-prescription"), foreignBox).statusCode()).isEqualTo(403);
        assertThat(rawPost(token, redline, box).statusCode()).isEqualTo(409);
        assertThat(strips.selectById(row.path("id").asLong()).getRenderedSequenceMediaId()).isNotNull();
        SupervisionTestActor.as(owner.getId(), () -> leases.release(f.project(), lease.leaseToken(), "director"));
        var plan = restPost(token, redline, box).path("data");
        assertThat(annotations.selectById(plan.path("linkedAnnotationId").asLong()).getFrameTimestampMs()).isEqualTo(750);
        assertThat(surgeryPlanMapper.selectById(plan.path("compiledL15PlanId").asLong()).getKeepRangesJson()).contains("750");
        assertThat(plan.path("compiledMangaFxId").asLong()).isPositive();
        assertThat(strips.selectList(Wrappers.<ActionSequenceStripEntity>lambdaQuery()
                .eq(ActionSequenceStripEntity::getProjectId, f.project()))).hasSize(2).allSatisfy(strip -> {
                    assertThat(strip.getMomentumGateStatus()).isEqualTo("PENDING");
                    assertThat(strip.getRenderedSequenceMediaId()).isNull();
                });
        assertThat(rawPost(token, url(f, "action-hitstop/render"), new Render("passed", accepted.timeRemapSpec()))
                .statusCode()).isEqualTo(409);
        assertThat(ledger.selectCount(null)).isEqualTo(before);
    }

    @Test
    void oProductionReviewPinsOneSessionAndGatewayOnlyRewritesTheCopy() throws Exception {
        var owner = user();
        var f = fixture(owner, 1);
        String token = jwt(owner);
        var run = runs.createOrGetRun(f.project(), new ProductionRunRuntimeService.CreateOrGetRunRequest(
                "season", "1", "director", null), owner.getId());
        var keys = new ArrayList<String>();
        var items = new ArrayList<Asset>();
        for (int i = 0; i < 12; i++) {
            var item = Asset.builder().userId(owner.getId()).projectId(f.project()).type("character").name("角色" + i)
                    .aiPrompt("月下折扇与流苏，青衫，山门。".repeat(70)).description("日景")
                    .ownerType(1).ownerId(owner.getId()).version(0).build();
            assetMapper.insert(item);
            governanceService.transition(f.project(), TargetKinds.ASSET, item.getId(), null,
                    TargetGovernanceState.APPROVED, owner.getId(), "已通过", null, true);
            keys.add("ASSET:" + item.getId());
            items.add(item);
        }
        String review = url(f, "run/delta-review/compile");
        restPost(token, review, new Review(run.id(), null, "SCRIPT", 0, "original", false, keys, "REJECTED"));
        assertThat(rawPost(token, review, new Review(run.id(), null, "SCRIPT", 1, "other", false, keys, "PASSED"))
                .statusCode()).isEqualTo(409);
        items.getFirst().setDescription("夜景");
        assetMapper.updateById(items.getFirst());
        var delta = restPost(token, review, new Review(run.id(), null, "SCRIPT", 1, "original", false, keys, "PASSED"));
        assertThat(delta.at("/data/noiseReductionRatio").asDouble()).isGreaterThanOrEqualTo(.75);
        assertThat(mapper.readTree(delta.at("/data/unchangedPassedDigestsJson").asText()).size()).isEqualTo(11);
        var shot = emptyShot(f);
        shot.setVideoPrompt("挥剑斩击，刺杀");
        storyboardItemMapper.updateById(shot);
        String gateway = url(f, "provider-gateway/execute-or-record");
        var unauthorized = new Gateway("VIDEO", "main", "H3", "SHOT", shot.getId(), 1,
                "AUTHORIZED_TIER_FAILOVER", 100L, "secondary", "H2", null);
        assertThat(rawPost(token, gateway, unauthorized).statusCode()).isEqualTo(403);
        var audit = restPost(token, gateway, new Gateway("VIDEO", "main", "H3", "SHOT", shot.getId(), 1,
                "SAFETY_FALSE_POSITIVE_SANITIZED", 100L, "main", "H3", null)).at("/data/audit");
        var hash = MessageDigest.getInstance("SHA-256").digest(shot.getVideoPrompt().getBytes(StandardCharsets.UTF_8));
        assertThat(audit.path("originalPromptSha256").asText()).isEqualTo(HexFormat.of().formatHex(hash));
        assertThat(audit.path("sanitizedPromptCopy").asText()).contains("剑气光弧迸射");
        assertThat(storyboardItemMapper.selectById(shot.getId()).getVideoPrompt()).isEqualTo(shot.getVideoPrompt());
        assertThat(countEvents(f.project(), "PROVIDER_GATEWAY_FAILOVER_OR_SANITIZED")).isOne();
    }

    @Test
    void pSignedActionAndVerifiedRecipeForkToNewShotIdsBeforeCanonHandover() throws Exception {
        var owner = user();
        var source = fixture(owner, 7);
        var target = fixture(owner, 1);
        var token = jwt(owner);
        var shots = readyShots(owner, source);
        var anchor = shots.getLast();
        var layer = MangaFxLayerSpecEntity.builder().projectId(source.project()).shotId(anchor.getId())
                .panelLayout("TRIPLE_STEP_ZOOM").speedlineStyle("RADIAL_FOCUS")
                .impactFlashFramesJson("[{\"startFrame\":12,\"endFrame\":14,\"invert\":true}]").build();
        mangaFxMapper.insert(layer);
        var accepted = chain(source, shots, "clash", false);
        var action = restPost(token, url(source, "action-sequence/upsert-and-gate"), accepted).path("data");
        var triage = triage(token, source);
        var strip = mediaHelper.copyManagedMediaToTemp(source.project(), triage.path("greenContactStripMediaId").asText(),
                new CanvasActor(owner.getId(), null), "contact-", ".png");
        try {
            assertThat(ImageIO.read(strip.toFile()).getHeight()).isEqualTo(3 * 212);
        } finally {
            mediaHelper.deleteQuietly(strip);
        }
        var decide = source.url("attention-triage/decide");
        var denied = rawPost(token, decide, Map.of("episodeId", source.episode(), "revision",
                triage.path("revision").asText(), "decision", "SIGN_OFF_GREEN", "humanAction", false));
        assertThat(denied.statusCode()).isEqualTo(403);
        assertThat(denied.body()).contains("HUMAN_APPROVAL_REQUIRED");
        restPost(token, decide, sign(source, triage));
        assertThat(countEvents(source.project(), "ATTENTION_TRIAGE_DECIDED")).isOne();
        var promote = source.url("studio-ip-vault/promote");
        var preset = restPost(token, promote, Map.of("assetCategory", "ACTION_MANGA_PRESET",
                "sourceAssetId", layer.getId(), "vaultCode", "kick", "title", "打击顿帧")).at("/data/id").asLong();
        var dest = new ArrayList<Long>();
        for (int i = 1; i <= 3; i++) {
            var row = StoryboardItem.builder().storyboardId(target.board()).storyboardEpisodeId(target.episode())
                    .storyboardSceneId(target.scene()).sortOrder(i).shotNumber("N-" + i).content("续季").version(0).build();
            storyboardItemMapper.insert(row);
            dest.add(row.getId());
        }
        String fork = target.url("studio-ip-vault/fork");
        assertThat(rawPost(token, fork, Map.of("vaultItemId", preset, "targetId", dest.getLast(),
                "targetShotIds", List.of(shots.getFirst().getId(), dest.get(1), dest.getLast()))).statusCode()).isEqualTo(403);
        assertThat(vault.selectById(preset).getForkCount()).isZero();
        var audit = restPost(token, fork, Map.of("vaultItemId", preset, "targetId", dest.getLast(), "targetShotIds", dest));
        var manifest = mapper.readTree(audit.at("/data/inheritedManifestJson").asText());
        assertThat(manifest.at("/created/sourceActionSequenceStripId").asLong()).isEqualTo(action.path("id").asLong());
        var copy = strips.selectById(manifest.at("/created/actionSequenceStripId").asLong());
        assertThat(copy.getProjectId()).isEqualTo(target.project());
        assertThat(copy.getOrderedShotIdsJson()).isEqualTo(mapper.writeValueAsString(dest));
        assertThat(copy.getTimeRemapSpecJson()).isEqualTo(action.path("timeRemapSpecJson").asText());
        assertThat(copy.getRenderedSequenceMediaId()).isNull();
        assertThat(copy.getMomentumGateStatus()).isEqualTo("PASSED");
        var fx = mangaFxMapper.selectById(manifest.at("/created/mangaFxId").asLong());
        assertThat(fx.getShotId()).isEqualTo(dest.getLast());
        assertThat(fx.getImpactFlashFramesJson()).isEqualTo(layer.getImpactFlashFramesJson());
        var recipe = ShotRecipeEntity.builder().projectId(source.project()).title("高留存剑招")
                .genreStyleTag("武侠").sceneCategory("外景").framingScale("MS").cameraMotion("推")
                .promptSlotSkeletonJson("{}").sourceTargetKind(TargetKinds.SHOT).sourceTargetId(anchor.getId()).build();
        recipes.insert(recipe);
        retention.insert(RetentionShotAttributionEntity.builder().projectId(source.project()).episodeId(source.episode())
                .shotId(anchor.getId()).telemetryId(2L).startMs(0L).endMs(1200L).attributionClass("HIGH_HOLD")
                .linkedRecipeId(recipe.getId()).retentionDeltaPct(new BigDecimal("8.25")).build());
        var formula = restPost(token, promote, Map.of("assetCategory", "PROVEN_SHOT_RECIPE",
                "sourceAssetId", recipe.getId(), "vaultCode", "high", "title", "留存验真"));
        assertThat(formula.at("/data/provenRetentionScore").decimalValue()).isEqualByComparingTo("8.25");
        workbenchService.applyWorldStateDelta(source.project(), new WorldStateDeltaRequest(
                7, "STORYBOARD_EPISODE:" + source.episode(), "HALL", null, "HEALTHY", List.of("剑"), "夜",
                null, "INJURED", List.of(), List.of(), "CAVE", Map.of(), "黎明", true), owner.getId(), true);
        lock(source, TargetKinds.STORYBOARD_EPISODE, source.episode(), owner);
        var handover = Map.of("sourceProjectId", source.project(), "sourceFinalEpisodeId", source.episode(),
                "targetEntryEpisodeId", target.episode());
        restPost(token, target.url("season-canon/handover"), handover);
        var entry = states.selectOne(Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                .eq(WorldStateSnapshotEntity::getProjectId, target.project()));
        assertThat(entry.getBoundaryType()).isEqualTo("ENTRY");
        assertThat(entry.getInjuryStateTag()).isEqualTo("INJURED");
        assertThat(entry.getLocationSceneCode()).isEqualTo("CAVE");
        assertThat(countEvents(target.project(), "SEASON_CANON_HANDOVER_COMPLETED")).isOne();
    }

    @Test
    void replacingALockedMemberRequiresSingleUseHumanApprovalEvenWhenItLeavesTheChain() throws Exception {
        var owner = user();
        var f = fixture(owner, 1);
        var token = jwt(owner);
        var shots = new ArrayList<StoryboardItem>();
        for (int i = 1; i <= 4; i++) {
            var row = StoryboardItem.builder().storyboardId(f.board()).storyboardEpisodeId(f.episode())
                    .storyboardSceneId(f.scene()).sortOrder(i).shotNumber("B-" + i).content("追逐").version(0).build();
            storyboardItemMapper.insert(row);
            shots.add(row);
        }
        String path = url(f, "action-sequence/upsert-and-gate");
        var original = restPost(token, path, chain(f, shots.subList(0, 3), "replace", false)).path("data");
        lock(f, TargetKinds.SHOT, shots.getFirst().getId(), owner);
        var replacement = chain(f, shots.subList(1, 4), "replace", false);
        var args = mapper.createObjectNode();
        args.put("projectId", String.valueOf(f.project()));
        args.put("episodeId", String.valueOf(f.episode()));
        args.put("sequenceCode", replacement.sequenceCode());
        args.put("title", replacement.title());
        args.set("timeRemapSpec", mapper.valueToTree(replacement.timeRemapSpec()));
        var list = args.putArray("shots");
        for (var motion : replacement.shots()) {
            list.addObject().put("shotId", motion.shotId().toString()).put("phase", motion.phase())
                    .put("entryVectorDeg", motion.entryVectorDeg()).put("exitVectorDeg", motion.exitVectorDeg())
                    .put("momentumLevel", motion.momentumLevel()).put("pose", motion.pose());
        }
        var mcp = credential(f, owner);
        args.put("requestId", "remove-locked-shot");
        var call = Map.<String, Object>of("name", "fusion_action_sequence_upsert_and_gate", "arguments", args);
        assertThat(callMcpRpc(mcp, "tools/call", call).toString()).contains("HUMAN_APPROVAL_REQUIRED");
        assertThat(strips.selectById(original.path("id").asLong()).getOrderedShotIdsJson())
                .isEqualTo(original.path("orderedShotIdsJson").asText());
        var approval = governanceService.issueOverrideAuthorization(f.project(), null, TargetKinds.SHOT,
                shots.getFirst().getId(), "SINGLE_USE", owner.getId(), "批准换镜", 10);
        args.put("overrideToken", approval.getAuthToken()).put("requestId", "approved-replacement");
        assertThat(callMcpRpc(mcp, "tools/call", call).toString()).contains("PASSED");
        assertThat(storyboardItemMapper.selectById(shots.getFirst().getId()).getVideoLocked()).isTrue();
        for (int i = 0; i < list.size(); i++) {
            list.set(i, mapper.createObjectNode().put("shotId", shots.get(i).getId().toString())
                    .put("phase", replacement.shots().get(i).phase()).put("entryVectorDeg", 0)
                    .put("exitVectorDeg", 0).put("momentumLevel", 10).put("pose", "举剑"));
        }
        args.put("requestId", "replay-replacement");
        assertThat(callMcpRpc(mcp, "tools/call", call).toString()).contains("HUMAN_APPROVAL_REQUIRED");
        ObjectNode malformed = mapper.valueToTree(replacement);
        malformed.put("episodeId", f.episode() + 0.1);
        var response = rawPost(token, path, malformed);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("BAD_REQUEST");
    }

    @Test
    void simultaneousColdChainAndVaultWritesShareParentsWithoutDeadlock() throws Exception {
        var owner = user();
        var f = fixture(owner, 1);
        var source = fixture(owner, 2);
        var preset = promoteScene(source, owner, "studio");
        var token = jwt(owner);
        var shots = new ArrayList<StoryboardItem>();
        for (int i = 1; i <= 3; i++) {
            var row = StoryboardItem.builder().storyboardId(f.board()).storyboardEpisodeId(f.episode())
                    .storyboardSceneId(f.scene()).sortOrder(i).shotNumber("A-" + i).content("冷启动").version(0).build();
            storyboardItemMapper.insert(row);
            shots.add(row);
        }
        var start = new CountDownLatch(4);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var writes = new ArrayList<Future<JsonNode>>();
            for (int i = 0; i < 4; i++) {
                int writer = i;
                writes.add(pool.submit(() -> {
                    start.countDown();
                    assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                    if (writer == 0) {
                        return restPost(token, f.url("studio-ip-vault/fork"), Map.of(
                                "vaultItemId", preset, "targetId", f.scene()));
                    }
                    return restPost(token, url(f, "action-sequence/upsert-and-gate"), chain(f, shots, "cold", false));
                }));
            }
            for (var write : writes) {
                assertThat(write.get(25, TimeUnit.SECONDS).path("code").asInt()).isZero();
            }
        }
        assertThat(strips.selectCount(Wrappers.<ActionSequenceStripEntity>lambdaQuery()
                .eq(ActionSequenceStripEntity::getProjectId, f.project()))).isOne();
        assertThat(vault.selectById(preset).getForkCount()).isOne();
    }
}
