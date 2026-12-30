package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;
import com.stonewu.fusion.mapper.media.MediaBindingMapper;
import com.stonewu.fusion.entity.media.MediaBindingEntity;
import com.stonewu.fusion.service.media.MediaBindingObserver;
import com.stonewu.fusion.service.resource.model.ResourceMutation;
import com.stonewu.fusion.service.resource.model.ResourceChange;
import com.stonewu.fusion.service.canvas.run.CanvasRunData;
import com.stonewu.fusion.service.canvas.model.CanvasNodeKind;
import com.stonewu.fusion.service.canvas.run.media.CanvasMediaInput;
import com.stonewu.fusion.mapper.project.ProjectMemberMapper;
import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.entity.supervision.phase3a.SoundscapeCueAssetEntity;
import com.stonewu.fusion.mapper.supervision.phase3a.SoundscapeCueAssetMapper;
import com.stonewu.fusion.entity.supervision.phase4a.MangaFxLayerSpecEntity;
import com.stonewu.fusion.dto.supervision.phase5b.Phase5b;
import com.stonewu.fusion.service.supervision.WorkbenchEvidence;
import com.stonewu.fusion.entity.supervision.phase4a.VocalActingScoreEntity;
import com.stonewu.fusion.service.supervision.phase4a.SubShotSurgeryAndMangaFxService;
import com.stonewu.fusion.service.storyboard.retake.StoryboardRetakes;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.service.storyboard.retake.RetakeOperation;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aMediaCompositorHelper;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import com.stonewu.fusion.entity.media.MediaResourceEntity;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.phase5a.KinematicActionAndHitStopService;
import com.stonewu.fusion.service.supervision.CanonicalTargetKey;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.entity.supervision.phase4b.AgentWorkbenchSessionEntity;
import com.stonewu.fusion.service.supervision.phase5b.StudioCopyFixture;
import java.awt.Color;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.TestMethodOrder;
import com.stonewu.fusion.service.generation.job.GenerationRequestCommands;
import org.springframework.core.env.MapPropertySource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.test.context.TestPropertySource;
import java.time.LocalDateTime;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.production.ProductionProtocol;
import com.stonewu.fusion.service.production.ProductionScenes;
import com.stonewu.fusion.service.editor.EditorProtocol;
import com.stonewu.fusion.mapper.production.ProductionEntryMapper;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.mapper.editor.EditorProjectMapper;
import com.stonewu.fusion.entity.editor.EditorProject;
import com.stonewu.fusion.entity.supervision.IdempotencyLedgerEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.MediaPrecheckEntity;
import com.stonewu.fusion.mapper.supervision.MediaPrecheckMapper;
import com.stonewu.fusion.service.generation.job.GenerationProviderInputs;
import com.stonewu.fusion.service.generation.job.GenerationModelSnapshot;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import org.springframework.transaction.support.TransactionTemplate;
import com.stonewu.fusion.entity.supervision.phase4b.WorldStateSnapshotEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VisualAnchorMatrixEntity;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineManifestEntity;
import com.stonewu.fusion.mapper.supervision.phase4a.TableReadSessionMapper;
import com.stonewu.fusion.entity.supervision.phase4a.TableReadSessionEntity;
import com.stonewu.fusion.service.system.SystemConfigService;
import com.stonewu.fusion.mapper.system.SystemConfigMapper;
import com.stonewu.fusion.entity.system.SystemConfig;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.StoryboardMutationGateway;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.entity.supervision.phase4a.ShotReferencePackEntity;
import com.stonewu.fusion.security.SecurityUserDetails;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.mapper.supervision.phase2a.PromptShotSpecMapper;
import com.stonewu.fusion.entity.supervision.phase2a.PromptShotSpecEntity;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts;
import com.stonewu.fusion.service.generation.job.PaidDispatchService;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeEpisodeContractMapper;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeEpisodeContractEntity;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService;
import com.stonewu.fusion.mapper.supervision.phase3b.ModelCapabilityProfileMapper;
import com.stonewu.fusion.entity.supervision.phase3b.ModelCapabilityProfileEntity;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.supervision.LayeredModelDefaultPolicyService;
import com.stonewu.fusion.entity.generation.ImageTask;
import com.stonewu.fusion.service.generation.job.GenerationSubmissionService;
import com.stonewu.fusion.mapper.generation.GenerationSubmissionMapper;
import com.stonewu.fusion.entity.generation.GenerationSubmissionEntity;
import com.stonewu.fusion.service.generation.job.GenerationSubmission;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.service.generation.job.GenerationJobRepository;
import com.stonewu.fusion.service.generation.job.GenerationJobException;
import com.stonewu.fusion.service.supervision.FormalAdmissionService;
import com.stonewu.fusion.service.supervision.DispatchGuard;
import com.stonewu.fusion.service.supervision.phase5a.DeltaReviewAndProviderGatewayService;
import com.stonewu.fusion.entity.supervision.ComputeLedgerEntity;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.mapper.ai.ApiConfigMapper;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.mapper.ai.AiModelMapper;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
import com.stonewu.fusion.service.supervision.LayeredModelDefaultPolicyService.Layer;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import com.fasterxml.jackson.databind.JsonNode;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import org.assertj.core.api.ThrowableAssert;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import java.util.UUID;
import java.math.BigDecimal;
import java.util.Map;
import java.util.List;
import org.springframework.context.ApplicationContext;

