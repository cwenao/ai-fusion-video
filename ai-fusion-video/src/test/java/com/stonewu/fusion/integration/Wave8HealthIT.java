package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.HealthReviewBoundary;
import com.stonewu.fusion.service.supervision.HealthReviewBoundary.Ruling;
import com.stonewu.fusion.service.supervision.HealthReviewBoundary.Track;
import com.stonewu.fusion.controller.supervision.SeasonCockpitController;
import com.stonewu.fusion.service.supervision.season.DecisionCommands;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.stonewu.fusion.service.supervision.StoryboardMutationGateway;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.DialogueAudioBindRequest;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.TimelineManifestUpsertRequest;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.SubtitleCue;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.VideoClip;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.L1TimelinePatchRequest;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService.DialogueRouteRequest;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService.VocalActingScoreUpsertRequest;
import com.stonewu.fusion.service.supervision.phase2b.SurgicalRepairRouterService;
import com.stonewu.fusion.service.supervision.phase2b.SurgicalRepairRouterService.AnnotateAndCompileRequest;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.List;
import java.util.Map;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.supervision.CommercialProfileMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.CommercialProfile;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;
import com.stonewu.fusion.service.supervision.ComplianceSignOffGate.Decision;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService.MasterRenderRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class Wave8HealthIT extends CommercialSignOffSupport {
    @Autowired HealthReviewBoundary boundary;
    @Autowired ResourceCommandService commands;
    @Autowired ProjectMapper projects;
    @Autowired AnimaticAndTimelineService cuts;
    @Autowired StoryboardMutationGateway gateway;
    @Autowired TransactionTemplate tx;
    @Autowired SurgicalRepairRouterService repairs;

    @ParameterizedTest
    @ValueSource(strings = {"revise", "audio", "sync", "subtitle", "clip", "patch", "route", "score", "prescription"})
    void directEditsAreStickyEvenWhenReplaced(String entry) throws Exception {
        var source = video(3);
        var item = shot(f, 1, source);
        long project = f.project();
        long episode = f.episode();
        long shot = item.getId();
        long user = actor.userId();
        var initial = new VideoClip(shot, "1", f.scene(), source, "VIDEO", 0, 3, 1, "STATIC", "CUT", null);
        var manifest = cuts.upsertTimelineManifest(project, new TimelineManifestUpsertRequest(episode, null, "预演",
                24, 320, 180, List.of(initial), List.of(), List.of(), List.of(), null), user);
        assertThat(projects.selectById(project).getHealthReviewRequired()).isNotEqualTo(true);
        for (String text : List.of("调理内分泌", "回家吃饭")) {
            switch (entry) {
                case "revise" -> tx.executeWithoutResult(status -> {
                    var current = storyboardItemMapper.selectById(shot);
                    gateway.revise(project, shot, current.getVersion(), Map.of("dialogue", text), user);
                });
                case "audio", "sync" -> cuts.bindDialogueAudio(project, new DialogueAudioBindRequest(
                        episode, f.scene(), shot, null, null, text, source, false, null, null, entry.equals("sync"), null),
                        actor, true);
                case "subtitle", "clip" -> {
                    var clip = new VideoClip(shot, "1", f.scene(), source, "VIDEO", 0, 3, 1, "STATIC", "CUT",
                            entry.equals("clip") ? text : null);
                    var cues = entry.equals("subtitle") ? List.of(new SubtitleCue(shot, 0, 3, text, null)) : List.<SubtitleCue>of();
                    cuts.upsertTimelineManifest(project, new TimelineManifestUpsertRequest(episode, null,
                            "预演", 24, 320, 180, List.of(clip), List.of(), List.of(), cues, null), user);
                }
                case "patch" -> cuts.applyL1SurgicalPatch(project, new L1TimelinePatchRequest(manifest.id(), episode,
                        shot, null, null, null, null, null, text), user, true);
                case "route" -> mastering.routeDialoguePerformance(project, new DialogueRouteRequest(shot,
                        null, "OFF_SCREEN_VO", text, null, Map.of(), null, null, false, null, null, null), user, true);
                case "score" -> acting.upsertVocalActingScore(project, new VocalActingScoreUpsertRequest(episode,
                        shot, 0, null, text, "JOY", null, null, null, null, null, null, null, null, null, null), user, true);
                case "prescription" -> repairs.annotateAndCompile(project, new AnnotateAndCompileRequest("shot", shot,
                        500L, null, "字幕改为" + text, List.of("CAPTION_ERROR"), null,
                        SurgicalRepairRouterService.LEVEL_L1, null, null, null, null, null), user, true);
                default -> throw new AssertionError(entry);
            }
            assertThat(projects.selectById(project).getHealthReviewRequired()).as(entry).isTrue();
            assertThatThrownBy(this::director).extracting("code", "errorCode").containsExactly(409, "DELIVERY_QC_BLOCKED");
        }
    }

    @Test
    void producerCannotClearOrDowngradeAndOfficerMustReviewTheChangedContent() throws Exception {
        prepare(false);
        long project = f.project();
        long shot = items.getFirst().getId();
        amend(shot, "藥_食，功 效");
        login(owner);
        var proof = boundary.status(project);
        assertThat(proof.autoEscalated()).isTrue();
        assertThat(proof.escalation().matchedTerms()).contains("药食", "功效");
        var clear = new HealthReviewBoundary.Decision(Ruling.CLEAR, proof.targetVersion(), proof.dependencyDigest());
        assertThatThrownBy(() -> boundary.decide(project, clear)).extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> boundary.switchTrack(project, Track.SOLO_CREATOR))
                .extracting("errorCode").isEqualTo("COMPLIANCE_DOWNGRADE_FORBIDDEN");
        login(cso);
        boundary.decide(project, new HealthReviewBoundary.Decision(Ruling.VETO, proof.targetVersion(), proof.dependencyDigest()));
        assertThatThrownBy(() -> boundary.decide(project, clear)).extracting("code").isEqualTo(409);
        var agent = new ExecutionPrincipal(cso.getId(), null, "agent");
        assertThatThrownBy(() -> PrincipalScope.runWith(agent, null, () -> boundary.decide(project, clear)))
                .extracting("code").isEqualTo(403);
        login(owner);
        var controller = labelContext.getBean(SeasonCockpitController.class);
        for (String action : List.of("APPROVE_AND_LOCK", "freezeDelivery")) {
            var batch = new DecisionCommands.Batch(action, List.of(new DecisionCommands.Scope(1L, 0,
                    proof.targetVersion(), proof.dependencyDigest())), null, null, null, null, null);
            assertThatThrownBy(() -> controller.batch(project, batch)).extracting("code").isEqualTo(409);
        }
        assertThatThrownBy(this::director).extracting("code").isEqualTo(409);
        assertThat(boundary.status(project).csoVetoActive()).isTrue();
        amend(shot, "雨停了");
        login(cso);
        assertThatThrownBy(() -> boundary.decide(project, clear)).extracting("code").isEqualTo(409);
        var next = boundary.status(project);
        assertThat(boundary.decide(project, new HealthReviewBoundary.Decision(Ruling.CLEAR,
                next.targetVersion(), next.dependencyDigest())).csoStatus()).isEqualTo("CLEAR");
        login(owner);
        amend(shot, "天晴了");
        assertThat(boundary.status(project).csoStatus()).isEqualTo("STALE");
        assertThatThrownBy(this::director).extracting("code").isEqualTo(409);
    }

    private void amend(long shot, String line) {
        var row = storyboardItemMapper.selectById(shot);
        if (row.getSceneAssetItemId() == null) {
            var scene = Asset.builder().projectId(f.project()).ownerType(1).ownerId(owner.getId())
                    .userId(owner.getId()).type("scene").name("山门").build();
            assetMapper.insert(scene);
            var location = AssetItem.builder().assetId(scene.getId()).name("山门外景").itemType("scene").build();
            labelContext.getBean(AssetItemMapper.class).insert(location);
            row.setSceneAssetItemId(location.getId());
            storyboardItemMapper.updateById(row);
        }
        commands.patch(new ResourcePatchCommand(UUID.randomUUID().toString(), CanvasValueType.SHOT, shot,
                row.getVersion(), mapper.createObjectNode().put("dialogue", line)), ResourceCommandContext.user(actor, null));
    }

    @Test
    void rejectedSubtitleRevisionDoesNotEscalateAnUnchangedProject() throws Exception {
        var source = video(3);
        var item = shot(f, 1, source);
        var clip = new VideoClip(item.getId(), "1", f.scene(), source, "VIDEO", 0, 3, 1, "STATIC", "CUT", null);
        var first = cuts.upsertTimelineManifest(f.project(), new TimelineManifestUpsertRequest(f.episode(), null,
                "预演", 24, 320, 180, List.of(clip), List.of(), List.of(), List.of(), null), actor.userId());
        var cue = new SubtitleCue(item.getId(), 0, 3, "调理内分泌", null);
        var stale = new TimelineManifestUpsertRequest(f.episode(), null, "预演", 24, 320, 180,
                List.of(clip), List.of(), List.of(), List.of(cue), first.version() + 1);
        assertThatThrownBy(() -> cuts.upsertTimelineManifest(f.project(), stale, actor.userId()))
                .extracting("errorCode").isEqualTo("VERSION_CONFLICT");
        assertThat(projects.selectById(f.project()).getHealthReviewRequired()).isNotEqualTo(true);
        director();
    }

    @Test
    void ordinaryDramaCannotClearItsNewObligationByEditingAgain() throws Exception {
        var item = shot(f, 1, video(3));
        amend(item.getId(), "灯下重逢");
        director();
        amend(item.getId(), "包治百病，降血糖");
        assertThat(projects.selectById(f.project()).getHealthReviewRequired()).isTrue();
        assertThatThrownBy(this::director).extracting("code", "errorCode").containsExactly(409, "DELIVERY_QC_BLOCKED");
        amend(item.getId(), "灯下重逢");
        assertThatThrownBy(this::director).extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
    }

    private HealthReviewBoundary.Decision clearCurrent() {
        var status = boundary.status(f.project());
        return new HealthReviewBoundary.Decision(Ruling.CLEAR, status.targetVersion(), status.dependencyDigest());
    }

    @Test
    void snapshotVetoRequiresSubstantiveRevisionEvenWithoutPreviousProjectDecision() throws Exception {
        prepare(false);
        long project = f.project();
        var signed = director();
        var original = boundary.status(project);
        assertThat(original.boundDecision()).isNull();
        decide(signed, Decision.VETO);
        login(cso);
        var vetoed = boundary.status(project);
        assertThat(vetoed.csoVetoActive()).isTrue();
        assertThat(vetoed.autoEscalated()).isFalse();
        assertThat(vetoed.latestVeto().contentDigest()).isEqualTo(original.contentDigest());
        assertThat(vetoed.latestVeto().targetVersion()).isEqualTo(original.targetVersion());
        assertThat(vetoed.dependencyDigest()).isEqualTo(original.dependencyDigest());
        assertThatThrownBy(() -> boundary.decide(project, clearCurrent())).extracting("code").isEqualTo(409);
        var row = projects.selectById(project);
        row.setVersion(row.getVersion() + 1);
        projects.updateById(row);
        assertThat(boundary.status(project).targetVersion()).isGreaterThan(original.targetVersion());
        assertThatThrownBy(() -> boundary.decide(project, clearCurrent())).extracting("code").isEqualTo(409);
        row.setDescription("删除原宣传语，改为食材加工过程");
        projects.updateById(row);
        assertThat(boundary.status(project).csoVetoActive()).isTrue();
        assertThatThrownBy(() -> boundary.requireApproval(project, owner.getId())).extracting("code").isEqualTo(409);
        assertThatThrownBy(this::director).extracting("code").isEqualTo(409);
        login(cso);
        var approved = boundary.decide(project, clearCurrent());
        assertThat(approved.csoVetoActive()).isFalse();
        assertThat(approved.csoStatus()).isEqualTo("CLEAR");
        assertThat(approved.contentDigest()).isNotEqualTo(original.contentDigest());
        assertThat(director().deliverySnapshotId()).isNotEqualTo(signed.deliverySnapshotId());

        // 移除配置后，历史否决本身仍须阻止降级，不能依赖有效规则包或当前活跃否决。
        var profiles = labelContext.getBean(CommercialProfileMapper.class);
        assertThat(profiles.delete(Wrappers.<CommercialProfile>lambdaQuery()
                .eq(CommercialProfile::getProjectId, project))).isOne();
        var history = boundary.status(project);
        assertThat(history.autoEscalated()).isFalse();
        assertThat(history.csoVetoActive()).isFalse();
        assertThat(history.rulePackMissing()).isTrue();
        assertThatThrownBy(() -> boundary.switchTrack(project, Track.SOLO_CREATOR))
                .extracting("code", "errorCode").containsExactly(409, "COMPLIANCE_DOWNGRADE_FORBIDDEN");
    }

    @Test
    void independentFoodOfficerStillHasVeto() throws Exception {
        prepare(false);
        amend(items.getFirst().getId(), "调理内分泌");
        var item = storyboardItemMapper.selectById(items.getFirst().getId());
        amend(item.getId(), "");
        var refreshed = storyboardItemMapper.selectById(item.getId());
        review(refreshed, refreshed.getVideoUrl().substring("media://".length()));
        assertThatThrownBy(this::director).extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
        login(cso);
        var proof = boundary.status(f.project());
        boundary.decide(f.project(), new HealthReviewBoundary.Decision(Ruling.CLEAR, proof.targetVersion(),
                proof.dependencyDigest()));
        var signed = director();
        assertThat(request(signed, Decision.APPROVE).roleCode()).isEqualTo("BIOFOOD_CSO");
        var request = new MasterRenderRequest(f.episode(), null, null, null, null, false, null, null);
        assertThatThrownBy(() -> mastering.renderMasteredEpisode(f.project(), request, actor, true))
                .extracting("errorCode").isEqualTo("COMPLIANCE_SIGN_OFF_REQUIRED");
        decide(signed, Decision.VETO);
        login(cso);
        assertThat(boundary.status(f.project()).dependencyDigest()).isEqualTo(proof.dependencyDigest());
        assertThatThrownBy(() -> boundary.decide(f.project(), clearCurrent())).extracting("code").isEqualTo(409);
        assertThat(boundary.status(f.project()).csoVetoActive()).isTrue();
        assertThatThrownBy(this::director).extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
        assertThatThrownBy(() -> delivery.release(f.project(), f.episode(), item.getVideoUrl(), signed))
                .extracting("code").isEqualTo(409);
        assertThatThrownBy(() -> delivery.publish(f.project(), f.episode(), signed, null, item.getVideoUrl()))
                .extracting("code", "errorCode").containsExactly(409, "DELIVERY_QC_BLOCKED");
    }
}
