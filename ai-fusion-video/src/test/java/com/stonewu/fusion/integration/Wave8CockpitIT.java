package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.supervision.DeliverySnapshot;
import com.stonewu.fusion.entity.supervision.OrphanArtifact;
import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.phase3a.MasteredEpisodeJobEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.mapper.supervision.phase3a.MasteredEpisodeJobMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.service.supervision.SeasonAudit.Action;
import org.awaitility.Awaitility;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourceCreateCommand;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.HealthReviewBoundary.Track;
import com.stonewu.fusion.service.supervision.kernel.EpisodeBudgets;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

import static org.assertj.core.api.Assertions.*;

class Wave8CockpitIT extends CommercialSignOffSupport {
    @Autowired HealthReviewBoundary health;
    @Autowired SeasonCockpit cockpit;
    @Autowired CockpitExceptions stream;
    @Autowired SeasonAudit audit;
    @Autowired DirectorAuditLog calls;
    @Autowired EpisodeBudgets budgets;
    @Autowired ResourceCommandService commands;
    @Autowired StoryboardMutationGateway gateway;
    @Autowired TransactionTemplate tx;

    @ParameterizedTest
    @ValueSource(strings = {"CREATE", "PROJECT", "SCRIPT"})
    void contentCommandsEscalateAndRecordSource(String source) {
        login(owner);
        var context = ResourceCommandContext.user(actor, null);
        var receipt = commands.execute(new ResourceCreateCommand(UUID.randomUUID().toString(), CanvasValueType.PROJECT,
                null, mapper.createObjectNode().put("name", source.equals("CREATE") ? "藥 食同源" : "灯下")), context);
        long id = receipt.result().required("id").longValue();
        if (!source.equals("CREATE")) {
            var target = receipt.changes().stream().filter(c -> c.resourceType().name().equals(source)).findFirst().orElseThrow();
            commands.patch(new ResourcePatchCommand(UUID.randomUUID().toString(), target.resourceType(),
                    target.resourceId(), target.version(), mapper.createObjectNode()
                    .put(source.equals("SCRIPT") ? "storySynopsis" : "description", "治_療疾 病")), context);
        }
        var result = health.status(id);
        assertThat(result.complianceTrack()).isEqualTo(Track.ENTERPRISE_COMPLIANCE);
        assertThat(result.escalation().source()).isEqualTo(source.equals("CREATE") ? "PROJECT" : source);
        assertThat(result.escalation().matchedTerms()).isNotEmpty();
        assertThatThrownBy(() -> health.switchTrack(id, Track.SOLO_CREATOR)).extracting("code").isEqualTo(409);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ASSET", "ASSET_ITEM"})
    void assetWritesImmediatelyEscalate(String source) {
        login(owner);
        var context = ResourceCommandContext.user(actor, null);
        var fields = mapper.createObjectNode().put("type", "character")
                .put("name", source.equals("ASSET") ? "降糖特效药专家" : "小林");
        var parent = commands.execute(new ResourceCreateCommand(UUID.randomUUID().toString(), CanvasValueType.ASSET,
                f.project(), fields), context).result();
        if (source.equals("ASSET_ITEM")) {
            commands.execute(new ResourceCreateCommand(UUID.randomUUID().toString(), CanvasValueType.ASSET_ITEM,
                    f.project(), mapper.createObjectNode().put("assetId", parent.required("id").longValue())
                    .put("parentVersion", parent.required("version").intValue()).put("name", "降糖特效药专家")), context);
        }
        assertThat(projectMapper.selectById(f.project()).getHealthReviewRequired()).isTrue();
        assertThat(health.status(f.project()).escalation().source()).isEqualTo(source);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ASSET", "ASSET_ITEM", "DELIVERY"})
    void committedReviewEvidenceSurvivesRejectedDelivery(String source) {
        login(owner);
        var asset = Asset.builder().projectId(f.project()).ownerType(1).ownerId(owner.getId())
                .userId(owner.getId()).type("character").name(source.equals("ASSET") ? "降糖特效药专家" : "小林").build();
        assetMapper.insert(asset);
        if (source.equals("ASSET_ITEM")) {
            labelContext.getBean(AssetItemMapper.class).insert(AssetItem.builder().assetId(asset.getId())
                    .name("降糖特效药专家").itemType("variant").build());
        }
        String cut = source.equals("DELIVERY") ? "降糖特效药专家" : "山路";
        assertThatThrownBy(() -> tx.executeWithoutResult(t -> health.requireBinding(f.project(), cut, true)))
                .extracting("code").isEqualTo(409);
        assertThat(projectMapper.selectById(f.project()).getHealthReviewRequired()).isTrue();
        var status = health.status(f.project());
        assertThat(status.autoEscalated()).isTrue();
        assertThat(status.escalation().source()).isEqualTo(source.equals("DELIVERY") ? source : "RECHECK");
        assertThatThrownBy(() -> health.switchTrack(f.project(), Track.SOLO_CREATOR)).extracting("code").isEqualTo(409);
    }

    @Test
    void rejectedFreezeRollsBackBusinessWritesButKeepsDeliveryEscalation() throws Exception {
        login(owner);
        var row = shot(f, 1, video(1));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            // 音效只随交付快照送审，项目正文复扫不包含此字段。
            row.setSoundEffect("治疗");
            storyboardItemMapper.updateById(row);
            delivery.freeze(f.project(), f.episode(), run, null);
        })).extracting("code", "errorCode").containsExactly(409, "DELIVERY_QC_BLOCKED");
        assertThat(storyboardItemMapper.selectById(row.getId()).getSoundEffect()).isNull();
        assertThat(frozen.exists(Wrappers.<DeliverySnapshot>lambdaQuery()
                .eq(DeliverySnapshot::getEpisodeId, f.episode()))).isFalse();
        assertThat(projectMapper.selectById(f.project()).getHealthReviewRequired()).isTrue();
        var evidence = health.status(f.project()).escalation();
        assertThat(evidence.source()).isEqualTo("DELIVERY");
        assertThat(evidence.matchedTerms()).contains("治疗");
    }

    @ParameterizedTest
    @ValueSource(strings = {"require", "master", "sign", "publish", "release", "validateArtifact"})
    void rejectedBindingCommitsInvalidationAndQuarantinesArtifacts(String action) throws Exception {
        login(owner);
        String media = video(1);
        var row = shot(f, 1, media);
        long project = f.project();
        long episode = f.episode();
        var ticket = delivery.freeze(project, episode, run, null);
        row.setVideoPrompt("治疗");
        storyboardItemMapper.updateById(row);
        if ("validateArtifact".equals(action)) {
            assertThat(delivery.validateArtifact(project, episode, ticket, null, media)).isFalse();
            var orphan = orphans.selectOne(Wrappers.<OrphanArtifact>lambdaQuery()
                    .eq(OrphanArtifact::getDeliverySnapshotId, ticket.deliverySnapshotId()));
            assertThat(mapper.readTree(orphan.getMediaJson()).path("media").asText()).isEqualTo(media);
        } else {
            assertThatThrownBy(() -> {
                switch (action) {
                    case "require" -> delivery.require(project, episode, ticket, null);
                    case "master" -> delivery.master(project, episode);
                    case "sign" -> delivery.sign(project, episode, ticket, null, owner.getId());
                    case "publish" -> delivery.publish(project, episode, ticket, null, media);
                    case "release" -> delivery.release(project, episode, media, ticket);
                    default -> throw new AssertionError(action);
                }
            }).isInstanceOf(DeliverySnapshotService.Stale.class).extracting("code").isEqualTo(409);
        }
        assertThat(frozen.selectById(ticket.deliverySnapshotId()).getStatus()).isEqualTo("INVALIDATED");
        assertThat(health.status(project).escalation().source()).isEqualTo("RECHECK");
    }

    @Test
    void readOnlyBindingForMissingProjectReportsNotFound() {
        assertThatThrownBy(() -> health.requireBinding(Long.MAX_VALUE, "山路", false))
                .extracting("code", "errorCode").containsExactly(404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void manualEnterpriseRequiresRulePackBeforeBatchAndReportsException() throws Exception {
        login(owner);
        var status = health.switchTrack(f.project(), Track.ENTERPRISE_COMPLIANCE);
        String base = "/api/supervision/projects/" + f.project() + "/cockpit/";
        var rejected = rawPost(jwt(owner), base + "decisions", Map.of("action", "APPROVE_AND_LOCK",
                "scopeIds", List.of(Map.of("id", 1, "expectedVersion", 0, "targetVersion", status.targetVersion(),
                        "dependencyDigest", status.dependencyDigest()))));
        assertThat(rejected.statusCode()).isEqualTo(409);
        assertThat(rejected.body()).contains("COMPLIANCE_RULE_PACK_REQUIRED");
        var list = rawRequest(jwt(owner), "GET", base + "exceptions", Map.of());
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(list.body()).contains("COMPLIANCE_RULE_PACK_REQUIRED", "HARD_RED_COMPLIANCE_VIOLATION");
    }

    @Test
    void noHealthRequiresOnlyShowrunnerAndAgentCannotForgeOfficer() throws Exception {
        login(owner);
        shot(f, 1, video(3));
        assertThat(health.status(f.project()).requiredGates()).containsExactly("SHOWRUNNER");
        assertThat(health.switchTrack(f.project(), Track.ENTERPRISE_COMPLIANCE).autoEscalated()).isFalse();
        assertThat(health.switchTrack(f.project(), Track.SOLO_CREATOR).complianceTrack()).isEqualTo(Track.SOLO_CREATOR);
        assertThat(director().snapshotDigest()).hasSize(64);
        var agent = new ExecutionPrincipal(owner.getId(), null, "agent");
        assertThatThrownBy(() -> PrincipalScope.runWith(agent, null, () -> health.decide(f.project(),
                new HealthReviewBoundary.Decision(HealthReviewBoundary.Ruling.CLEAR, 0, "forged"))))
                .extracting("code").isEqualTo(403);
    }

    @Test
    void httpEnforcesTheAuthenticatedRoleAndReturnsTheDowngradeConflict() throws Exception {
        login(owner);
        var row = emptyShot(f);
        tx.executeWithoutResult(status -> gateway.revise(f.project(), row.getId(), row.getVersion(),
                Map.of("dialogue", "藥 食同源"), owner.getId()));
        String base = "/api/supervision/projects/" + f.project() + "/cockpit/";
        var pulse = rawRequest(jwt(owner), "GET", base + "pulse", Map.of());
        assertThat(pulse.statusCode()).isEqualTo(200);
        var status = mapper.readTree(pulse.body()).at("/data/compliance");
        assertThat(status.path("autoEscalated").asBoolean()).isTrue();
        var denied = rawPost(jwt(owner), base + "compliance/biofood-cso", Map.of("decision", "CLEAR",
                "targetVersion", status.path("targetVersion").intValue(),
                "dependencyDigest", status.path("dependencyDigest").asText(), "roleCode", "BIOFOOD_CSO"));
        assertThat(denied.statusCode()).isEqualTo(403);
        var downgrade = rawRequest(jwt(owner), "PUT", base + "compliance", Map.of("track", "SOLO_CREATOR"));
        assertThat(downgrade.statusCode()).isEqualTo(409);
        assertThat(downgrade.body()).contains("COMPLIANCE_DOWNGRADE_FORBIDDEN");
    }

    @Test
    void directPromptAndIndirectContentAreCheckedBeforeFreeze() throws Exception {
        login(owner);
        var row = shot(f, 1, video(3));
        row.setVideoPrompt("功_效");
        storyboardItemMapper.updateById(row);
        assertThatThrownBy(this::director).extracting("code").isEqualTo(409);
        assertThat(projectMapper.selectById(f.project()).getHealthReviewRequired()).isTrue();
        assertThat(health.status(f.project()).escalation().source()).isEqualTo("RECHECK");
    }

    @Test
    void promptMutationLeavesEvidenceEvenAfterRemoval() {
        login(owner);
        var row = emptyShot(f);
        tx.executeWithoutResult(status -> gateway.revise(f.project(), row.getId(), row.getVersion(),
                Map.of("video_prompt", "醫，療宣稱"), owner.getId()));
        assertThat(health.status(f.project()).escalation().source()).isEqualTo("SHOT");
    }

    @Test
    void longHeroReelSupportsCockpitRepairWithoutInvalidatingFrozenDelivery() throws Exception {
        login(owner);
        String media = video(3);
        var red = shot(f, 1, media);
        var hero = shot(f, 2, video(100));
        var ticket = delivery.freeze(f.project(), f.episode(), run, null);
        labelContext.getBean(ShotTierRoutingPlanMapper.class).insert(ShotTierRoutingPlanEntity.builder()
                .projectId(f.project()).episodeId(f.episode()).shotId(hero.getId()).shotTier("S_HERO")
                .shotArchetype("CLIMAX_ACTION").selectedModelCode("H3").selectedGenerationMode("FIRST_LAST_FRAME_FLF")
                .dialectFamily("STRUCTURED_8SLOT_H3").budgetPoolTarget("PRODUCTION_POOL").build());
        critics.insert(VlmCriticReportEntity.builder().projectId(f.project()).targetKind(TargetKinds.SHOT)
                .targetId(red.getId()).mediaResourceId(media).providerMode("LOCAL_DETERMINISTIC")
                .overallScore(30).verdict("SELF_HEAL_REQUIRED")
                .defectFramesJson(mapper.writeValueAsString(List.of(Map.of(
                        "timestampSec", 2.85, "code", "IDENTITY_BLEED")))).build());
        String base = "/api/supervision/projects/" + f.project() + "/cockpit/repairs/";
        var preview = restPost(jwt(owner), base + "preview", Map.of("episodeId", f.episode())).path("data");
        assertThat(preview.path("amberReelDurationMs").asLong()).isGreaterThan(99000);
        long id = preview.at("/previews/0/id").asLong();
        assertThat(id).isPositive();
        var plan = restPost(jwt(owner), base + "redline", Map.of("episodeId", f.episode(), "previewId", id,
                "frameTimeMs", 2500, "defect", "IDENTITY_BLEED", "box", List.of(.1, .2, .3, .4)));
        long planId = plan.at("/data/compiledL15PlanId").asLong();
        assertThat(planId).isPositive();
        var response = restPost(jwt(owner), base + "submit", Map.of("episodeId", f.episode(), "previewId", id,
                "revision", preview.path("revision").asText(), "decision", "AUTHORIZE_PAID_L15", "humanAction", true));
        assertThat(response.at("/data/previews/0/humanDecision").asText()).isEqualTo("AUTHORIZE_PAID_L15");
        Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(surgeryPlanMapper.selectById(planId).getStatus()).isEqualTo("REVIEW_REQUIRED"));
        assertThat(frozen.selectById(ticket.deliverySnapshotId()).getStatus()).isEqualTo("FROZEN");
    }

    private List<SeasonAudit.EpisodeAudit> deliveredEpisodes() throws Exception {
        return deliveredEpisodes(run);
    }

    private List<SeasonAudit.EpisodeAudit> deliveredEpisodes(Long productionRun) throws Exception {
        login(owner);
        var ep = StoryboardEpisode.builder().storyboardId(f.board()).episodeNumber(2).title("山路").version(0).build();
        storyboardEpisodeMapper.insert(ep);
        var scene = StoryboardScene.builder().storyboardId(f.board()).episodeId(ep.getId())
                .sceneNumber("S2").sceneHeading("山门").version(0).build();
        storyboardSceneMapper.insert(scene);
        String media = video(1);
        for (var target : List.of(f, new Fixture(f.project(), ep.getId(), scene.getId(), f.board()))) {
            shot(target, 1, media);
            var ticket = delivery.freeze(f.project(), target.episode(), productionRun, null);
            var snapshot = frozen.selectById(ticket.deliverySnapshotId());
            snapshot.setStatus("DELIVERED");
            frozen.updateById(snapshot);
            labelContext.getBean(MasteredEpisodeJobMapper.class).insert(MasteredEpisodeJobEntity.builder()
                    .projectId(f.project()).episodeId(target.episode()).status("COMPLETED").qcPassed(1)
                    .durationMs(1000).masteredVideoMediaId(media).createdAt(LocalDateTime.now()).actorId(owner.getId())
                    .requestJson(mapper.writeValueAsString(Map.of("ticket", ticket))).build());
        }
        return audit.export(f.project()).episodes();
    }

    private void blind(SeasonAudit.EpisodeAudit episode, Action action) {
        var review = episode.review();
        audit.record(f.project(), episode.episodeId(), new SeasonAudit.Event(action, review.jobId(), review.digest(), 1.0));
    }

    @Test
    void blindAbortIsAuditedAndRequiresAFreshFullViewingAcrossProjects() throws Exception {
        var episodes = deliveredEpisodes();
        var first = episodes.getFirst();
        var second = episodes.getLast();
        var projectA = f;
        blind(first, Action.BLIND_START);
        String base = "/api/supervision/projects/" + f.project() + "/cockpit/";
        var abort = rawPost(jwt(owner), base + "episodes/" + first.episodeId() + "/events",
                Map.of("action", "BLIND_ABORT", "jobId", first.review().jobId(), "digest", first.review().digest()));
        assertThat(abort.statusCode()).as(abort.body()).isEqualTo(200);
        var response = rawRequest(jwt(owner), "GET", base + "audit", Map.of());
        var exported = mapper.readTree(response.body()).required("data");
        assertThat(exported.required("reviewed").asInt()).isZero();
        assertThat(exported.at("/episodes/0/review/status").asText()).isEqualTo("PENDING");
        var last = exported.required("chain").get(exported.required("chain").size() - 1);
        assertThat(last.required("operation").asText()).startsWith("BLIND_ABORT_");
        assertThat(last.required("actorId").asLong()).isEqualTo(owner.getId());
        assertThat(last.required("subjectId").asLong()).isEqualTo(first.episodeId());
        assertThatThrownBy(() -> blind(first, Action.BLIND_SIGN)).extracting("code").isEqualTo(409);
        blind(second, Action.BLIND_START);
        f = fixture(owner, 1);
        var projectB = f;
        var other = deliveredEpisodes(null).getFirst();
        assertThatThrownBy(() -> blind(other, Action.BLIND_START)).extracting("code").isEqualTo(409);
        f = projectA;
        blind(second, Action.BLIND_ABORT);
        f = projectB;
        blind(other, Action.BLIND_START);
        blind(other, Action.BLIND_ABORT);
        f = projectA;
        long restarted = System.nanoTime();
        blind(first, Action.BLIND_START);
        assertThatThrownBy(() -> blind(first, Action.BLIND_SIGN)).extracting("code").isEqualTo(400);
        Awaitility.await().pollInSameThread().atMost(Duration.ofSeconds(5)).ignoreException(SupervisionException.class)
                .untilAsserted(() -> blind(first, Action.BLIND_SIGN));
        assertThat(Duration.ofNanos(System.nanoTime() - restarted)).isGreaterThanOrEqualTo(Duration.ofSeconds(1));
        assertThat(audit.export(f.project()).reviewed()).isOne();
    }

    @Test
    void blindAbortRejectsMissingWrongEpisodeAndOtherReviewerWithoutUnlocking() throws Exception {
        var episodes = deliveredEpisodes();
        var first = episodes.getFirst();
        var second = episodes.getLast();
        assertThatThrownBy(() -> blind(first, Action.BLIND_ABORT)).extracting("code").isEqualTo(409);
        blind(first, Action.BLIND_START);
        assertThatThrownBy(() -> blind(second, Action.BLIND_ABORT)).extracting("code").isEqualTo(409);
        var other = user();
        projectMemberMapper.insert(ProjectMember.builder().projectId(f.project()).userId(other.getId()).role(2).build());
        login(other);
        assertThatThrownBy(() -> blind(first, Action.BLIND_ABORT)).extracting("code").isEqualTo(409);
        login(owner);
        assertThatThrownBy(() -> blind(second, Action.BLIND_START)).extracting("errorCode")
                .isEqualTo("BLIND_REVIEW_IN_PROGRESS");
        blind(first, Action.BLIND_ABORT);
        assertThatThrownBy(() -> blind(first, Action.BLIND_ABORT)).extracting("code").isEqualTo(409);
    }

    @Test
    void concurrentBlindStartsSerializeAndRequireTheSumOfBothDurations() throws Exception {
        var episodes = deliveredEpisodes();
        var start = new CyclicBarrier(2);
        long before = System.nanoTime();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = episodes.stream().map(ep -> workers.submit(() -> {
                login(owner);
                try {
                    start.await(5, TimeUnit.SECONDS);
                    blind(ep, Action.BLIND_START);
                    return true;
                } catch (SupervisionException failure) {
                    assertThat(failure.getCode()).isEqualTo(409);
                    assertThat(failure.getErrorCode()).isEqualTo("BLIND_REVIEW_IN_PROGRESS");
                    return false;
                } finally {
                    logout();
                }
            })).toList();
            boolean first = results.getFirst().get(10, TimeUnit.SECONDS);
            assertThat(results.getLast().get(10, TimeUnit.SECONDS)).isNotEqualTo(first);
            var active = first ? episodes.getFirst() : episodes.getLast();
            var next = first ? episodes.getLast() : episodes.getFirst();
            assertThatThrownBy(() -> blind(active, Action.BLIND_SIGN)).extracting("code").isEqualTo(400);
            Awaitility.await().pollInSameThread().atMost(Duration.ofSeconds(5)).ignoreException(SupervisionException.class)
                    .untilAsserted(() -> blind(active, Action.BLIND_SIGN));
            blind(next, Action.BLIND_START);
            Awaitility.await().pollInSameThread().atMost(Duration.ofSeconds(5)).ignoreException(SupervisionException.class)
                    .untilAsserted(() -> blind(next, Action.BLIND_SIGN));
        }
        assertThat(Duration.ofNanos(System.nanoTime() - before)).isGreaterThanOrEqualTo(Duration.ofSeconds(2));
        assertThat(audit.export(f.project()).reviewed()).isEqualTo(2);
    }

    @Test
    void differentReviewersCanStartDifferentEpisodes() throws Exception {
        var episodes = deliveredEpisodes();
        var other = user();
        projectMemberMapper.insert(ProjectMember.builder().projectId(f.project()).userId(other.getId()).role(2).build());
        blind(episodes.getFirst(), Action.BLIND_START);
        login(other);
        blind(episodes.getLast(), Action.BLIND_START);
        assertThat(audit.export(f.project()).chain()).filteredOn(e -> e.getOperation().startsWith("BLIND_START_"))
                .extracting("actorId").containsExactly(owner.getId(), other.getId());
    }

    @Test
    void allTenEpisodesKeepEveryExceptionAndEveryCharacterSample() throws Exception {
        login(owner);
        var cast = Asset.builder().projectId(f.project()).ownerType(1).ownerId(owner.getId())
                .userId(owner.getId()).type("character").name("小林").build();
        assetMapper.insert(cast);
        var item = AssetItem.builder().assetId(cast.getId()).name("雨衣").itemType("character").build();
        labelContext.getBean(AssetItemMapper.class).insert(item);
        var limits = new TreeMap<Integer, Integer>();
        for (int i = 1; i <= 10; i++) {
            limits.put(i, 5);
            var target = f;
            if (i > 1) {
                var ep = StoryboardEpisode.builder().storyboardId(f.board()).episodeNumber(i).title("山路").version(0).build();
                storyboardEpisodeMapper.insert(ep);
                var scene = StoryboardScene.builder().storyboardId(f.board()).episodeId(ep.getId())
                        .sceneNumber("S" + i).sceneHeading("山门").version(0).build();
                storyboardSceneMapper.insert(scene);
                target = new Fixture(f.project(), ep.getId(), scene.getId(), f.board());
            }
            for (int j = 1; j <= 4; j++) {
                var row = shot(target, j, UUID.randomUUID().toString());
                row.setCharacterIds("[" + item.getId() + "]");
                storyboardItemMapper.updateById(row);
            }
        }
        budgets.allocate(f.project(), limits);
        var pulse = cockpit.pulse(f.project());
        assertThat(pulse.episodes()).hasSize(10);
        assertThat(pulse.billing().conserved()).isTrue();
        assertThat(pulse.billing().remaining()).isEqualTo(50);
        assertThat(stream.list(f.project(), null, "HARD_RED", DeliveryQuality.HARD_RED_MISSING_SHOT, "OPEN")).hasSize(40);
        assertThat(stream.list(f.project(), f.episode(), "HARD_RED", null, null)).hasSize(4);
        assertThat(stream.wall(f.project()).getFirst().samples()).hasSize(40);
        for (int i = 0; i < 81; i++) {
            calls.externalCall(f.project(), actor);
        }
        calls.externalCall(f.project(), new CanvasActor(user().getId(), null));
        var result = audit.export(f.project());
        assertThat(result.externalMcpCalls()).isEqualTo(81);
        assertThat(result.mcpWithinLimit()).isFalse();
        assertThat(result.episodes()).hasSize(10);
        assertThat(result.allTenReviewed()).isFalse();
    }
}
