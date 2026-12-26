package com.stonewu.fusion.integration;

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
@TestPropertySource(properties = "app.editor.pilot-projects=1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16")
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
                .apiConfigId(api.getId()).modelProtocol("openai").config("{}").build();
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
}
