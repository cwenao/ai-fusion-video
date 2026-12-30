package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import org.springframework.context.ApplicationContext;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.phase2a.*;
import com.stonewu.fusion.entity.supervision.phase4a.*;
import com.stonewu.fusion.entity.supervision.phase4b.WorldStateSnapshotEntity;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleSceneRigMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.TableReadSessionMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.storyboard.StoryboardService;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.VideoPromptCompilerService;
import com.stonewu.fusion.service.supervision.phase3b.AutonomyPolicyAndScreeningService;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
import com.stonewu.fusion.service.supervision.phase4a.SubShotSurgeryAndMangaFxService;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aMediaCompositorHelper.TimeRangeMs;
import com.stonewu.fusion.service.supervision.phase5b.AttentionTriageAndCanvasRedlineService;
import com.stonewu.fusion.mapper.supervision.phase2a.ShotPlanContinuityLinkMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.service.supervision.phase2a.LocalDeterministicVisionAnalyzer;
import com.stonewu.fusion.service.supervision.phase2a.MultimodalVisionProvider;
import com.stonewu.fusion.service.supervision.phase2a.SeriesBibleService;
import com.stonewu.fusion.service.supervision.phase2a.StoryboardPacingPlannerService;
import com.stonewu.fusion.service.supervision.phase2a.VlmContinuityCriticService;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.NameMatchMethodPointcut;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Role;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.awt.Color;
import java.math.BigDecimal;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.Future;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.stonewu.fusion.dto.supervision.phase5b.Phase5b.*;
import static org.assertj.core.api.Assertions.*;

class SupervisionWave61aKernelIntegrityIT extends SupervisionPhase5IntegrationSupport {
    @Autowired LocalRenderJobs renderJobs;

    @Autowired
    ApplicationContext approvalContext;

    @Autowired
    private ApprovalDependencyDigestService dependencies;
    @Autowired
    private DecisionInboxService decisions;
    @Autowired
    private DecisionInboxMapper inbox;
    @Autowired
    private PartialSignOffService signOff;
    @Autowired
    private AutonomyPolicyAndScreeningService autonomy;
    @Autowired
    private AttentionTriageAndCanvasRedlineService triage;
    @Autowired
    private StoryboardMutationGateway gateway;
    @Autowired
    private ImpactLineageService impact;
    @Autowired
    private StoryboardService boards;
    @Autowired
    private AssetItemMapper assetItems;
    @Autowired
    private BibleSceneRigMapper rigs;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private CacheManager caches;
    @Autowired
    private VideoPromptCompilerService compiler;
    @Autowired
    private AnimaticAndTimelineService timeline;
    @Autowired
    private ModelTierCapabilityRouterService router;
    @Autowired
    private BudgetObservabilityService budget;
    @Autowired
    private VocalProsodyAndAcousticService vocal;
    @Autowired
    private SubShotSurgeryAndMangaFxService surgery;
    @Autowired
    private TableReadSessionMapper sessions;

    @Autowired
    private VlmContinuityCriticService vlm;
    @Autowired
    private ShotPlanContinuityLinkMapper links;
    @Autowired
    private TimelineManifestMapper manifests;
    @Autowired
    private SeriesBibleService bible;

    // 在真实 FFmpeg 采样和本地评分后提交一次换片，不替换评分结果。
    private static final ThreadLocal<Runnable> AFTER_VISION = new ThreadLocal<>();

    @TestConfiguration
    static class VisionBarrier {
        @Bean
        @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
        DefaultPointcutAdvisor driftBetweenEvaluationAndSave() {
            var pointcut = new NameMatchMethodPointcut();
            pointcut.setClassFilter(type -> LocalDeterministicVisionAnalyzer.class.isAssignableFrom(type)
                    || StoryboardPacingPlannerService.class.isAssignableFrom(type));
            pointcut.setMappedNames("evaluate", "attachTailFrameToOutgoingLinks");
            return new DefaultPointcutAdvisor(pointcut, (MethodInterceptor) invocation -> {
                var change = AFTER_VISION.get();
                if (change != null && invocation.getMethod().getName().equals("attachTailFrameToOutgoingLinks")) {
                    throw new AssertionError("过期尾帧不应进入衔接链");
                }
                var output = invocation.proceed();
                if (change != null && output instanceof MultimodalVisionProvider.VisionEvaluation result) {
                    assertThat(result.overallScore()).isGreaterThanOrEqualTo(80);
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    change.run();
                }
                return output;
            });
        }
    }

    private Fixture f;
    private User owner;
    private CanvasActor actor;

    @BeforeEach
    void prepare() {
        owner = user();
        actor = new CanvasActor(owner.getId(), null);
        f = fixture(owner, 1);
    }

