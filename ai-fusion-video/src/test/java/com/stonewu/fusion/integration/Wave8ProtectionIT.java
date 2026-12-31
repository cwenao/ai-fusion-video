package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.service.supervision.MediaPrecheckService;
import java.math.BigDecimal;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService.ReportOutcomeRequest;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService.ClassifyAndRouteRequest;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService;
import java.util.ArrayList;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.mapper.supervision.SelfHealCandidateMapper;
import com.stonewu.fusion.entity.supervision.SelfHealCandidate;
import com.stonewu.fusion.entity.supervision.phase2b.RepairPinpointAnnotationEntity;
import java.util.Set;
import com.stonewu.fusion.service.supervision.phase5a.ProviderHealthWindow;
import com.stonewu.fusion.service.generation.transport.GenerationProviderFailure;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.ChargeReservation;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ScreeningRoomNoteEntity;
import com.stonewu.fusion.mapper.supervision.ChargeReservationMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ScreeningRoomNoteMapper;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.CanvasHotSplice;
import com.stonewu.fusion.service.supervision.CritiqueRulePromotionService;
import com.stonewu.fusion.service.supervision.DeliveryQuality;
import com.stonewu.fusion.service.supervision.RenderTracks;
import com.stonewu.fusion.service.supervision.SubtitleOcrVerifier.Reading;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.Intent;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService.MasterRenderRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.*;

@TestPropertySource(properties = {"afv.burn-rate.hourly-units=50", "afv.blast-radius.max-episodes=0"})
class Wave8ProtectionIT extends SupervisionWave72Support {
    @Autowired ProviderHealthWindow health;
    @Autowired ChargeLedgerService charges;
    @Autowired ChargeReservationMapper ledger;
    @Autowired ScreeningRoomNoteMapper notes;
    @Autowired CritiqueRulePromotionService rules;
    @Autowired CanvasHotSplice splice;
    @Autowired VlmCriticReportMapper reports;

    private Intent intent(int units) {
        var id = UUID.randomUUID().toString();
        return new Intent(f.project(), run, 1L, id, "shot:" + id, "VIDEO", units, owner.getId());
    }

    private MasterRenderRequest signed() {
        var ticket = delivery.freeze(f.project(), f.episode(), run, null);
        delivery.sign(f.project(), f.episode(), ticket, null, actor.userId());
        return new MasterRenderRequest(f.episode(), null, null, null, null, false, null, null);
    }