/** 保护先查原回执、再准入、按单发单和前置产物隔离。所有依赖使用实际 Spring Bean 和容器。 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = "app.editor.pilot-projects=1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32")
class SupervisionWave61bAdmissionRoutingReplayIT extends SupervisionPhase5IntegrationSupport {
    @Autowired
    ApplicationContext context;
    @Autowired
    GenerationSubmissionService submissions;
    @Autowired
    GenerationJobRepository jobs;
    @Autowired
    PaidDispatchService paid;
    @Autowired
    FormalAdmissionService admission;
    @Autowired
    SystemConfigService settings;
    @Autowired
    ModelTierCapabilityRouterService router;
    @Autowired
    LayeredModelDefaultPolicyService defaults;
    @Autowired
    GenerationSubmissionMapper records;
    @Autowired
    ShotTierRoutingPlanMapper plans;
    @Autowired
    ModelCapabilityProfileMapper profiles;
    @Autowired
    MediaResourceMapper media;

    private User owner;
    private CanvasActor actor;
    private Fixture project;
    private StoryboardItem shot;
    private ApiConfig api;
    private AiModel primary;
    private AiModel textModel;
    private FormalShootFixture setup;
    private String token;
    private String credential;

    @BeforeEach
    void prepare() {
        flyway.validate();
        owner = user();
        actor = new CanvasActor(owner.getId(), null);
        project = fixture(owner, 1);
        shot = emptyShot(project);
        shot.setVideoPrompt("雨夜的街角，青年抬头看向窗外");
        shot.setDuration(BigDecimal.valueOf(4));
        shot.setVersion(7);
        storyboardItemMapper.updateById(shot);
        var grant = mcpCredentials.issue(Long.toString(project.project()), actor, "执行",
                McpProjectCredentials.READ_WRITE, 3600);
        token = grant.token();
        credential = grant.credentialId();
        var identity = new SecurityUserDetails(owner, List.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(identity, null, identity.getAuthorities()));
        api = ApiConfig.builder().name("隔离受理" + owner.getId()).platform("openai_compatible")
                .apiUrl("http://127.0.0.1:" + port + "/admission-only").apiKey(UUID.randomUUID().toString()).build();
        context.getBean(ApiConfigMapper.class).insert(api);
        primary = model("PRIMARY", 3);
        textModel = model("TEXT", 1);
        setup = new FormalShootFixture(context);
    }

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
    }

    private AiModel model(String code, int kind) {
        var row = AiModel.builder().name(code).code(code + owner.getId()).modelType(kind).status(1)
                .apiConfigId(api.getId()).modelProtocol("openai")
                .config("{\"supportReferenceImages\":true,\"referenceImageInputFormats\":[\"data_uri\"]}").build();
        context.getBean(AiModelMapper.class).insert(row);
        return row;
    }

    private String approve() throws Exception {
        return setup.prepare(project.project(), project.episode(), owner.getId(), primary.getId(),
                List.of(shot.getId()), shot.getVideoPrompt());
    }

    private VideoTask video() {
        return VideoTask.builder().projectId(project.project()).shotId(shot.getId())
                .modelId(primary.getId()).prompt("未编译的输入").duration(5).ratio("16:9").count(1).build();
    }

    private GenerationSubmission submit(VideoTask input, String key) {
        return submissions.video(input, key, ResourceCommandContext.user(actor, null), null);
    }

    private JsonNode call(boolean batch, String key) throws Exception {
        var args = Map.of("projectId", String.valueOf(project.project()), "sceneId", String.valueOf(project.scene()),
                "requestId", key, batch ? "shotIds" : "shotId", batch ? List.of(shot.getId().toString())
                        : shot.getId().toString(), "orchestrationModelId", textModel.getId().toString());
        return callMcpRpc(token, "tools/call", Map.of("name", batch ? "fusion_storyboard_video_batch_generate"
                : "fusion_storyboard_video_generate", "arguments", args)).path("structuredContent");
    }

    private void blocked(ThrowableAssert.ThrowingCallable action, String code) {
        assertThatThrownBy(action).isInstanceOfSatisfying(SupervisionException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    @Test
    void guidesAndTableReadCanBeMadeBeforeApprovalButCannotBePromoted() throws Exception {
        var guide = ImageTask.builder().projectId(project.project()).guideShotId(shot.getId())
                .modelId(model("GUIDE", 2).getId()).count(1).prompt("定妆照").build();
        var accepted = submissions.image(guide, "guide", ResourceCommandContext.user(actor, null), null);
        assertThat(records.selectById(accepted.id()).getPurpose()).isEqualTo("ANIMATIC_GUIDE_FRAME");
        var preview = approve();
        var session = context.getBean(TableReadSessionMapper.class).selectOne(Wrappers.<TableReadSessionEntity>lambdaQuery()
                .eq(TableReadSessionEntity::getProjectId, project.project()));
        assertThat(media.selectById(session.getRenderedAudioMediaId()).getPurpose()).isEqualTo("TABLE_READ_VOICE_SAMPLE");
        var gateway = context.getBean(StoryboardMutationGateway.class);
        for (String source : List.of(preview, session.getRenderedAudioMediaId(),
                anchors.selectOne(Wrappers.<VisualAnchorMatrixEntity>lambdaQuery()
                        .eq(VisualAnchorMatrixEntity::getProjectId, project.project())).getPropDetailMediaId())) {
            blocked(() -> context.getBean(TransactionTemplate.class).executeWithoutResult(status ->
                    gateway.patch(CanvasValueType.SHOT, shot.getId(), 7,
                            Map.of("generated_video_url", MediaReference.of(source)), false)), "ARTIFACT_PURPOSE_MISMATCH");
        }
        assertThat(storyboardItemMapper.selectById(shot.getId()).getGeneratedVideoUrl()).isNull();
    }

    // 使用已授权的历史整场计划，验证凭据、版本、有效期和六项门禁均在消费前生效。
    private Map<String, Object> delegatedRequest() throws Exception {
        long id = project.project();
        var json = context.getBean(CanvasJson.class);
        var scope = new EditorProtocol.Scope(id, actor, "plan", null, null);
        var scene = context.getBean(ProductionScenes.class).snapshot(scope,
                new ProductionProtocol.Version(Long.toString(project.scene()), 0));
        var input = media.selectById(anchors.selectOne(Wrappers.<VisualAnchorMatrixEntity>lambdaQuery()
                .eq(VisualAnchorMatrixEntity::getProjectId, id)).getPropDetailMediaId());
        var source = new ProductionProtocol.Source(input.getId(), input.getVersion(), input.getContentHash());
        var request = new ProductionProtocol.PlanRequest(scene.scene(), scene.scriptRevisionId(), scene.shots(),
                List.of(new ProductionProtocol.Input(1, "IMAGE", 1, source, null, null, null, null, "首帧")),
                new ProductionProtocol.Workflow(primary.getId().toString(), "1", "1", json.hash(source)),
                shot.getVideoPrompt(), 5, "16:9", "720p", "1", "NATIVE", null, null, null);
        var body = Map.of("scene", scene, "request", request, "ports", List.of(), "warnings", List.of(),
                "reviewDigest", json.hash(List.of()), "releases", Map.of(),
                "signedRoutes", paid.routeDigests(id, List.of(shot.getId())));
        var plan = ProductionEntry.builder().projectId(id).actorId(owner.getId()).projectEpoch(1)
                .id(UUID.randomUUID().toString()).kindCode("PLAN").subjectId(Long.toString(project.scene()))
                .stateCode("AUTHORIZED").sequenceNo(1).stateVer(2).leaseEpoch(0)
                .grantId(UUID.randomUUID().toString()).bodyJson(json.write(body)).digest(json.hash(body))
                .resultJson(json.write(Map.of("delegateCredentialId", credential)))
                .createdAt(LocalDateTime.now()).expiresAt(LocalDateTime.now().plusHours(1)).build();
        context.getBean(EditorProjectMapper.class).insert(EditorProject.builder().projectId(id).actorId(owner.getId())
                .modeCode("STUDIO").epoch(1).releases("{}").build());
        context.getBean(ProductionEntryMapper.class).insert(plan);
        return Map.of("projectId", String.valueOf(id), "requestId", "delegated", "planId", plan.getId(),
                "planVersion", 1, "snapshotDigest", plan.getDigest());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ANIMATIC_APPROVED", "TABLE_READ_APPROVED", "VIEW_AWARE_REF_PACK",
            "EPISTEMIC_NO_LEAK", "WORLD_STATE_CONTINUITY_PASS", "PROMPT_8DIM_COMPLETE"})
    void eachMissingPrerequisiteRejectsAllPathsBeforeBilling(String gate) throws Exception {
        approve();
        long id = project.project();
        var delegate = delegatedRequest();
        switch (gate) {
            case "ANIMATIC_APPROVED" -> context.getBean(TimelineManifestMapper.class).delete(
                    Wrappers.<TimelineManifestEntity>lambdaQuery().eq(TimelineManifestEntity::getProjectId, id));
            case "TABLE_READ_APPROVED" -> context.getBean(TableReadSessionMapper.class).delete(
                    Wrappers.<TableReadSessionEntity>lambdaQuery().eq(TableReadSessionEntity::getProjectId, id));
            case "VIEW_AWARE_REF_PACK" -> packs.delete(Wrappers.<ShotReferencePackEntity>lambdaQuery()
                    .eq(ShotReferencePackEntity::getProjectId, id));
            case "EPISTEMIC_NO_LEAK" -> context.getBean(NarrativeEpisodeContractMapper.class).delete(
                    Wrappers.<NarrativeEpisodeContractEntity>lambdaQuery().eq(NarrativeEpisodeContractEntity::getProjectId, id));
            case "WORLD_STATE_CONTINUITY_PASS" -> states.delete(Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                    .eq(WorldStateSnapshotEntity::getProjectId, id));
            case "PROMPT_8DIM_COMPLETE" -> context.getBean(PromptShotSpecMapper.class).update(null,
                    Wrappers.<PromptShotSpecEntity>lambdaUpdate().eq(PromptShotSpecEntity::getProjectId, id)
                            .set(PromptShotSpecEntity::getTargetVersion, 6));
            default -> throw new AssertionError(gate);
        }
        assertThat(admission.missing(id, shot)).contains(gate);
        for (boolean batch : List.of(false, true)) {
            var denied = call(batch, "submit-" + batch);
            assertThat(denied.at("/error/code").asText()).as(denied.toString()).isEqualTo("FORMAL_ADMISSION_DENIED");
            assertThat(denied.toString()).contains(gate);
        }
        var deniedH3 = callMcpRpc(token, "tools/call", Map.of("name", "fusion_production_execute",
                "arguments", delegate)).path("structuredContent");
        assertThat(deniedH3.at("/error/code").asText()).as(deniedH3.toString()).isEqualTo("FORMAL_ADMISSION_DENIED");
        assertThat(deniedH3.toString()).contains(gate);
        assertThat(context.getBean(ProductionEntryMapper.class).selectById((String) delegate.get("planId")).getStateCode())
                .isEqualTo("AUTHORIZED");
        blocked(() -> submit(video(), "rest"), "FORMAL_ADMISSION_DENIED");
        var h3 = video();
        h3.setShotId(null);
        h3.setProductionShots(Map.of(shot.getId(), 7));
        blocked(() -> submissions.videoFrozen(h3, "production:" + shot.getId(),
                ResourceCommandContext.user(actor, null), null, primary, "unreachable", null), "FORMAL_ADMISSION_DENIED");
        String channel = "api:" + api.getId();
        var retry = new Phase5aContracts.Gateway("VIDEO", channel, primary.getCode(), "shot", shot.getId(),
                1, "TIMEOUT", 1200L, channel, primary.getCode(), primary.getId());
        var approval = governanceService.issueOverrideAuthorization(id, null, TargetKinds.STORYBOARD_EPISODE,
                project.episode(), "SINGLE_USE", owner.getId(), "批准重试", 10);
        var scope = new SupervisionRequestContext.Scope(null, null, approval.getAuthToken(), false);
        blocked(() -> SupervisionRequestContext.runWith(scope, () ->
                        context.getBean(DeltaReviewAndProviderGatewayService.class).executeOrRecord(id, retry, actor)),
                "FORMAL_ADMISSION_DENIED");
        var checkout = workbenchService.checkoutWorkbench(id, new AgentWorkbenchAndWorldContinuityService.CheckoutRequest(
                null, "VIDEO_SUBMIT", "SHOT:" + shot.getId(), "worker", null, 1, 2000, null), owner.getId());
        var forged = new AgentWorkbenchAndWorldContinuityService.CommitRequest(checkout.session().id(), "worker",
                checkout.session().gateChecklist(), false, null, checkout.leaseTokens());
        blocked(() -> workbenchService.commitWorkbenchStage(id, forged, owner.getId()), "GATE_CHECKLIST_INCOMPLETE");
        assertThat(records.selectCount(Wrappers.<GenerationSubmissionEntity>lambdaQuery()
                .eq(GenerationSubmissionEntity::getProjectId, id))).isZero();
        assertThat(ledger.selectCount(Wrappers.<ComputeLedgerEntity>lambdaQuery()
                .eq(ComputeLedgerEntity::getProjectId, id))).isZero();
    }

    @Test
    void layeredDefaultsAndFallbackReachTheThirdProfileWithoutDefaultEscape() throws Exception {
        approve();
        long projectId = project.project();
        var second = model("NEXT", 3);
        var third = model("LAST", 3);
        var fourth = model("OTHER", 3);
        for (var model : List.of(second, third, fourth)) {
            setup.permit(projectId, model);
        }
        String role = ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT.name();
        String user = owner.getId().toString();
        var layers = List.of(Layer.SYSTEM, Layer.USER, Layer.PROJECT, Layer.ROLE);
        var models = List.of(fourth, third, second, primary);
        for (int index = 0; index < layers.size(); index++) {
            var layer = layers.get(index);
            defaults.put(projectId, layer, layer == Layer.ROLE ? role : layer == Layer.USER ? user : "*",
                    GenerationKind.VIDEO, models.get(index).getId());
            assertThat(defaults.resolve(projectId, role, owner.getId(), GenerationKind.VIDEO).orElseThrow().getId())
                    .isEqualTo(models.get(index).getId());
        }
        setup.profile(projectId, second.getCode(), third.getCode());
        setup.profile(projectId, third.getCode(), null);
        profiles.update(null, Wrappers.<ModelCapabilityProfileEntity>lambdaUpdate()
                .eq(ModelCapabilityProfileEntity::getProjectId, projectId)
                .eq(ModelCapabilityProfileEntity::getModelCode, primary.getCode())
                .set(ModelCapabilityProfileEntity::getFallbackModelCode, second.getCode()));
        var plan = router.classifyAndRouteShot(projectId, new ModelTierCapabilityRouterService.ClassifyAndRouteRequest(
                project.episode(), shot.getId(), "A_CORE", "DIALOGUE_ACTING", 4, 20, false, 2,
                null, null, List.of(), null, 4.0, false, null));
        assertThat(plan.fallbackChain()).containsExactly(primary.getCode(), second.getCode(), third.getCode());
        profiles.update(null, Wrappers.<ModelCapabilityProfileEntity>lambdaUpdate()
                .eq(ModelCapabilityProfileEntity::getProjectId, projectId)
                .eq(ModelCapabilityProfileEntity::getModelCode, second.getCode())
                .set(ModelCapabilityProfileEntity::getEnabled, 0));
        var failure = new ModelTierCapabilityRouterService.ReportOutcomeRequest(shot.getId(), "TIMEOUT", null, null);
        var routed = router.reportRouteOutcomeAndFallback(projectId, failure, owner.getId()).plan();
        assertThat(routed.attemptIndex()).isEqualTo(2);
        assertThat(routed.planVersion()).isGreaterThan(plan.planVersion());
        var accepted = submit(video(), "third");
        var job = jobs.jobs(accepted.id()).getFirst();
        assertThat(job.modelId()).isEqualTo(third.getId());
        assertThat(job.input().path("dialect").asText()).isEqualTo(routed.dialectFamily());
        assertThat(job.input().path("prompt").asText()).isEqualTo(routed.compiledDialectPrompt());
        assertThat(job.input().path("duration").asInt()).isEqualTo(4);
        paid.beforeSend(accepted, job);
        var actual = context.getBean(GenerationProviderInputs.class).video(job, accepted, api, true);
        assertThat(actual.getModelId()).isEqualTo(third.getId());
        assertThat(actual.getPrompt()).isEqualTo(routed.compiledDialectPrompt());
        assertThat(actual.getDuration()).isEqualTo(4);
        assertThat(actual.getDialect()).isEqualTo(routed.dialectFamily());
        job.input().put("duration", 9);
        blocked(() -> paid.beforeSend(accepted, job), "ROUTING_PLAN_STALE");
        assertThat(router.reportRouteOutcomeAndFallback(projectId, failure, owner.getId()).exhaustedEscalated()).isTrue();
        blocked(() -> submit(video(), "stop"), "EXHAUSTED_ESCALATED");
    }

    @Test
    void acceptedMcpReceiptSurvivesGuardAndNewRevision() throws Exception {
        approve();
        var accepted = call(false, "root-v7");
        assertThat(accepted.path("ok").asBoolean()).as(accepted.toString()).isTrue();
        var run = accepted.at("/data/runId").asText();
        assertThat(run).isNotBlank();
        var row = requests.selectOne(Wrappers.<IdempotencyLedgerEntity>lambdaQuery()
                .eq(IdempotencyLedgerEntity::getProjectId, project.project())
                .eq(IdempotencyLedgerEntity::getRequestId, "root-v7"));
        assertThat(mapper.readTree(row.getFirstBindingJson()).at("/targets/" + shot.getId() + "/version").asInt())
                .isEqualTo(7);
        settings.setValue(DispatchGuard.KEY, "true");
        try {
            storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate().eq(StoryboardItem::getId, shot.getId())
                    .set(StoryboardItem::getVersion, 8).set(StoryboardItem::getVideoUrl, "v8.mp4"));
            var replay = call(false, "root-v7");
            assertThat(replay.at("/data/replayed").asBoolean()).isTrue();
            assertThat(replay.at("/data/runId").asText()).isEqualTo(run);
            assertThat(call(true, "blocked").at("/error/code").asText()).isEqualTo("DISPATCH_GUARD_ACTIVE");
            textModel = model("CHANGED", 1);
            assertThat(call(false, "root-v7").at("/error/code").asText()).isEqualTo("IDEMPOTENCY_PARAM_DRIFT");
        } finally {
            settings.setValue(DispatchGuard.KEY, "false");
        }
    }

    @Test
    void verifiedEvidenceAllowsCommitAndFrozenDispatch() throws Exception {
        long id = project.project();
        var sample = tempDir.resolve("critic-" + id + ".mp4");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "testsrc2=s=320x180:r=25:d=2",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", sample.toString()), 60);
        String source = intake(sample, "critic.mp4", "video/mp4", "critic-" + id, id, actor);
        context.getBean(MediaPrecheckMapper.class).insert(MediaPrecheckEntity.builder().projectId(id)
                .targetKind("shot").targetId(shot.getId()).mediaResourceId(source).status("PASSED")
                .summaryJson("{}").passed(1).build());
        critics.insert(VlmCriticReportEntity.builder().projectId(id).targetKind("shot").targetId(shot.getId())
                .mediaResourceId(source).providerMode("LOCAL_DETERMINISTIC").overallScore(98).verdict("PASS").build());
        approve();
        var session = workbenchService.checkoutWorkbench(id, new AgentWorkbenchAndWorldContinuityService.CheckoutRequest(
                null, "VIDEO_SUBMIT", "SHOT:" + shot.getId(), "worker", null, 1, 2000, null), owner.getId());
        var commit = new AgentWorkbenchAndWorldContinuityService.CommitRequest(session.session().id(), "worker",
                List.of(), false, null, session.leaseTokens());
        assertThat(workbenchService.commitWorkbenchStage(id, commit, owner.getId()).sessionStatus()).isEqualTo("COMMITTED");
        var input = video();
        input.setProductionShots(Map.of(shot.getId(), 7));
        input.setShotId(null);
        input.setSignedRoutes(paid.routeDigests(id, List.of(shot.getId())));
        input.setPrompt(shot.getVideoPrompt());
        input.setDuration(4);
        var snapshots = context.getBean(GenerationModelSnapshot.class);
        var frozen = snapshots.freeze(primary.getId(), GenerationKind.VIDEO);
        var accepted = submissions.videoFrozen(input, "production:" + shot.getId(), ResourceCommandContext.user(actor, null),
                null, frozen, snapshots.fingerprint(snapshots.requireApi(api.getId())), null);
        assertThat(records.selectById(accepted.id()).getPurpose()).isEqualTo("FORMAL_PRINCIPAL_SHOOT");
        var approval = governanceService.issueOverrideAuthorization(id, null, TargetKinds.STORYBOARD_EPISODE,
                project.episode(), "SINGLE_USE", owner.getId(), "批准重试", 10);
        var scope = new SupervisionRequestContext.Scope(null, null, approval.getAuthToken(), false);
        String channel = "api:" + api.getId();
        var retry = new Phase5aContracts.Gateway("VIDEO", channel, primary.getCode(), "shot", shot.getId(),
                1, "TIMEOUT", 1200L, channel, primary.getCode(), primary.getId());
        var result = SupervisionRequestContext.runWith(scope, () ->
                context.getBean(DeltaReviewAndProviderGatewayService.class).executeOrRecord(id, retry, actor));
        assertThat(result.retryTaskId()).isNotBlank();
    }

    @Test
    @Order(1)
    void configuredStopCanOnlyBeChangedByThePersistedOverride() {
        var configs = context.getBean(SystemConfigMapper.class);
        assertThat(configs.exists(Wrappers.<SystemConfig>lambdaQuery()
                .eq(SystemConfig::getConfigKey, DispatchGuard.KEY))).isFalse();
        try (var application = new AnnotationConfigApplicationContext()) {
            application.getEnvironment().getPropertySources().addFirst(new MapPropertySource("guard",
                    Map.of("afv.generation.dispatch-guard", "true")));
            application.registerBean(SystemConfigMapper.class, () -> configs);
            application.register(DispatchGuard.class);
            application.refresh();
            var guard = application.getBean(DispatchGuard.class);
            blocked(guard::requireOpen, "DISPATCH_GUARD_ACTIVE");
            settings.setValue(DispatchGuard.KEY, "false");
            guard.requireOpen();
        }
    }

    @Test
    void sameRequestInDifferentProjectsBindsIndependentlyAndCannotBeBlindlyWithdrawn() {
        var second = fixture(owner, 1);
        var model = model("PORTRAIT", 2);
        var request = ResourceCommandContext.user(actor, null);
        var first = submissions.image(ImageTask.builder().projectId(project.project()).modelId(model.getId())
                .prompt("室内").count(1).build(), "project-scoped", request, null);
        var other = submissions.image(ImageTask.builder().projectId(second.project()).modelId(model.getId())
                .prompt("室外").count(1).build(), "project-scoped", request, null);
        assertThat(other.id()).isNotEqualTo(first.id());
        var commands = context.getBean(GenerationRequestCommands.class);
        assertThatThrownBy(() -> commands.withdraw("project-scoped", GenerationKind.IMAGE, actor))
                .isInstanceOfSatisfying(GenerationJobException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("TARGET_CONFIRMATION_REQUIRED"));
    }

    @Test
    void oldRequestReplaysOriginalJobAcrossRevisionAndEmergencyStop() throws Exception {
        approve();
        var first = submit(video(), "stable");
        assertThat(jobs.jobs(first.id()).getFirst().input().path("targetVersion").asInt()).isEqualTo(7);
        settings.setValue("mail_password", "wave61-private");
        settings.setValue(DispatchGuard.KEY, "true");
        try {
            var check = rawRequest(jwt(owner), "GET", "/api/supervision/projects/" + project.project()
                    + "/gates/shots/" + shot.getId() + "/admission", null);
            assertThat(check.statusCode()).as(check.body()).isEqualTo(200);
            assertThat(mapper.readTree(check.body()).at("/data/passed").asBoolean()).isTrue();
            assertThat(settings.getValue("mail_password")).isEqualTo("wave61-private");
            var setting = context.getBean(SystemConfigMapper.class).selectOne(
                    Wrappers.<SystemConfig>lambdaQuery().eq(SystemConfig::getConfigKey, "mail_password"));
            assertThat(setting.getConfigValue()).startsWith("enc:v1:");
            blocked(() -> submit(video(), "guarded"), "DISPATCH_GUARD_ACTIVE");
            blocked(() -> paid.beforeSend(first, jobs.jobs(first.id()).getFirst()), "DISPATCH_GUARD_ACTIVE");
            storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate().eq(StoryboardItem::getId, shot.getId())
                    .set(StoryboardItem::getVersion, 8).set(StoryboardItem::getVideoPrompt, "新版"));
            var repeat = submit(video(), "stable");
            assertThat(repeat.id()).isEqualTo(first.id());
            assertThat(repeat.publicTaskId()).isEqualTo(first.publicTaskId());
            var changed = video();
            changed.setPrompt("篡改");
            assertThatThrownBy(() -> submit(changed, "stable")).isInstanceOfSatisfying(GenerationJobException.class,
                    ex -> assertThat(ex.getErrorCode()).isEqualTo("IDEMPOTENCY_PARAM_DRIFT"));
        } finally {
            settings.setValue(DispatchGuard.KEY, "false");
        }
        var missing = video();
        missing.setShotId(null);
        blocked(() -> submit(missing, "ambiguous"), "TARGET_CONFIRMATION_REQUIRED");
    }

    private String footage(ArtifactPurpose purpose) throws Exception {
        var path = tempDir.resolve(UUID.randomUUID() + ".mp4");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "testsrc2=size=320x180:rate=24:duration=2",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", path.toString()), 30);
        return mediaHelper.ingestGuide(project.project(), path, "clip.mp4", "video/mp4", "clip", actor,
                purpose, MediaKind.VIDEO).id();
    }

    @Test
    void spliceMangaHitStopAndHotSwapRejectPreviewBeforeRendering() throws Exception {
        long id = project.project();
        var preview = footage(ArtifactPurpose.PRE_PRODUCTION_GUIDE);
        var source = footage(ArtifactPurpose.ORIGINAL_SOURCE);
        var provenance = context.getBean(ArtifactProvenance.class);
        var json = context.getBean(CanvasJson.class);
        var video = new CanvasRunData.Value("clip", CanvasValueType.VIDEO, null, preview, 0,
                null, null, null);
        var ports = new CanvasRunData.Ports(Map.of("videos", List.of(video)));
        var input = new CanvasMediaInput(1, "compose", CanvasNodeKind.VIDEO_COMPOSE,
                mapper.createObjectNode(), ports, mapper.createObjectNode());
        blocked(() -> provenance.canvasOutput(id, input, json), "ARTIFACT_PURPOSE_MISMATCH");
        assertThat(provenance.canvasOutput(null, input, json)).isEqualTo(ArtifactPurpose.STANDALONE);
        var fx = context.getBean(SubShotSurgeryAndMangaFxService.class);
        var keep = List.of(new Phase4aMediaCompositorHelper.TimeRangeMs(0, 1500));
        blocked(() -> fx.createSurgeryPlan(id, new SubShotSurgeryAndMangaFxService.SurgeryPlanCreateRequest(
                shot.getId(), preview, keep, List.of(), "SPEED_RAMP_TRIM", null, null, null), actor, true),
                "ARTIFACT_PURPOSE_MISMATCH");
        var plan = fx.createSurgeryPlan(id, new SubShotSurgeryAndMangaFxService.SurgeryPlanCreateRequest(
                shot.getId(), source, keep, List.of(), "SPEED_RAMP_TRIM", null, null, null), actor, true);
        blocked(() -> fx.executeSurgerySplice(id, plan.id(), new SubShotSurgeryAndMangaFxService.SurgerySpliceRequest(
                preview, 1.0, true, null, null), actor, true), "ARTIFACT_PURPOSE_MISMATCH");
        fx.upsertMangaFxSpec(id, new SubShotSurgeryAndMangaFxService.MangaFxSpecUpsertRequest(
                shot.getId(), "FULL", "NONE", List.of(), List.of(), List.of(), "NONE", List.of(), null, null),
                owner.getId(), true);
        blocked(() -> fx.renderMangaFx(id, new SubShotSurgeryAndMangaFxService.MangaFxRenderRequest(
                shot.getId(), preview, 320, 180, 24, true, null, null), actor, true), "ARTIFACT_PURPOSE_MISMATCH");
        var rendered = fx.renderMangaFx(id, new SubShotSurgeryAndMangaFxService.MangaFxRenderRequest(
                shot.getId(), source, 320, 180, 24, false, null, null), actor, true);
        assertThat(media.selectById(rendered.renderedFxMediaId()).getPurpose()).isEqualTo("FORMAL_PRINCIPAL_SHOOT");
        blocked(() -> context.getBean(AnimaticAndTimelineService.class).refreshShotMediaOnTimeline(
                id, project.episode(), shot.getId(), preview, null, owner.getId(), true), "ARTIFACT_PURPOSE_MISMATCH");

        var action = context.getBean(KinematicActionAndHitStopService.class);
        var spec = new Phase5aContracts.TimeRemap(.5, 2.0, "TWOS", 120);
        var motions = List.of(motion(shot(project, 1, source), "WIND_UP"), motion(shot(project, 2, preview), "DASH"),
                motion(shot(project, 3, source), "CLASH"));
        action.upsertAndGate(id, new Phase5aContracts.Sequence(project.episode(), "fight", "交锋", motions, spec), true);
        blocked(() -> action.renderActionHitStop(id, new Phase5aContracts.Render("fight", spec), actor, true),
                "ARTIFACT_PURPOSE_MISMATCH");
    }

    private Phase5aContracts.Motion motion(StoryboardItem item, String phase) {
        return new Phase5aContracts.Motion(item.getId(), phase, 10.0, 15.0, 5.0, "NONE", "剑势向右");
    }

    @Test
    void retakeCannotBindGuideOrAdoptAnOldCutWhoseSourceBecameRestricted() throws Exception {
        var service = context.getBean(StoryboardRetakes.class);
        String base = footage(ArtifactPurpose.ORIGINAL_SOURCE);
        String preview = footage(ArtifactPurpose.PRE_PRODUCTION_GUIDE);
        String candidate = footage(ArtifactPurpose.ORIGINAL_SOURCE);
        shot.setVideoUrl(MediaReference.of(base));
        storyboardItemMapper.updateById(shot);
        var scope = mapper.createObjectNode().put("projectId", Long.toString(project.project()))
                .put("sceneId", Long.toString(project.scene())).put("shotId", shot.getId().toString());
        var open = scope.deepCopy().put("baseId", base).put("baseVersion", media.selectById(base).getVersion())
                .put("expectedVersion", 7).put("requestId", "open");
        open.putObject("work").put("start", 0).put("end", 12);
        open.putArray("cuts");
        var draft = service.execute(RetakeOperation.OPEN, open, actor);
        var bind = scope.deepCopy().put("draftId", draft.path("draftId").asText()).put("draftVersion", 1)
                .put("mediaId", preview).put("mediaVersion", media.selectById(preview).getVersion())
                .put("inFrame", 1).put("requestId", "bad-bind");
        bind.putObject("target").put("start", 1).put("end", 10);
        blocked(() -> service.execute(RetakeOperation.BIND, bind, actor), "ARTIFACT_PURPOSE_MISMATCH");
        var valid = bind.deepCopy().put("mediaId", candidate).put("requestId", "accepted");
        var bound = service.execute(RetakeOperation.BIND, valid, actor);
        var cut = scope.deepCopy().put("draftId", draft.path("draftId").asText()).put("draftVersion", 2)
                .put("requestId", "cut");
        cut.putArray("edits").addObject().put("candidateId", bound.at("/candidates/0/id").asText())
                .put("inFrame", 1).set("target", bind.path("target"));
        // 模拟混版补账发现候选实际为前置件。旧草稿不得沿用原索引绕过复验。
        media.update(null, Wrappers.<MediaResourceEntity>lambdaUpdate().eq(MediaResourceEntity::getId, candidate)
                .set(MediaResourceEntity::getPurpose, "PRE_PRODUCTION_GUIDE"));
        blocked(() -> service.execute(RetakeOperation.PREVIEW, cut, actor), "ARTIFACT_PURPOSE_MISMATCH");
        assertThat(storyboardItemMapper.selectById(shot.getId()).getGeneratedVideoUrl()).isNull();
    }

    @Test
    void voiceLinesCannotEnterCuesAndCopiesRetainPurpose() throws Exception {
        var preview = approve();
        long id = project.project();
        var updated = storyboardItemMapper.selectById(shot.getId());
        updated.setVideoUrl(MediaReference.of(footage(ArtifactPurpose.ORIGINAL_SOURCE)));
        storyboardItemMapper.updateById(updated);
        var line = scores.selectOne(Wrappers.<VocalActingScoreEntity>lambdaQuery()
                .eq(VocalActingScoreEntity::getShotId, shot.getId()));
        var sample = line.getProcessedAudioMediaId();
        assertThat(media.selectById(sample).getPurpose()).isEqualTo("TABLE_READ_VOICE_SAMPLE");
        var sound = context.getBean(PerformanceSoundscapeMasteringService.class);
        for (var category : List.of("BGM", "SFX_IMPACT")) {
            blocked(() -> sound.registerSoundscapeCue(id,
                    new PerformanceSoundscapeMasteringService.SoundscapeCueRegisterRequest(category, category,
                            "未授权音轨", List.of(), null, null, sample, null, null, null), actor),
                    "ARTIFACT_PURPOSE_MISMATCH");
        }
        // 旧版已写入的合法 cue 在补账后变为样声，母带端也必须重新核查。
        var cues = context.getBean(SoundscapeCueAssetMapper.class);
        for (boolean bgm : List.of(true, false)) {
            var cue = SoundscapeCueAssetEntity.builder().projectId(id).audioMediaId(line.getSourceAudioMediaId())
                    .cueCode(bgm ? "music" : "impact").category(bgm ? "BGM" : "SFX_IMPACT")
                    .title("分轨音频").durationMs(1000).version(0).build();
            cues.insert(cue);
            var plan = sound.upsertEpisodeMixPlan(id, new PerformanceSoundscapeMasteringService.MixPlanUpsertRequest(
                    project.episode(), null, bgm ? List.of(new PerformanceSoundscapeMasteringService.BgmSegment(
                    cue.getId(), 0, 1000, 0, 0, 0)) : List.of(), bgm ? List.of() : List.of(
                    new PerformanceSoundscapeMasteringService.SfxEvent(cue.getId(), shot.getId(), 0, 0)),
                    true, null, null, null, null), owner.getId());
            cues.update(null, Wrappers.<SoundscapeCueAssetEntity>lambdaUpdate()
                    .eq(SoundscapeCueAssetEntity::getId, cue.getId()).set(SoundscapeCueAssetEntity::getAudioMediaId, sample));
            var delivery = context.getBean(DeliverySnapshotService.class);
            var ticket = delivery.freeze(id, project.episode(), null, null);
            delivery.sign(id, project.episode(), ticket, null, actor.userId());
            blocked(() -> sound.renderMasteredEpisode(id, new PerformanceSoundscapeMasteringService.MasterRenderRequest(
                    project.episode(), plan.id(), 320, 180, 24, false, null, null), actor, true),
                    "ARTIFACT_PURPOSE_MISMATCH");
        }
        var layer = MangaFxLayerSpecEntity.builder().projectId(id).shotId(shot.getId()).panelLayout("FULL")
                .speedlineStyle("NONE").partnerMediaIdsJson(mapper.writeValueAsString(List.of(preview))).build();
        mangaFxMapper.insert(layer);
        lock(project, TargetKinds.SHOT, shot.getId(), owner);
        blocked(() -> studio.promote(id, new Phase5b.Promote(Phase5b.Category.ACTION_MANGA_PRESET,
                layer.getId(), "preview", "预演", List.of()), actor), "ARTIFACT_PURPOSE_MISMATCH");
        var other = fixture(owner, 1);
        for (var source : List.of(sample, preview)) {
            var copy = StudioCopyFixture.copy(context, id, other.project(), actor, source);
            assertThat(media.selectById(copy).getPurpose()).isEqualTo(media.selectById(source).getPurpose());
            blocked(() -> context.getBean(ArtifactProvenance.class).requireFinal(copy), "ARTIFACT_PURPOSE_MISMATCH");
        }
    }

    @Test
    void projectManagersControlPermitsAndExplicitImageWinsOverDefault() throws Exception {
        var first = model("FIRST", 2);
        var second = model("SECOND", 2);
        var third = model("THIRD", 2);
        long id = project.project();
        String path = "/api/supervision/projects/" + id + "/model-policies";
        var policy = Map.of("layer", "PROJECT", "subject", "*", "modality", "IMAGE", "modelId", first.getId());
        var editor = user();
        context.getBean(ProjectMemberMapper.class).insert(ProjectMember.builder().projectId(id)
                .userId(editor.getId()).role(3).build());
        var outsider = jwt(user());
        for (var method : List.of("GET", "PUT")) {
            assertThat(rawRequest(jwt(editor), method, path, method.equals("PUT") ? policy : null).statusCode())
                    .isEqualTo(403);
            var denied = rawRequest(outsider, method, path, method.equals("PUT") ? policy : null);
            assertThat(denied.statusCode()).isIn(403, 404);
        }
        var saved = rawRequest(jwt(owner), "PUT", path, policy);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        assertThat(paid.imageModel(id, owner.getId(), ArtifactPurpose.PRE_PRODUCTION_GUIDE, null)).isEqualTo(first.getId());
        assertThat(paid.imageModel(id, owner.getId(), ArtifactPurpose.PRE_PRODUCTION_GUIDE, third.getId()))
                .isEqualTo(third.getId());
        for (var item : List.of(first, second)) {
            var grant = rawRequest(jwt(owner), "PUT", path, Map.of("layer", "PERMIT", "subject",
                    item.getId().toString(), "modality", "IMAGE", "modelId", item.getId()));
            assertThat(grant.statusCode()).as(grant.body()).isEqualTo(200);
        }
        var listed = rawRequest(jwt(owner), "GET", path, null);
        assertThat(mapper.readTree(listed.body()).path("data")).hasSize(3);
        blocked(() -> paid.imageModel(id, owner.getId(), ArtifactPurpose.PRE_PRODUCTION_GUIDE, third.getId()),
                "MODEL_NOT_PERMITTED");
        var accepted = submissions.image(ImageTask.builder().projectId(id).modelId(second.getId()).count(1)
                .prompt("明确选择第二模型").build(), "explicit", ResourceCommandContext.user(actor, null), null);
        assertThat(accepted.model().getId()).isEqualTo(second.getId());
        setup.prepare(id, project.episode(), owner.getId(), null, List.of(shot.getId()), null);
        setup.profile(id, primary.getCode(), null);
        defaults.put(id, Layer.PROJECT, "*", GenerationKind.VIDEO, primary.getId());
        router.classifyAndRouteShot(id, new ModelTierCapabilityRouterService.ClassifyAndRouteRequest(
                project.episode(), shot.getId(), "A_CORE", "DIALOGUE_ACTING", 4, 20, false, 2,
                null, null, List.of(), null, 4.0, false, null));
        assertThat(paid.route(id, shot.getId()).model().getId()).isEqualTo(primary.getId());
    }

    @Test
    void parallaxNeedsSixApprovalsOnlyWhenWritingBack() throws Exception {
        long id = project.project();
        var frame = tempDir.resolve("frame-" + id + ".png");
        writePng(frame, 320, 180, Color.BLUE);
        String guide = mediaHelper.ingestGuide(id, frame, "guide.png", "image/png", "guide", actor,
                ArtifactPurpose.ANIMATIC_GUIDE_FRAME, MediaKind.IMAGE).id();
        var formal = new ModelTierCapabilityRouterService.Render25dRequest(shot.getId(), guide,
                "SLOW_PUSH_IN", 1.0, 320, 180, 12, true);
        blocked(() -> router.renderBTier25dMotion(id, formal, actor, true), "FORMAL_ADMISSION_DENIED");
        var preview = router.renderBTier25dMotion(id, new ModelTierCapabilityRouterService.Render25dRequest(
                shot.getId(), guide, "SLOW_PUSH_IN", 1.0, 320, 180, 12, false), actor, true);
        assertThat(media.selectById(preview.renderedMediaId()).getPurpose()).isEqualTo("PRE_PRODUCTION_GUIDE");
        var before = storyboardItemMapper.selectById(shot.getId());
        assertThat(before.getGeneratedVideoUrl()).isNull();
        setup.prepare(id, project.episode(), owner.getId(), null, List.of(shot.getId()), null);
        var output = router.renderBTier25dMotion(id, formal, actor, true);
        assertThat(media.selectById(output.renderedMediaId()).getPurpose()).isEqualTo("FORMAL_PRINCIPAL_SHOOT");
        var updated = storyboardItemMapper.selectById(shot.getId());
        assertThat(updated.getVersion()).isEqualTo(before.getVersion() + 1);
        assertThat(updated.getGeneratedVideoUrl()).isEqualTo(MediaReference.of(output.renderedMediaId()));
    }

    @Test
    void deletedTargetsAndUnprovenLegacyRowsFailClosed() throws Exception {
        long projectId = project.project();
        var original = footage(ArtifactPurpose.ORIGINAL_SOURCE);
        media.update(null, Wrappers.<MediaResourceEntity>lambdaUpdate().eq(MediaResourceEntity::getId, original)
                .set(MediaResourceEntity::getPurpose, null));
        var provenance = context.getBean(ArtifactProvenance.class);
        blocked(() -> provenance.requireFinal(original), "ARTIFACT_PURPOSE_UNKNOWN");
        blocked(() -> provenance.requireFinal(UUID.randomUUID().toString()), "RESOURCE_NOT_FOUND");
        approve();
        plans.update(null, Wrappers.<ShotTierRoutingPlanEntity>lambdaUpdate()
                .eq(ShotTierRoutingPlanEntity::getShotId, shot.getId()).set(ShotTierRoutingPlanEntity::getFrozenQuoteJson, null));
        blocked(() -> router.reportRouteOutcomeAndFallback(projectId,
                new ModelTierCapabilityRouterService.ReportOutcomeRequest(shot.getId(), "TIMEOUT", null, null),
                owner.getId()), "ROUTING_PLAN_STALE");
        storyboardItemMapper.deleteById(shot.getId());
        blocked(() -> admission.check(projectId, shot.getId()), "RESOURCE_NOT_FOUND");
        blocked(() -> context.getBean(WorkbenchEvidence.class).verify(AgentWorkbenchSessionEntity.builder()
                        .projectId(projectId).stageCode("VIDEO_PROMPT").build(),
                new CanonicalTargetKey.DirtyTargetRef("shot", shot.getId()), List.of("PROMPT_8DIM_COMPLETE")),
                "RESOURCE_NOT_FOUND");
    }

    @Test
    void legacyImageBindingsSurviveEditsAndCanBeClearedWithoutInventingAPurpose() throws Exception {
        var image = tempDir.resolve("legacy-" + project.project() + ".png");
        writePng(image, 320, 180, Color.BLUE);
        String id = intake(image, "legacy.png", "image/png", "legacy-image", project.project(), actor);
        clearPurpose(id);
        var provenance = context.getBean(ArtifactProvenance.class);
        assertThat(provenance.recordedPurpose(id)).isNull();
        blocked(() -> provenance.sourcePurpose(id), "ARTIFACT_PURPOSE_UNKNOWN");
        var ref = MediaReference.of(id);
        var asset = Asset.builder().projectId(project.project()).userId(owner.getId()).ownerId(owner.getId())
                .ownerType(1).type("scene").name("旧场景").coverUrl(ref).version(0).build();
        assetMapper.insert(asset);
        var location = AssetItem.builder().assetId(asset.getId()).name("山门外景").itemType("scene").build();
        context.getBean(AssetItemMapper.class).insert(location);
        shot.setSceneAssetItemId(location.getId());
        shot.setImageUrl(ref);
        shot.setFirstFrameImageUrl(ref);
        storyboardItemMapper.updateById(shot);

        var commands = context.getBean(ResourceCommandService.class);
        var user = ResourceCommandContext.user(actor, null);
        commands.patch(new ResourcePatchCommand("edit-cover", CanvasValueType.ASSET, asset.getId(), 0,
                mapper.createObjectNode().put("name", "新版场景")), user);
        commands.patch(new ResourcePatchCommand("edit-frame", CanvasValueType.SHOT, shot.getId(), 7,
                mapper.createObjectNode().put("content", "回头望向灯光")), user);
        var bindings = context.getBean(MediaBindingMapper.class);
        var query = Wrappers.<MediaBindingEntity>lambdaQuery().eq(MediaBindingEntity::getMediaId, id);
        var rows = bindings.selectList(query);
        assertThat(rows).extracting(MediaBindingEntity::getFieldName)
                .containsExactlyInAnyOrder("coverUrl", "imageUrl", "firstFrameImageUrl");
        assertThat(rows).allMatch(row -> row.getPurpose() == null);
        commands.patch(new ResourcePatchCommand("clear-cover", CanvasValueType.ASSET, asset.getId(), 1,
                mapper.createObjectNode().putNull("coverUrl")), user);
        commands.patch(new ResourcePatchCommand("clear-frame", CanvasValueType.SHOT, shot.getId(), 8,
                mapper.createObjectNode().putNull("imageUrl").putNull("firstFrameImageUrl")), user);
        assertThat(bindings.selectList(query)).isEmpty();
        assertThat(provenance.recordedPurpose(id)).isNull();
    }

    private void clearPurpose(String id) {
        assertThat(media.update(null, Wrappers.<MediaResourceEntity>lambdaUpdate()
                .eq(MediaResourceEntity::getId, id).set(MediaResourceEntity::getPurpose, null))).isOne();
    }

    @Test
    void fiveFinalBindingsRejectBothUnknownAndPreProductionSources() throws Exception {
        String video = footage(ArtifactPurpose.PRE_PRODUCTION_GUIDE);
        var path = tempDir.resolve("voice-" + project.project() + ".wav");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "sine=frequency=440:duration=1", path.toString()), 30);
        String audio = mediaHelper.ingestGuide(project.project(), path, "voice.wav", "audio/wav",
                "voice", actor, ArtifactPurpose.TABLE_READ_VOICE_SAMPLE, MediaKind.AUDIO).id();
        var observer = context.getBean(MediaBindingObserver.class);
        var tx = context.getBean(TransactionTemplate.class);
        var provenance = context.getBean(ArtifactProvenance.class);
        for (var code : List.of("ARTIFACT_PURPOSE_MISMATCH", "ARTIFACT_PURPOSE_UNKNOWN")) {
            if (code.equals("ARTIFACT_PURPOSE_UNKNOWN")) {
                clearPurpose(video);
                clearPurpose(audio);
                blocked(() -> provenance.inheritedPurpose(video), code);
            }
            blocked(() -> provenance.sourcePurpose(video), code);
            blocked(() -> provenance.sourcePurpose(audio), code);
            for (String field : List.of("videoUrl", "generatedVideoUrl", "composedVideoUrl", "bgmAudioUrl", "bgmSfxAudioUrl")) {
                boolean item = field.equals("videoUrl") || field.equals("generatedVideoUrl");
                var type = item ? CanvasValueType.SHOT : CanvasValueType.STORYBOARD_EPISODE;
                long id = item ? shot.getId() : project.episode();
                var change = new ResourceChange("verify", type, id, project.project(), item ? 7 : 0, false, List.of(field));
                var mutation = new ResourceMutation(mapper.createObjectNode(), List.of(change), mapper.createObjectNode());
                // 每次只放置一个历史字段，直接复验绑定观察器，避免写镜网关提前拒绝掩盖漏检。
                blocked(() -> tx.executeWithoutResult(status -> {
                    var ref = MediaReference.of(field.startsWith("bgm") ? audio : video);
                    if (item) {
                        storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                                .eq(StoryboardItem::getId, id).set(field.equals("videoUrl")
                                        ? StoryboardItem::getVideoUrl : StoryboardItem::getGeneratedVideoUrl, ref));
                    } else {
                        var row = storyboardEpisodeMapper.selectById(id);
                        switch (field) {
                            case "composedVideoUrl" -> row.setComposedVideoUrl(ref);
                            case "bgmAudioUrl" -> row.setBgmAudioUrl(ref);
                            case "bgmSfxAudioUrl" -> row.setBgmSfxAudioUrl(ref);
                            default -> throw new AssertionError(field);
                        }
                        storyboardEpisodeMapper.updateById(row);
                    }
                    observer.validateAndApply(mutation, ResourceCommandContext.user(actor, null));
                }), code);
            }
        }
    }
}