    private String video(int rate) throws Exception {
        var file = tempDir.resolve(f.project() + "-" + rate + ".mp4");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "testsrc2=s=480x270:r=" + rate + ":d=3",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=3", "-c:v", "libx264",
                "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", file.toString()), 60);
        return intake(file, "moving.mp4", "video/mp4", "source-" + rate, f.project(), actor);
    }

    private Asset asset(long project) {
        var item = Asset.builder().projectId(project).ownerType(1).ownerId(owner.getId())
                .userId(owner.getId()).type("character").name("阿雨").build();
        assetMapper.insert(item);
        return item;
    }

    private long pending(long id) {
        return decisions.submit(f.project(), new DecisionInboxService.SubmitDecisionRequest("MILESTONE_LOCK",
                "EPISODE_CUT", "审片", null, "shot", id, null, Map.of(), "DIRECTOR", null, false), owner.getId()).id();
    }

    private void refuse(long decision) {
        assertThatThrownBy(() -> decisions.decide(f.project(), decision, new DecisionInboxService.DecideRequest(
                "APPROVE_AND_LOCK", null, List.of(), null, null, null, 0), owner.getId()))
                .isInstanceOfSatisfying(SupervisionException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("APPROVAL_EVIDENCE_STALE"));
        assertThat(decisions.get(f.project(), decision).status()).isEqualTo("PENDING");
    }

    private void enable() {
        autonomy.upsertPolicy(f.project(), new AutonomyPolicyAndScreeningService.UpsertPolicyRequest(
                "OVERNIGHT_AUTOPILOT", 50, 50, true, List.of("BIBLE_LOCK"), 50, 50, true));
    }

    private boolean evaluate(long id, Integer version, Boolean passed, String digest) {
        return autonomy.evaluateAutonomyGate(f.project(), new AutonomyPolicyAndScreeningService.EvaluateAutonomyRequest(
                f.episode(), "shot", id, null, "B_TRANSITION", 98, passed, 0, 0, List.of(), null,
                version, digest), owner.getId()).autoApproved();
    }

    // 按旧版本绕过业务网关改一个字段，确保拦截确实来自证据而非版本碰巧不同。
    @ParameterizedTest
    @ValueSource(strings = {"video", "generated", "anchor", "pack", "world"})
    void independentSourcesAndDependenciesInvalidateEveryReview(String dimension) throws Exception {
        enable();
        String original = video(25);
        String other = video(24);
        var shot = shot(f, 1, original);
        long id = shot.getId();
        shot.setGeneratedVideoUrl(MediaReference.of(original));
        storyboardItemMapper.updateById(shot);
        var prop = asset(f.project());
        var picture = tempDir.resolve("anchor.png");
        writePng(picture, 320, 200, Color.GREEN);
        String reference = intake(picture, "anchor.png", "image/png", "prop", f.project(), actor);
        var anchor = VisualAnchorMatrixEntity.builder().projectId(f.project()).targetKind("PROP")
                .targetId(prop.getId()).propDetailMediaId(reference).completenessScore(100).gatePassed(1).build();
        anchors.insert(anchor);
        var pack = ShotReferencePackEntity.builder().projectId(f.project()).shotId(id)
                .readinessPassed(1).selectedSlotBindingsJson(mapper.writeValueAsString(List.of(Map.of(
                        "targetKind", "PROP", "targetId", prop.getId(), "mediaId", reference, "slotKind", "PROP_DETAIL")))).build();
        packs.insert(pack);
        assertThat(precheck.runPrecheck(new MediaPrecheckService.PrecheckRequest(f.project(), "shot",
                id, original, null, 3.0, null, null, true, owner.getId()), actor).passed()).isTrue();
        BlindLabelFixture.measuredPrecheck(labelContext, f.project(), id, original);
        BlindLabelFixture.calibrate(labelContext, f.project(), id, original, actor);
        var wall = triage.buildAttentionTriage(f.project(), new Build(f.episode()), actor);
        assertThat(wall.shots()).singleElement().satisfies(item -> assertThat(item.color()).isEqualTo("GREEN"));
        var diff = signOff.getTargetDiff(f.project(), "shot", id);
        long decision = pending(id);
        switch (dimension) {
            case "video" -> storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                    .eq(StoryboardItem::getId, id).set(StoryboardItem::getVideoUrl, MediaReference.of(other)));
            case "generated" -> storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                    .eq(StoryboardItem::getId, id).set(StoryboardItem::getGeneratedVideoUrl, MediaReference.of(other)));
            case "anchor" -> anchors.update(null, Wrappers.<VisualAnchorMatrixEntity>lambdaUpdate()
                    .eq(VisualAnchorMatrixEntity::getId, anchor.getId()).set(VisualAnchorMatrixEntity::getHeightCm, 182));
            case "pack" -> packs.update(null, Wrappers.<ShotReferencePackEntity>lambdaUpdate()
                    .eq(ShotReferencePackEntity::getId, pack.getId()).set(ShotReferencePackEntity::getDiagnosisText, "换景"));
            case "world" -> exit(f, "ASSET:" + prop.getId(), "{}");
            default -> throw new AssertionError(dimension);
        }
        refuse(decision);
        assertThatThrownBy(() -> triage.decideAttentionTriage(f.project(),
                new Decide(f.episode(), wall.revision(), Decision.SIGN_OFF_GREEN, null, true), actor, true))
                .hasMessageContaining("重新生成审片");
        assertThatThrownBy(() -> signOff.batchSignOff(f.project(), new PartialSignOffService.BatchSignOffRequest(
                List.of(new PartialSignOffService.TargetItemRef("shot", id, null, diff.targetVersion(),
                        diff.dependencyDigest())), List.of(), true), owner.getId())).hasMessageContaining("重新审阅");
        assertThat(evaluate(id, diff.targetVersion(), true, diff.dependencyDigest())).isFalse();
        assertThat(countEvents(f.project(), "AUTONOMY_AUTO_APPROVED")).isZero();
        assertThat(storyboardItemMapper.selectById(id).getVersion()).isEqualTo(diff.targetVersion());
    }

    @Test
    void missingEvidenceNeverApprovesButFreshEvidenceDoes() throws Exception {
        flyway.validate();
        enable();
        String original = video(25);
        long id = shot(f, 1, original).getId();
        BlindLabelFixture.calibrate(labelContext, f.project(), id, original, actor);
        long decision = pending(id);
        inbox.update(null, Wrappers.<DecisionInboxEntity>lambdaUpdate().eq(DecisionInboxEntity::getId, decision)
                .set(DecisionInboxEntity::getDependencyDigest, null));
        refuse(decision);
        var live = dependencies.target(f.project(), "shot", id);
        var missing = autonomy.evaluateAutonomyGate(f.project(), new AutonomyPolicyAndScreeningService.EvaluateAutonomyRequest(
                f.episode(), "shot", id, null, "B_TRANSITION", null, null, null, null, null, null, null, null), owner.getId());
        assertThat(missing.autoApproved()).isFalse();
        assertThat(missing.decisionInboxId()).isNotNull();
        assertThat(evaluate(id, null, true, live.dependencyDigest())).isFalse();
        assertThat(evaluate(id, 0, null, live.dependencyDigest())).isFalse();
        assertThat(evaluate(id, 0, false, live.dependencyDigest())).isFalse();
        assertThat(evaluate(id, 0, true, null)).isFalse();
        assertThat(countEvents(f.project(), "AUTONOMY_AUTO_APPROVED")).isZero();
        assertThat(evaluate(id, 0, true, live.dependencyDigest())).isTrue();
        assertThat(evaluate(id, 0, true, live.dependencyDigest())).isFalse();
        assertThat(countEvents(f.project(), "AUTONOMY_AUTO_APPROVED")).isOne();
    }

    private WorldStateSnapshotEntity exit(Fixture source, String key, String tension) {
        var state = WorldStateSnapshotEntity.builder().projectId(source.project()).episodeNo(source == f ? 1 : 12)
                .boundaryType("EXIT").entityKey(key).stateHash("a".repeat(64)).locked(1)
                .propInventoryJson("[]").relationshipTensionJson(tension).build();
        states.insert(state);
        return state;
    }

    @Test
    void handoverValidatesKeysRollsBackAndRefreshesBothSceneLists() throws Exception {
        var source = fixture(owner, 12);
        var hero = asset(source.project());
        var existing = asset(f.project());
        var missing = asset(source.project());
        var key = "ASSET:" + hero.getId();
        var mapping = "ASSET:" + existing.getId();
        var state = exit(source, key, "{\"ASSET:987654321\":1}");
        var rig = BibleSceneRigEntity.builder().projectId(source.project()).sceneId(source.scene())
                .episodeNumber(12).sceneCode("RIDGE").lightingDirection("左侧").axis180Rule("向东")
                .colorTempTag("暖").presentPropAssetIdsJson("[" + missing.getId() + "]").build();
        rigs.insert(rig);
        lock(source, "storyboardEpisode", source.episode(), owner);
        var request = new Handover(source.project(), source.episode(), f.episode(), Map.of(key, mapping));
        assertThat(boards.getStatistics(f.board()).sceneCount()).isOne();
        assertThat(boards.listScenesByEpisode(f.episode())).hasSize(1);
        assertThat(boards.listScenesByStoryboard(f.board())).hasSize(1);
        for (String invalid : List.of(" ", "0", "-1", "01", "x", "9223372036854775808")) {
            rig.setCharacterVariantMapJson(mapper.writeValueAsString(Map.of(invalid, "A", "1", "B")));
            rigs.updateById(rig);
            assertThatThrownBy(() -> studio.executeSeasonCanonHandover(f.project(), request, actor))
                    .hasMessageContaining("characterVariantMap");
        }
        rig.setCharacterVariantMapJson("{\"1\":\"A\",\"1\":\"B\"}");
        rigs.updateById(rig);
        assertThatThrownBy(() -> studio.executeSeasonCanonHandover(f.project(), request, actor))
                .hasMessageContaining("characterVariantMap");
        rig.setCharacterVariantMapJson(mapper.writeValueAsString(Map.of(hero.getId().toString(), "A")));
        rigs.updateById(rig);
        assertThatThrownBy(() -> studio.executeSeasonCanonHandover(f.project(), request, actor))
                .hasMessageContaining("relationshipTension").hasMessageContaining("ASSET:987654321");
        assertThat(countEvents(f.project(), "SEASON_CANON_HANDOVER_COMPLETED")).isZero();
        assertThat(states.selectCount(Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                .eq(WorldStateSnapshotEntity::getProjectId, f.project()))).isZero();
        assertThat(storyboardSceneMapper.selectCount(Wrappers.lambdaQuery(
                StoryboardScene.class)
                .eq(StoryboardScene::getStoryboardId, f.board()))).isOne();
        state.setRelationshipTensionJson(mapper.writeValueAsString(Map.of(key, 3)));
        states.updateById(state);
        var audit = studio.executeSeasonCanonHandover(f.project(), request, actor);
        var bindings = mapper.readTree(audit.getInheritedManifestJson()).path("bindings");
        assertThat(bindings.path(key).asText()).isEqualTo(mapping);
        assertThat(bindings.path("ASSET:" + missing.getId()).asText()).startsWith("ASSET:").isNotEqualTo("ASSET:" + missing.getId());
        assertThat(boards.getStatistics(f.board()).sceneCount()).isEqualTo(2);
        assertThat(boards.listScenesByEpisode(f.episode())).hasSize(2);
        assertThat(boards.listScenesByStoryboard(f.board())).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void tableReadIgnoresPricingAndRouteButRejectsDialogueVoiceOrBindingDrift(boolean sceneOnly) throws Exception {
        long id = emptyShot(f).getId();
        if (sceneOnly) {
            storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                    .eq(StoryboardItem::getId, id).set(StoryboardItem::getStoryboardEpisodeId, null));
            assertThat(storyboardItemMapper.episodeShots(f.episode())).extracting(StoryboardItem::getId).containsExactly(id);
        }
        var hero = asset(f.project());
        var audio = tempDir.resolve("voice-" + id + ".wav");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "sine=frequency=440:duration=2", audio.toString()), 60);
        String sample = intake(audio, "voice.wav", "audio/wav", "voice", f.project(), actor);
        var voice = VoiceCastBindingEntity.builder().projectId(f.project()).characterAssetId(hero.getId())
                .voiceCode("A").voiceName("角色").sampleMediaId(sample).build();
        casts.insert(voice);
        var line = VocalActingScoreEntity.builder().projectId(f.project()).shotId(id).episodeId(f.episode())
                .speakerCharacterId(hero.getId()).prosodyGatePassed(1).sourceAudioMediaId(sample)
                .dialogueText("再见").emotionTag("SAD").build();
        scores.insert(line);
        var queued = vocal.renderTableRead(f.project(), new VocalProsodyAndAcousticService.TableReadRenderRequest(
                f.episode(), false, null, null, null, null), actor, true);
        RenderAwait.table(renderJobs, f.project(), queued.renderJobId());
        var read = vocal.getTableRead(f.project(), f.episode());
        var approve = new VocalProsodyAndAcousticService.TableReadActionRequest(f.episode(), "APPROVE", "通过", null, null);
        assertThat(vocal.approveOrGetTableRead(f.project(), approve, owner.getId(), true).humanApproved()).isTrue();
        var digest = sessions.selectById(read.id()).getDependencyDigest();
        budget.updateBudgetConfig(f.project(), 500, 70, 9, 88, true);
        router.classifyAndRouteShot(f.project(), new ModelTierCapabilityRouterService.ClassifyAndRouteRequest(
                f.episode(), id, "A_CORE", null, 1, 30, true, 1, null, null, List.of(), null, 3.0, false, Map.of()));
        assertThat(dependencies.audio(f.project(), f.episode(), read.renderedAudioMediaId(), 1).dependencyDigest()).isEqualTo(digest);
        assertThat(vocal.getTableRead(f.project(), f.episode()).humanApproved()).isTrue();
        // 原镜头已移除，仍归属本集的表演谱依然是渲染输入。
        var removed = emptyShot(f);
        storyboardItemMapper.deleteById(removed.getId());
        var extra = VocalActingScoreEntity.builder().projectId(f.project()).shotId(removed.getId()).episodeId(f.episode())
                .speakerCharacterId(hero.getId()).prosodyGatePassed(1).sourceAudioMediaId(sample)
                .dialogueText("旁白").emotionTag("SAD").build();
        scores.insert(extra);
        assertThat(vocal.getTableRead(f.project(), f.episode()).humanApproved()).isFalse();
        scores.deleteById(extra.getId());
        assertThat(vocal.getTableRead(f.project(), f.episode()).humanApproved()).isTrue();
        // 场次还未分配镜头时，声学环境也属于该集。删除新预设后应恢复原证据。
        var second = StoryboardScene.builder().storyboardId(f.board()).episodeId(f.episode())
                .sceneNumber("S2").sceneHeading("长廊").version(0).build();
        storyboardSceneMapper.insert(second);
        var room = SceneAcousticRigEntity.builder().projectId(f.project()).sceneId(second.getId())
                .spacePreset("DRY_STUDIO").build();
        acousticRigMapper.insert(room);
        assertThat(vocal.getTableRead(f.project(), f.episode()).humanApproved()).isFalse();
        acousticRigMapper.deleteById(room.getId());
        assertThat(vocal.getTableRead(f.project(), f.episode()).humanApproved()).isTrue();
        storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate().eq(StoryboardItem::getId, id)
                .set(StoryboardItem::getDialogue, "改词"));
        assertThat(vocal.getTableRead(f.project(), f.episode()).humanApproved()).isFalse();
        storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate().eq(StoryboardItem::getId, id)
                .set(StoryboardItem::getDialogue, null));
        assertThat(vocal.getTableRead(f.project(), f.episode()).humanApproved()).isTrue();
        casts.update(null, Wrappers.<VoiceCastBindingEntity>lambdaUpdate().eq(VoiceCastBindingEntity::getId, voice.getId())
                .set(VoiceCastBindingEntity::getVoiceCode, "B"));
        assertThat(vocal.getTableRead(f.project(), f.episode()).humanApproved()).isFalse();
        casts.update(null, Wrappers.<VoiceCastBindingEntity>lambdaUpdate().eq(VoiceCastBindingEntity::getId, voice.getId())
                .set(VoiceCastBindingEntity::getVoiceCode, "A"));
        scores.update(null, Wrappers.<VocalActingScoreEntity>lambdaUpdate().eq(VocalActingScoreEntity::getId, line.getId())
                .set(VocalActingScoreEntity::getSourceAudioMediaId, read.renderedAudioMediaId()));
        assertThat(vocal.getTableRead(f.project(), f.episode()).humanApproved()).isFalse();
        assertThatThrownBy(() -> vocal.approveOrGetTableRead(f.project(), approve, owner.getId(), true)).hasMessageContaining("重新审阅");
    }

    @Test
    void absentAddressCannotCollideWithLiteralValue() {
        var absent = dependencies.fingerprint(f.project(), null);
        assertThat(dependencies.fingerprint(f.project(), "  ")).isEqualTo(absent);
        assertThat(dependencies.fingerprint(f.project(), "ABSENT")).isNotEqualTo(absent);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void changedSourceCannotPublishScoreTailFrameOrAutoApproval(boolean auto) throws Exception {
        enable();
        String original = video(25);
        String replacement = video(24);
        long id = shot(f, 1, original).getId();
        var edge = ShotPlanContinuityLinkEntity.builder().projectId(f.project()).sceneId(f.scene())
                .fromShotId(id).toShotId(shot(f, 2, original).getId()).chainGroupId("A")
                .transitionLinkMode("TAIL_TO_HEAD_FRAME").build();
        links.insert(edge);
        var request = new VlmContinuityCriticService.CriticEvaluateRequest("shot", id, original, "2x2", 3,
                60, 40, List.of(), auto, List.of(), "B_TRANSITION", null);
        AFTER_VISION.set(() -> storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                .eq(StoryboardItem::getId, id).set(StoryboardItem::getVideoUrl, MediaReference.of(replacement))));
        try {
            assertThatThrownBy(() -> vlm.evaluate(f.project(), request, actor))
                    .isInstanceOfSatisfying(SupervisionException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo("APPROVAL_EVIDENCE_STALE"));
        } finally {
            AFTER_VISION.remove();
        }
        assertThat(storyboardItemMapper.selectById(id).getVideoUrl()).isEqualTo(MediaReference.of(replacement));
        assertThat(critics.selectCount(Wrappers.<VlmCriticReportEntity>lambdaQuery()
                .eq(VlmCriticReportEntity::getProjectId, f.project()))).isZero();
        assertThat(links.selectById(edge.getId()).getTailFrameMediaId()).isNull();
        assertThat(countEvents(f.project(), "GENERATION_COMPLETED")).isZero();
        assertThat(countEvents(f.project(), "CRITIC_SELF_HEAL_REQUIRED")).isZero();
        assertThat(countEvents(f.project(), "AUTONOMY_AUTO_APPROVED")).isZero();
        var current = dependencies.target(f.project(), "shot", id);
        var retry = new AutonomyPolicyAndScreeningService.EvaluateAutonomyRequest(f.episode(), "shot", id,
                null, "B_TRANSITION", null, true, 0, 0, List.of(), null,
                current.targetVersion(), current.dependencyDigest());
        assertThat(autonomy.evaluateAutonomyGate(f.project(), retry, owner.getId()).autoApproved()).isFalse();
    }

    @Test
    void namedAndOverflowRigKeysRemainEvidenceWithoutBecomingAssetIds() {
        var shot = emptyShot(f);
        var hero = asset(f.project());
        var rig = bible.upsertSceneRig(f.project(), new SeriesBibleService.SceneRigUpsertRequest(1, f.scene(),
                "山门", null, "左侧", "暖色", "向东", null, Map.of("角色甲", "A",
                "9223372036854775808", "B", hero.getId().toString(), "C"), List.of(), null, null), owner.getId());
        var before = signOff.getTargetDiff(f.project(), "shot", shot.getId());
        var evaluation = dependencies.evaluationInput(f.project(), "shot", shot.getId());
        assertThat(evaluation.snapshot()).contains("角色甲", "9223372036854775808");
        var change = new SeriesBibleService.SceneRigUpsertRequest(1, f.scene(), "山门", null, "左侧", "暖色",
                "向东", null, Map.of("角色甲", "D", "9223372036854775808", "B", hero.getId().toString(), "C"),
                List.of(), null, rig.version());
        bible.upsertSceneRig(f.project(), change, owner.getId());
        assertThat(signOff.getTargetDiff(f.project(), "shot", shot.getId()).dependencyDigest())
                .isNotEqualTo(before.dependencyDigest());
    }

    @Test
    void approvedAnimaticIsReadWithoutGovernanceLockAndLegacyOrDriftedRowsArePending() throws Exception {
        long shotId = emptyShot(f).getId();
        var manifest = TimelineManifestEntity.builder().projectId(f.project()).episodeId(f.episode())
                .title("预演").scopeKey("EP:" + f.episode()).videoClipsJson("[]").animaticMediaId("preview").build();
        manifests.insert(manifest);
        var decision = decisions.submit(f.project(), new DecisionInboxService.SubmitDecisionRequest(
                "MILESTONE_LOCK", "ANIMATIC_PRE_VIZ", "确认预演", null, TargetKinds.STORYBOARD_EPISODE, f.episode(),
                List.of(f.episode()), Map.of("manifestId", manifest.getId(), "animaticMediaId", "preview"),
                "DIRECTOR", null, false), owner.getId());
        manifest.setAnimaticDecisionId(decision.id());
        manifests.updateById(manifest);
        decisions.decide(f.project(), decision.id(), new DecisionInboxService.DecideRequest(
                "APPROVE_AND_LOCK", null, List.of(), null, null, null, 0), owner.getId());
        // 其他事务独占治理行时，同集 GET 仍可完成，且不能为此写入任何状态。
        try (var reader = Executors.newSingleThreadExecutor()) {
            transaction.executeWithoutResult(status -> {
                governanceService.lockRowForUpdate(f.project(), TargetKinds.STORYBOARD_EPISODE, f.episode());
                var result = reader.submit(() -> timeline.getPreVideoReadiness(f.project(), f.episode(), null));
                try {
                    assertThat(result.get(5, TimeUnit.SECONDS).animaticApproved()).isTrue();
                } catch (Exception failure) {
                    throw new AssertionError("只读预演不应等待审批锁", failure);
                }
            });
        }
        var signed = inbox.selectById(decision.id());
        inbox.update(null, Wrappers.<DecisionInboxEntity>lambdaUpdate().eq(DecisionInboxEntity::getId, decision.id())
                .set(DecisionInboxEntity::getTargetVersion, null).set(DecisionInboxEntity::getDependencyDigest, null)
                .set(DecisionInboxEntity::getEvidenceSnapshotJson, null).set(DecisionInboxEntity::getApprovalScope, null));
        var legacy = timeline.getPreVideoReadiness(f.project(), f.episode(), null);
        assertThat(legacy.animaticRendered()).isTrue();
        assertThat(legacy.decisionStatus()).isEqualTo("APPROVED_LOCKED");
        assertThat(legacy.animaticApproved()).isFalse();
        String url = "/api/projects/" + f.project() + "/supervision/phase2a/timeline/pre-video-readiness?episodeId=" + f.episode();
        var response = rawRequest(jwt(owner), "GET", url, null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(response.body()).at("/data/animaticApproved").booleanValue()).isFalse();
        inbox.updateById(signed);
        assertThat(timeline.getPreVideoReadiness(f.project(), f.episode(), null).animaticApproved()).isTrue();
        storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate().eq(StoryboardItem::getId, shotId)
                .set(StoryboardItem::getVersion, 1));
        var drifted = rawRequest(jwt(owner), "GET", url, null);
        assertThat(drifted.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(drifted.body()).at("/data/animaticApproved").booleanValue()).isFalse();
    }

    @Test
    void lookdevUsesParentAssetAndOnlyMatchingTypedAnchors() {
        var hero = asset(f.project());
        var item = AssetItem.builder().id(90001L).assetId(hero.getId()).name("定妆").itemType("character").build();
        assetItems.insert(item);
        var variant = BibleCharacterVariantEntity.builder().id(80001L).projectId(f.project())
                .characterAssetId(hero.getId()).variantCode("DUSK").variantName("黄昏").appearanceTraits("蓝衣").build();
        variantMapper.insert(variant);
        var look = anchor("CHARACTER_VARIANT", variant.getId());
        var unrelatedProp = anchor("PROP", variant.getId());
        var unrelatedCharacter = anchor("CHARACTER_VARIANT", hero.getId());
        var prop = anchor("PROP", hero.getId());
        var main = dependencies.target(f.project(), TargetKinds.ASSET, hero.getId());
        var child = dependencies.target(f.project(), TargetKinds.ASSET_ITEM, item.getId());
        for (var unrelated : List.of(unrelatedProp, unrelatedCharacter)) {
            unrelated.setHeightCm(BigDecimal.valueOf(181));
            anchors.updateById(unrelated);
        }
        assertThat(dependencies.target(f.project(), TargetKinds.ASSET, hero.getId())).isEqualTo(main);
        assertThat(dependencies.target(f.project(), TargetKinds.ASSET_ITEM, item.getId())).isEqualTo(child);
        var pendingMain = lookdevDecision(TargetKinds.ASSET, hero.getId());
        var pendingChild = lookdevDecision(TargetKinds.ASSET_ITEM, item.getId());
        for (var relevant : List.of(look, prop)) {
            var previousMain = dependencies.target(f.project(), TargetKinds.ASSET, hero.getId());
            var previousChild = dependencies.target(f.project(), TargetKinds.ASSET_ITEM, item.getId());
            relevant.setHeightCm(BigDecimal.valueOf(183));
            anchors.updateById(relevant);
            assertThat(dependencies.target(f.project(), TargetKinds.ASSET, hero.getId()).dependencyDigest())
                    .isNotEqualTo(previousMain.dependencyDigest());
            assertThat(dependencies.target(f.project(), TargetKinds.ASSET_ITEM, item.getId()).dependencyDigest())
                    .isNotEqualTo(previousChild.dependencyDigest());
            if (relevant == look) {
                refuse(pendingMain);
                refuse(pendingChild);
            }
        }
    }

    private long lookdevDecision(String kind, long id) {
        return decisions.submit(f.project(), new DecisionInboxService.SubmitDecisionRequest("MILESTONE_LOCK",
                "ASSET_LOOKDEV", "定妆", null, kind, id, null, Map.of(), "DIRECTOR", null, false), owner.getId()).id();
    }

    private VisualAnchorMatrixEntity anchor(String kind, long id) {
        var row = VisualAnchorMatrixEntity.builder().projectId(f.project()).targetKind(kind).targetId(id)
                .completenessScore(100).gatePassed(1).build();
        anchors.insert(row);
        return row;
    }

    private void checkCaches(long id, int version) {
        assertThat(boards.getItemById(id).getVersion()).isEqualTo(version);
        assertThat(boards.listItems(f.board())).singleElement().satisfies(row -> assertThat(row.getVersion()).isEqualTo(version));
        assertThat(boards.listItemsByScene(f.scene())).singleElement().satisfies(row -> assertThat(row.getVersion()).isEqualTo(version));
        assertThat(boards.getStatistics(f.board()).itemCount()).isOne();
    }

    @Test
    void realWritersIncrementOneRevisionAndRollbackLeavesWarmCache() throws Exception {
        var scene = Asset.builder().projectId(f.project()).ownerType(1).ownerId(owner.getId())
                .userId(owner.getId()).type("scene").name("山门").build();
        assetMapper.insert(scene);
        var location = AssetItem.builder().assetId(scene.getId()).name("山门外景").itemType("scene").build();
        assetItems.insert(location);
        var shot = emptyShot(f);
        shot.setSceneAssetItemId(location.getId());
        storyboardItemMapper.updateById(shot);
        long id = shot.getId();
        checkCaches(id, 0);
        transaction.executeWithoutResult(status -> {
            gateway.lockContent(f.project(), id);
            gateway.revise(f.project(), id, 0, Map.of("video_prompt", "回滚"), owner.getId());
            status.setRollbackOnly();
        });
        assertThat(caches.getCache("storyboardItem").get(id)).isNotNull();
        checkCaches(id, 0);
        var token = mcpCredentials.issue(String.valueOf(f.project()), actor, "镜头", McpProjectCredentials.READ_WRITE, 3600).token();
        var result = callMcpRpc(token, "tools/call", Map.of("name", "fusion_prompt_set", "arguments", Map.of(
                "projectId", String.valueOf(f.project()), "targetKind", "shot", "targetId", String.valueOf(id),
                "requestId", "write-shot", "expectedVersion", 0, "slot", "videoPrompt", "text", "入山")));
        assertThat(result.at("/structuredContent/ok").asBoolean()).as(result.toString()).isTrue();
        checkCaches(id, 1);
        compiler.compilePrompt(f.project(), new VideoPromptCompilerService.VideoPromptCompileRequest(f.episode(),
                f.scene(), id, "H3_DEFAULT", 3.0, new VideoPromptCompilerService.VideoPromptSlots(
                "林舟黑色短发，身穿深蓝色长风衣", "山门外景，左侧冷光与暖色轮廓光", "MCU 中近景，保持轴线", "缓慢推镜",
                "林舟站在山门的左侧石柱旁", "林舟凝神望向山门右侧远处的灯火", "定格在人物的右侧脸，视线向右", "写实电影质感，禁止变形"),
                List.of(), false, true, null, null, null), owner.getId(), true);
        checkCaches(id, 2);
        assertThat(boards.getById(f.board()).getTotalDuration()).isEqualTo(3);
        timeline.bindDialogueAudio(f.project(), new AnimaticAndTimelineService.DialogueAudioBindRequest(
                f.episode(), f.scene(), id, null, "A", "出发", null, true, 2.0, 0, true, null), actor, true);
        checkCaches(id, 3);
        assertThat(boards.getById(f.board()).getTotalDuration()).isEqualTo(2);
        var path = tempDir.resolve("frame.png");
        writePng(path, 320, 200, Color.GREEN);
        var image = intake(path, "frame.png", "image/png", "frame", f.project(), actor);
        new FormalShootFixture(approvalContext).prepare(f.project(), f.episode(), owner.getId(), null, List.of(id), null);
        router.renderBTier25dMotion(f.project(), new ModelTierCapabilityRouterService.Render25dRequest(
                id, image, "SLOW_PUSH_IN", 2.0, 320, 180, 24, true), actor, true);
        checkCaches(id, 4);
        var saved = boards.getItemById(id).getGeneratedVideoUrl();
        router.renderBTier25dMotion(f.project(), new ModelTierCapabilityRouterService.Render25dRequest(
                id, image, "SLOW_PULL_OUT", 2.0, 320, 180, 24, false), actor, true);
        checkCaches(id, 5);
        assertThat(boards.getItemById(id).getGeneratedVideoUrl()).isEqualTo(saved);
        lock(f, "shot", id, owner);
        checkCaches(id, 6);
    }

    @Test
    void surgeryAndZeroCostAdoptionInvalidateWarmedListsAndRetainAtomicVersions() throws Exception {
        String source = video(25);
        long id = shot(f, 1, source).getId();
        checkCaches(id, 0);
        var plan = surgery.createSurgeryPlan(f.project(), new SubShotSurgeryAndMangaFxService.SurgeryPlanCreateRequest(
                id, source, List.of(new TimeRangeMs(0, 2500)), List.of(), "SPEED_RAMP_TRIM", null, null, null), actor, true);
        surgery.executeSurgerySplice(f.project(), plan.id(),
                new SubShotSurgeryAndMangaFxService.SurgerySpliceRequest(null, 1.0, true, false, null, null), actor, true);
        checkCaches(id, 1);
        var spliced = boards.getItemById(id);
        assertThat(spliced.getVideoUrl()).isEqualTo(spliced.getGeneratedVideoUrl()).isNotEqualTo(MediaReference.of(source));
        critics.insert(VlmCriticReportEntity.builder().projectId(f.project()).targetKind("shot").targetId(id)
                .mediaResourceId(MediaReference.id(spliced.getGeneratedVideoUrl())).providerMode("LOCAL_DETERMINISTIC")
                .overallScore(30).verdict("SELF_HEAL_REQUIRED").defectFramesJson(mapper.writeValueAsString(
                        List.of(Map.of("timestampSec", 2.35, "code", "IDENTITY_BLEED")))).build());
        var wall = triage.buildAttentionTriage(f.project(), new Build(f.episode()), actor);
        var preview = wall.previews().getFirst();
        var adopt = new Decide(f.episode(), wall.revision(), Decision.ADOPT_ZERO_COST_PREVIEW, preview.getId(), true);
        storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate().eq(StoryboardItem::getId, id)
                .set(StoryboardItem::getVideoUrl, MediaReference.of(source)));
        assertThatThrownBy(() -> triage.decideAttentionTriage(f.project(), adopt, actor, true))
                .hasMessageContaining("重新生成审片");
        assertThat(countEvents(f.project(), "ATTENTION_TRIAGE_DECIDED")).isZero();
        storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate().eq(StoryboardItem::getId, id)
                .set(StoryboardItem::getVideoUrl, spliced.getVideoUrl()));
        triage.decideAttentionTriage(f.project(), adopt, actor, true);
        checkCaches(id, 2);
        assertThat(boards.getItemById(id).getVideoUrl()).isEqualTo(MediaReference.of(preview.getPreviewMediaId()));
        assertThat(countEvents(f.project(), "ATTENTION_TRIAGE_DECIDED")).isOne();
    }

    @Test
    void onlyContentChangesDirtyReachableShotsAndOutboxRollsBackWithThem() {
        long upstream = emptyShot(f).getId();
        long dependent = emptyShot(f).getId();
        long unrelated = emptyShot(f).getId();
        impact.addEdge(f.project(), "shot", upstream, "shot", dependent, "CONTINUITY");
        transaction.executeWithoutResult(status -> {
            gateway.lockContent(f.project(), upstream);
            gateway.revise(f.project(), upstream, 0, Map.of("video_prompt", "雨停"), owner.getId());
            assertThat(countEvents(f.project(), "LINEAGE_DIRTY_PROPAGATED")).isOne();
            status.setRollbackOnly();
        });
        assertThat(countEvents(f.project(), "LINEAGE_DIRTY_PROPAGATED")).isZero();
        assertThat(governanceService.getSnapshot(f.project(), "shot", dependent).state()).isEqualTo("DRAFT");
        transaction.executeWithoutResult(status -> {
            gateway.lockContent(f.project(), upstream);
            gateway.revise(f.project(), upstream, 0, Map.of("video_prompt", "雨落"), owner.getId());
        });
        assertThat(governanceService.getSnapshot(f.project(), "shot", dependent).state()).isEqualTo("DIRTY");
        assertThat(governanceService.getSnapshot(f.project(), "shot", unrelated).state()).isEqualTo("DRAFT");
        transaction.executeWithoutResult(status -> {
            gateway.lockContent(f.project(), upstream);
            gateway.revise(f.project(), upstream, 1, Map.of("video_prompt", "雨落"), owner.getId());
        });
        lock(f, "shot", upstream, owner);
        assertThat(countEvents(f.project(), "LINEAGE_DIRTY_PROPAGATED")).isOne();
        assertThat(boards.getItemById(upstream).getVersion()).isEqualTo(3);
    }

    @Test
    void concurrentSameRevisionHasOneWinnerAndTypedConflicts() throws Exception {
        long id = emptyShot(f).getId();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(6)) {
            var futures = new ArrayList<Future<String>>();
            for (int i = 0; i < 6; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        transaction.executeWithoutResult(status -> {
                            gateway.lockContent(f.project(), id);
                            gateway.revise(f.project(), id, 0, Map.of("video_prompt", "镜头" + index), owner.getId());
                        });
                        return "OK";
                    } catch (SupervisionException ex) {
                        return ex.getErrorCode();
                    }
                }));
            }
            start.countDown();
            int winners = 0;
            for (var future : futures) {
                String result = future.get(20, TimeUnit.SECONDS);
                assertThat(result).isIn("OK", "VERSION_CONFLICT");
                if (result.equals("OK")) {
                    winners++;
                }
            }
            assertThat(winners).isOne();
        }
        checkCaches(id, 1);
    }
}