    @Test
    void burnRate() throws Exception {
        shot(f, 1, video(3));
        var job = mastering.renderMasteredEpisode(f.project(), signed(), actor, true);
        long free = health.routingCost(f.project(), "B", Set.of(), 2);
        assertThat(health.routingCost(f.project(), "A", Set.of(1L), 1)).isLessThan(free);
        assertThat(health.routingCost(f.project(), "A", Set.of(1L), 2)).isGreaterThan(free);
        for (long code : List.of(429L, 503L)) {
            health.outcome(code, GenerationProviderFailure.http((int) code, "", "30"));
            assertThat(health.available(code)).isFalse();
        }
        var order = intent(50);
        charges.reserve(order, null);
        charges.begin(order.submissionKey());
        charges.accepted(order.submissionKey());
        assertThatThrownBy(() -> charges.reserve(intent(1), null))
                .extracting("errorCode").isEqualTo("BURN_RATE_BREAKER_TRIPPED");
        var alert = eventOutboxMapper.selectOne(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, f.project())
                .eq(EventOutboxEntity::getEventType, "CROSS_EPISODE_CIRCUIT_TRIPPED")
                .eq(EventOutboxEntity::getAggregateKind, "project"));
        var payload = mapper.readTree(alert.getPayloadJson());
        assertThat(payload.required("reason").asText()).isEqualTo("BURN_RATE_BREAKER_TRIPPED");
        assertThat(payload.required("spent").asLong()).isEqualTo(50);
        assertThat(payload.required("quote").asLong()).isOne();
        assertThat(RenderAwait.complete(mastering, f.project(), f.episode(), job.id()).qcPassed()).isTrue();
        ledger.update(null, Wrappers.<ChargeReservation>lambdaUpdate()
                .eq(ChargeReservation::getSubmissionKey, order.submissionKey())
                .set(ChargeReservation::getCreatedAt, ledger.reservationTime().minusHours(3)));
        var settled = charges.settle(f.project(), order.submissionKey(),
                new ChargeLedgerService.Bill(UUID.randomUUID().toString(), 50, "CHARGED"));
        assertThat(settled.getStatus()).isEqualTo("SETTLED");
        assertThat(settled.getUpdatedAt()).isAfter(settled.getCreatedAt().plusHours(2));
        assertThat(ledger.hourlyUnits(f.project(), null)).isZero();
        var fresh = intent(50);
        assertThat(charges.reserve(fresh, null).getStatus()).isEqualTo("RESERVED");
        assertThatThrownBy(() -> charges.reserve(intent(1), null))
                .extracting("errorCode").isEqualTo("BURN_RATE_BREAKER_TRIPPED");
        charges.releaseUnsent(fresh.submissionKey());
    }

    @Test
    void unrestricted() throws Exception {
        var shot = shot(f, 9, video(3));
        shot.setShotType("中近景");
        shot.setDialogue("等一下");
        storyboardItemMapper.updateById(shot);
        var router = labelContext.getBean(ModelTierCapabilityRouterService.class);
        var plan = router.classifyAndRouteShot(f.project(), new ClassifyAndRouteRequest(f.episode(), shot.getId(),
                "B_TRANSITION", null, 9, 5, true, 1, null, null, List.of(), null, 3.0, true, Map.of()));
        assertThat(plan.selectedModelCode()).isEqualTo("H3_STANDARD");
        assertThat(plan.selectedGenerationMode()).isEqualTo("FIRST_FRAME_I2V");
        var fault = new ReportOutcomeRequest(shot.getId(), "TIMEOUT", "超时", Map.of());
        assertThat(router.reportRouteOutcomeAndFallback(f.project(), fault, owner.getId()).plan().selectedModelCode())
                .isEqualTo("H3_LITE");
        assertThatThrownBy(() -> router.reportRouteOutcomeAndFallback(f.project(), fault, owner.getId()))
                .extracting("code", "errorCode").containsExactly(409, "LIPSYNC_REQUIRED");
    }

    @Test
    void tracks() throws Exception {
        String video = video(3);
        var first = shot(f, 1, video);
        var second = shot(f, 2, video);
        first.setShotType("中近景");
        first.setDialogue("开门");
        assertThatThrownBy(() -> RenderTracks.requireCloud(first)).extracting("errorCode").isEqualTo("LIPSYNC_REQUIRED");
        first.setShotType("远景");
        RenderTracks.requireCloud(first);
        var before = splice.render(f.project(), f.episode(), second.getId(), video, actor);
        assertThat(before.frames()).isEqualTo(144);
        var path = mediaHelper.copyManagedMediaToTemp(f.project(), video(4), actor, "local-track-", ".mp4");
        String replacement;
        try {
            replacement = mediaHelper.ingestGuide(f.project(), path, "layered.mp4", "video/mp4", "p3b-25d-" + second.getId(),
                    actor, ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
        } finally {
            Files.deleteIfExists(path);
        }
        second.setVideoUrl(MediaReference.of(replacement));
        storyboardItemMapper.updateById(second);
        var after = splice.render(f.project(), f.episode(), second.getId(), replacement, actor);
        assertThat(after.cacheHits()).isOne();
        assertThat(after.mediaId()).isNotBlank();
        var job = mastering.renderMasteredEpisode(f.project(), signed(), actor, true);
        var done = RenderAwait.complete(mastering, f.project(), f.episode(), job.id());
        assertThat(done.qcDetail()).containsEntry("cloudVideoDurationMs", 3000)
                .containsEntry("bTier25dDurationMs", 3000).containsEntry("cloudVideoRatio", .5)
                .containsEntry("bTier25dRatio", .5);
        assertThat(frozen.selectById(mapper.valueToTree(done.qcDetail()).at("/deliverySnapshot/deliverySnapshotId")
                .asLong()).getShotTargetsJson()).contains("CLOUD_SYNC_VIDEO", "B_TIER_LAYERED_25D", "bTier25dRatio");
    }

    @Test
    void quality() throws Exception {
        var source = video(3);
        var shot = shot(f, 1, source);
        var report = review(shot, source);
        assertThat(report.verdict()).isNotEqualTo("PASS");
        for (var grade : DeliveryQuality.values()) {
            if (!grade.hard() && grade != DeliveryQuality.SOFT_YELLOW_AESTHETIC) {
                continue;
            }
            reports.update(null, Wrappers.<VlmCriticReportEntity>lambdaUpdate()
                    .eq(VlmCriticReportEntity::getId, report.id()).set(VlmCriticReportEntity::getProviderMode, "REMOTE_VISION")
                    .set(VlmCriticReportEntity::getEvidenceGrade, "REAL_VLM_AUDIO")
                    .set(VlmCriticReportEntity::getVerdict, "PASS")
                    .set(VlmCriticReportEntity::getSignalMetricsJson, mapper.writeValueAsString(Map.of("deliveryQuality", grade))));
            if (grade.hard()) {
                assertThatThrownBy(() -> delivery.freeze(f.project(), f.episode(), run, null))
                        .extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
            } else {
                assertThat(delivery.freeze(f.project(), f.episode(), run, null)).isNotNull();
            }
        }
        var text = new Reading("开门", .99);
        assertThat(DeliveryQuality.dialogue("开门！", Optional.of("开门"), text)).isEqualTo(DeliveryQuality.PASS);
        assertThat(DeliveryQuality.dialogue("开门", Optional.of("关门"), text))
                .isEqualTo(DeliveryQuality.HARD_RED_IDENTITY_OR_VOICE_MISMATCH);
        assertThat(DeliveryQuality.dialogue("关门", Optional.of("关门"), text))
                .isEqualTo(DeliveryQuality.HARD_RED_SUBTITLE_DEFECT);
        assertThat(DeliveryQuality.dialogue("开门", Optional.empty(), text))
                .isEqualTo(DeliveryQuality.QC_UNVERIFIED_DEGRADED);
        shot.setDialogue("开门");
        storyboardItemMapper.updateById(shot);
        var job = mastering.renderMasteredEpisode(f.project(), signed(), actor, true);
        var done = RenderAwait.complete(mastering, f.project(), f.episode(), job.id());
        assertThat(done.qcPassed()).isFalse();
        assertThat(done.qcDetail()).containsEntry("dialogueQuality", "QC_UNVERIFIED_DEGRADED");
        var degraded = labelContext.getBean(MediaPrecheckService.class).runPrecheck(
                new MediaPrecheckService.PrecheckRequest(f.project(), "shot", shot.getId(), source, null,
                        3.0, "开门", null, true, actor.userId()), actor);
        assertThat(degraded.defectCodes()).isEmpty();
        assertThat(degraded.passed()).isFalse();
        assertThatThrownBy(() -> delivery.freeze(f.project(), f.episode(), run, null))
                .extracting("details").isEqualTo(Map.of("quality", "QC_UNVERIFIED_DEGRADED"));
    }

    @Test
    void rules() throws Exception {
        var clip = video(3);
        var locked = shot(f, 1, clip);
        var frozenTicket = delivery.freeze(f.project(), f.episode(), run, null);
        var ep = StoryboardEpisode.builder().storyboardId(f.board()).episodeNumber(2).title("后续").version(0).build();
        storyboardEpisodeMapper.insert(ep);
        var scene = StoryboardScene.builder().storyboardId(f.board()).episodeId(ep.getId())
                .sceneNumber("S2").sceneHeading("山门").version(0).build();
        storyboardSceneMapper.insert(scene);
        var next = shot(new Fixture(f.project(), ep.getId(), scene.getId(), f.board()), 2, clip);
        var note = ScreeningRoomNoteEntity.builder().projectId(f.project()).episodeId(f.episode())
                .directorComment("保持暖光").actionType("ROUTE_REPAIR").build();
        notes.insert(note);
        var url = "/api/supervision/projects/" + f.project() + "/critique-rules";
        var draft = restPost(jwt(owner), url, new CritiqueRulePromotionService.Draft("SCREENING_NOTE", note.getId(),
                "暖光", List.of("夕阳"), List.of("冷光"), List.of(), List.of(), 1, 3)).path("data");
        var path = url + "/" + draft.at("/rule/id").asText() + "/activate";
        var replay = draft.path("replayDigest").asText();
        for (String digest : List.of("", "stale")) {
            var refusal = rawPost(jwt(owner), path, Map.of("version", 0, "replayDigest", replay, "blastRadiusDigest", digest,
                    "confirmBlastRadius", !digest.isEmpty()));
            assertThat(refusal.statusCode()).isEqualTo(409);
            assertThat(refusal.body()).contains("BLAST_RADIUS_CONFIRMATION_REQUIRED", "protectedFrozenEpisodeIds",
                    "affectedUnfrozenEpisodeIds", "affectedShotCount", "estimatedIncrementalUnits");
        }
        var radius = draft.required("blastRadius");
        assertThat(radius.at("/protectedFrozenEpisodeIds/0").asLong()).isEqualTo(f.episode());
        assertThat(radius.at("/affectedUnfrozenEpisodeIds/0").asLong()).isEqualTo(ep.getId());
        assertThat(radius.path("estimatedIncrementalUnits").asLong()).isEqualTo(18);
        restPost(jwt(owner), path, Map.of("version", 0, "replayDigest", replay, "confirmBlastRadius", true,
                "blastRadiusDigest", radius.required("blastRadiusDigest").asText()));
        assertThat(rules.constraints(f.project(), next.getId())).containsExactly("暖光");
        assertThat(rules.constraints(f.project(), locked.getId())).isEmpty();
        assertThat(frozen.selectById(frozenTicket.deliverySnapshotId()).getStatus()).isEqualTo("FROZEN");

        var annotation = RepairPinpointAnnotationEntity.builder().projectId(f.project()).targetKind(TargetKinds.SHOT)
                .targetId(locked.getId()).directorComment("保持人物外观").mediaResourceId(clip).build();
        annotations.insert(annotation);
        var draftInput = new CritiqueRulePromotionService.Draft("CANVAS_REDLINE", annotation.getId(),
                "保持人物外观", List.of("深色短发"), List.of("金发"), List.of(), List.of(), 2, 3);
        var promote = url + "/promote-redline";
        assertThat(rawPost(jwt(owner), promote, Map.of("draft", draftInput)).body()).contains("REDLINE_NOT_VERIFIED");
        // 以已晋升的候选为前置证据，验证重复点击不会产生第二条季规则。
        var approved = new SelfHealCandidate();
        approved.setProjectId(f.project());
        approved.setEpisodeId(f.episode());
        approved.setShotId(locked.getId());
        approved.setShotVersion(locked.getVersion());
        approved.setRunId(run);
        approved.setRunEpoch(1L);
        approved.setRequestId("canvas:" + annotation.getId() + ":1");
        approved.setRequestDigest("a".repeat(64));
        approved.setFaultCode("IDENTITY_BLEED");
        approved.setTimecodeStartMs(50L);
        approved.setTimecodeEndMs(300L);
        approved.setRegionJson("{}");
        approved.setDependenciesJson("{}");
        approved.setAllowedJson("[]");
        approved.setStatus("PROMOTED");
        approved.setEvidenceGrade("REAL_VLM_AUDIO");
        approved.setMediaId(clip);
        labelContext.getBean(SelfHealCandidateMapper.class).insert(approved);
        var pending = emptyShot(new Fixture(f.project(), ep.getId(), scene.getId(), f.board()));
        var first = rawPost(jwt(owner), promote, Map.of("draft", draftInput));
        assertThat(first.statusCode()).isEqualTo(409);
        var old = mapper.readTree(first.body()).at("/data/details/blastRadiusDigest").asText();
        assertThat(old).hasSize(64);
        pending.setDuration(BigDecimal.valueOf(7));
        pending.setVersion(pending.getVersion() + 1);
        storyboardItemMapper.updateById(pending);
        var refreshed = rawPost(jwt(owner), promote, Map.of("draft", draftInput, "confirmBlastRadius", true,
                "blastRadiusDigest", old));
        assertThat(refreshed.statusCode()).isEqualTo(409);
        var details = mapper.readTree(refreshed.body()).at("/data/details");
        String updated = details.required("blastRadiusDigest").asText();
        assertThat(updated).isNotEqualTo(old);
        assertThat(details.required("estimatedIncrementalUnits").asLong()).isEqualTo(42);
        var result = restPost(jwt(owner), promote, Map.of("draft", draftInput, "confirmBlastRadius", true,
                "blastRadiusDigest", updated)).required("data");
        assertThat(result.at("/rule/status").asText()).isEqualTo("ACTIVE");
        assertThat(restPost(jwt(owner), promote, Map.of("draft", draftInput)).at("/data/rule/id"))
                .isEqualTo(result.at("/rule/id"));
        assertThat(rules.constraints(f.project(), next.getId())).containsExactly("暖光");
        assertThat(frozen.selectById(frozenTicket.deliverySnapshotId()).getStatus()).isEqualTo("FROZEN");
        assertThat(rules.constraints(f.project(), pending.getId())).contains("保持人物外观");
    }

    @Test
    void boundaries() throws Exception {
        var tools = callMcpRpc(token, "tools/list", Map.of()).path("tools");
        // 按项目权限过滤的发现结果与全部注册枚举分开核验，枚举总数由技能同步测试锁定。
        var names = new ArrayList<String>();
        tools.forEach(tool -> names.add(tool.required("name").textValue()));
        assertThat(names).contains("fusion_season_submit", "fusion_season_changes")
                .doesNotContainNull().doesNotHaveDuplicates();
        try (var migrations = Files.list(Path.of("src/main/resources/db/migration"))) {
            assertThat(migrations.filter(p -> p.getFileName().toString().contains("wave8b3")).toList()).isEmpty();
        }
    }
}
