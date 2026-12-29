package com.stonewu.fusion.service.supervision.phase2b;

import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2b.BudgetPoolAllocationEntity;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.supervision.phase2b.EventSubscriptionEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionRunEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionStageStateEntity;
import com.stonewu.fusion.entity.supervision.phase2b.RepairPinpointAnnotationEntity;
import com.stonewu.fusion.entity.supervision.phase2b.RepairPrescriptionEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ShotRecipeEntity;
import com.stonewu.fusion.entity.supervision.phase2b.TargetTrajectoryStepEntity;
import com.stonewu.fusion.entity.supervision.phase2b.TournamentCandidateEntity;
import com.stonewu.fusion.entity.supervision.phase2b.TournamentSessionEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.AestheticMemoryMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.BudgetPoolAllocationMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventConsumerCursorMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventDeliveryLogMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventOutboxMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventSubscriptionMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionStageStateMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.RepairPinpointAnnotationMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.RepairPrescriptionMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ShotRecipeMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.TargetTrajectoryStepMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.TournamentCandidateMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.TournamentSessionMapper;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.supervision.AestheticMemoryService;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Phase 2B 核心服务单元测试：
 * 覆盖双预算池隔离、L1/L2/L3 意图编译与防退化契约、Run 唯一评审锁与 5 轮自动升级、
 * Webhook SSRF 拦截与 HMAC 签名退避重试、轨迹 Diff 与 ShotRecipe 胜率升降权及跨项目 403 越权拦截。
 */
class Phase2bSupervisionServicesTests {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final CanvasJson json = new CanvasJson(mapper);

    // 路由与轨迹用例提供完整的归属链，保留真实的归属和媒体引用校验。
    private Phase2bOwnershipValidator ownedTargets(long projectId, List<Long> shotIds) {
        var boards = mock(StoryboardMapper.class);
        var scenes = mock(StoryboardSceneMapper.class);
        var shots = mock(StoryboardItemMapper.class);
        when(boards.selectById(10L)).thenReturn(Storyboard.builder().id(10L).projectId(projectId).build());
        when(scenes.selectById(50L)).thenReturn(StoryboardScene.builder().id(50L).storyboardId(10L).build());
        for (long id : shotIds) {
            when(shots.selectById(id)).thenReturn(StoryboardItem.builder()
                    .id(id).storyboardId(10L).storyboardSceneId(50L).build());
        }
        var beans = new StaticListableBeanFactory(Map.of("boards", boards, "scenes", scenes, "shots", shots));
        return new Phase2bOwnershipValidator(null, null, null, null, null, null,
                beans.getBeanProvider(StoryboardMapper.class), null,
                beans.getBeanProvider(StoryboardSceneMapper.class), beans.getBeanProvider(StoryboardItemMapper.class));
    }

    @Test
    void ownershipValidatorBlocksCrossProjectTargetsMediaAndHostPaths() {
        MediaResourceRepository mediaRepo = mock(MediaResourceRepository.class);
        StoryboardMapper boardMapper = mock(StoryboardMapper.class);
        StoryboardItemMapper shotMapper = mock(StoryboardItemMapper.class);
        var validator = new Phase2bOwnershipValidator(mediaRepo, boardMapper, shotMapper, null, null);

        // 跨项目镜头 -> 403 ACCESS_DENIED
        when(shotMapper.selectById(101L)).thenReturn(StoryboardItem.builder().id(101L).storyboardId(10L).build());
        when(boardMapper.selectById(10L)).thenReturn(Storyboard.builder().id(10L).projectId(999L).build());
        assertThatThrownBy(() -> validator.validateTargetOwnership(1L, "shot", 101L))
                .isInstanceOf(SupervisionException.class)
                .satisfies(ex -> {
                    SupervisionException se = (SupervisionException) ex;
                    assertThat(se.getCode()).isEqualTo(403);
                    assertThat(se.getErrorCode()).isEqualTo("ACCESS_DENIED");
                });

        // 跨项目托管媒体 -> 403 ACCESS_DENIED
        String foreignMediaId = UUID.randomUUID().toString();
        MediaResource foreignMedia = new MediaResource(
                foreignMediaId, 999L, 1, 1L, 1L,
                "foreign.mp4", null, "READY", 1, null, LocalDateTime.now(), LocalDateTime.now());
        when(mediaRepo.get(foreignMediaId, false)).thenReturn(
                new MediaResourceRepository.Row(foreignMedia, "h", "b", 1L, null, null));
        assertThatThrownBy(() -> validator.validateOptionalMediaReference(1L, foreignMediaId, null))
                .isInstanceOf(SupervisionException.class)
                .satisfies(ex -> {
                    SupervisionException se = (SupervisionException) ex;
                    assertThat(se.getCode()).isEqualTo(403);
                    assertThat(se.getErrorCode()).isEqualTo("ACCESS_DENIED");
                });

        // 宿主机本地路径 -> 400 INVALID_ARGUMENT
        assertThatThrownBy(() -> validator.validateOptionalMediaReference(1L, null, "/etc/passwd"))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getCode())
                .isEqualTo(400);
        assertThatThrownBy(() -> validator.validateOptionalMediaReference(1L, null, "file:///etc/shadow"))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getCode())
                .isEqualTo(400);
    }

    @Test
    void webhookUrlValidatorBlocksMetadataLoopbackAndPrivateIpsUnlessWhitelisted() {
        WebhookUrlValidator strict = new WebhookUrlValidator(false, "", "");
        assertThatThrownBy(() -> strict.validateAndNormalize("http://169.254.169.254/latest/meta-data/"))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                .isEqualTo("SSRF_BLOCKED");
        assertThatThrownBy(() -> strict.validateAndNormalize("http://127.0.0.1:8080/webhook"))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                .isEqualTo("SSRF_BLOCKED");
        assertThatThrownBy(() -> strict.validateAndNormalize("http://10.0.0.5/internal"))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                .isEqualTo("SSRF_BLOCKED");
        assertThatThrownBy(() -> strict.validateAndNormalize("ftp://example.com/hook"))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                .isEqualTo("SSRF_BLOCKED");

        // 开启测试环回白名单后允许 127.0.0.1，但云元数据地址 169.254.169.254 仍永久拦截
        WebhookUrlValidator testMode = new WebhookUrlValidator(true, "", "");
        assertThat(testMode.validateAndNormalize("http://127.0.0.1:18888/hook").getHost()).isEqualTo("127.0.0.1");
        assertThatThrownBy(() -> testMode.validateAndNormalize("http://169.254.169.254/latest/meta-data/"))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                .isEqualTo("SSRF_BLOCKED");

        String sig1 = WebhookUrlValidator.signHmacSha256("whsec_demo", "{\"hello\":\"world\"}");
        String sig2 = WebhookUrlValidator.signHmacSha256("whsec_demo", "{\"hello\":\"world\"}");
        assertThat(sig1).startsWith("sha256=").isEqualTo(sig2);
        assertThat(sig1).isNotEqualTo(WebhookUrlValidator.signHmacSha256("whsec_other", "{\"hello\":\"world\"}"));
    }

    @Test
    void tournamentBudgetPoolIsolatesExplorationFromProductionAndEscalatesOnExceed() {
        BudgetPoolAllocationMapper poolMapper = mock(BudgetPoolAllocationMapper.class);
        TournamentSessionMapper sessionMapper = mock(TournamentSessionMapper.class);
        TournamentCandidateMapper candidateMapper = mock(TournamentCandidateMapper.class);
        AestheticMemoryMapper memoryMapper = mock(AestheticMemoryMapper.class);
        AestheticMemoryService memoryService = mock(AestheticMemoryService.class);
        BudgetObservabilityService budgetService = mock(BudgetObservabilityService.class);
        Phase2bOwnershipValidator ownership = new Phase2bOwnershipValidator(null, null, null, null, null);
        ReactiveEventOutboxService outbox = mock(ReactiveEventOutboxService.class);

        var service = new VariantTournamentService(
                poolMapper, sessionMapper, candidateMapper, memoryMapper, memoryService,
                budgetService, ownership, outbox, null, json);

        BudgetPoolAllocationEntity pool = BudgetPoolAllocationEntity.builder()
                .id(1L).projectId(7L)
                .explorationQuota(100).explorationConsumed(80)
                .productionQuota(500).productionConsumed(0)
                .hardStopEnabled(1).version(1)
                .build();
        when(poolMapper.selectOne(any())).thenReturn(pool);
        when(poolMapper.selectByProjectIdForUpdate(7L)).thenReturn(pool);
        when(budgetService.upsertBudgetEscalation(eq(7L), eq("EXPLORATION_POOL"), eq(1), eq(80), eq(100), eq(50), anyInt(), eq(2L)))
                .thenReturn(88L);

        assertThatThrownBy(() -> service.chargePool(7L, "EXPLORATION", 50, "赛马第3路", 2L))
                .isInstanceOf(SupervisionException.class)
                .satisfies(ex -> {
                    SupervisionException se = (SupervisionException) ex;
                    assertThat(se.getErrorCode()).isEqualTo("EXPLORATION_POOL_EXCEEDED");
                    assertThat(se.getDetails().get("decisionId")).isEqualTo("88");
                });
        // 量产池丝毫不受探索池超限影响
        assertThat(pool.getProductionConsumed()).isEqualTo(0);
        when(budgetService.getBudgetStatus(7L)).thenReturn(null);
        var afterProdCharge = service.chargePool(7L, "PRODUCTION", 120, "量产视频", 2L);
        assertThat(afterProdCharge.productionConsumed()).isEqualTo(120);
        assertThat(afterProdCharge.explorationConsumed()).isEqualTo(80);
    }

    @Test
    void surgicalRepairRouterCompilesL1L2L3PrescriptionsAccurately() {
        RepairPinpointAnnotationMapper annMapper = mock(RepairPinpointAnnotationMapper.class);
        RepairPrescriptionMapper rxMapper = mock(RepairPrescriptionMapper.class);
        ImpactLineageService lineageService = mock(ImpactLineageService.class);
        Phase2bOwnershipValidator ownership = ownedTargets(5L, List.of(301L, 302L, 303L));
        ReactiveEventOutboxService outbox = mock(ReactiveEventOutboxService.class);

        doAnswer(inv -> {
            RepairPinpointAnnotationEntity e = inv.getArgument(0);
            e.setId(10L);
            return 1;
        }).when(annMapper).insert(any(RepairPinpointAnnotationEntity.class));
        doAnswer(inv -> {
            RepairPrescriptionEntity e = inv.getArgument(0);
            e.setId(20L);
            return 1;
        }).when(rxMapper).insert(any(RepairPrescriptionEntity.class));

        var router = new SurgicalRepairRouterService(annMapper, rxMapper, lineageService, ownership, outbox, json);

        // L1：节奏拖沓切点割裂 -> 零视频算力 + 时间线微调参数
        var l1 = router.annotateAndCompile(5L, new SurgicalRepairRouterService.AnnotateAndCompileRequest(
                "shot", 301L, 1800L, null,
                "结尾停顿太慢导致切点割裂，需要加快节奏并用 J-cut 衔接配音",
                List.of("LIP_SYNC_MISMATCH"), null, null, null, null, null, null, null), 1L);
        assertThat(l1.repairLevel()).isEqualTo(SurgicalRepairRouterService.LEVEL_L1);
        assertThat(l1.estimatedComputeUnits()).isEqualTo(0);
        assertThat(l1.timelinePatch()).containsEntry("zeroVideoCompute", true);
        assertThat((Integer) l1.timelinePatch().get("jlCutAudioBridgeMs")).isGreaterThan(0);

        // L2：局部框选手部穿帮但光影构图已达标 -> 锁锚点防退化契约
        String firstAnchor = UUID.randomUUID().toString();
        String lastAnchor = UUID.randomUUID().toString();
        var l2 = router.annotateAndCompile(5L, new SurgicalRepairRouterService.AnnotateAndCompileRequest(
                "shot", 302L, 1200L,
                new SurgicalRepairRouterService.RegionBox(
                        new BigDecimal("0.20"), new BigDecimal("0.30"),
                        new BigDecimal("0.25"), new BigDecimal("0.25")),
                "1.2 秒处右手手指穿帮，其余构图与光影很好不要改动",
                List.of("CHARACTER_COLLAPSE"), null, null, "seed-4242", firstAnchor, lastAnchor, null, null), 1L);
        assertThat(l2.repairLevel()).isEqualTo(SurgicalRepairRouterService.LEVEL_L2);
        assertThat(l2.lockContract()).containsEntry("lockedSeed", "seed-4242");
        assertThat(l2.lockContract()).containsEntry("firstFrameAnchorMediaId", firstAnchor);
        assertThat(l2.lockContract()).containsEntry("lastFrameAnchorMediaId", lastAnchor);
        assertThat(l2.lockContract().get("preservedPromptDimensions").toString()).contains("sceneLighting", "framingAxis");
        assertThat(l2.lockContract().get("editablePromptDimensions").toString()).contains("atomicActionArc");

        // L3：单镜塞太多动作需要拆镜 -> 触发 ImpactLineageService.propagateDirty
        when(lineageService.propagateDirty(eq(5L), eq("storyboardScene"), eq(50L), anyString(), eq(1L), eq(false)))
                .thenReturn(new ImpactLineageService.ImpactReport(5L, "storyboardScene", 50L, "L3", List.of(
                        new TargetGovernanceService.GovernanceSnapshot(
                                1L, 5L, "shot", 303L, "DIRTY", 2, null, null, null,
                                "L3", "storyboardScene", 50L, 1, 0, List.of(), null, null, LocalDateTime.now()))));
        var l3 = router.annotateAndCompile(5L, new SurgicalRepairRouterService.AnnotateAndCompileRequest(
                "shot", 303L, 2500L, null,
                "这个镜头塞太多动作导致时长过长，需要打回上游拆镜成两个镜头",
                List.of("SCRIPT_DRIFT"), null, null, null, null, null, "storyboardScene", 50L), 1L);
        assertThat(l3.repairLevel()).isEqualTo(SurgicalRepairRouterService.LEVEL_L3);
        assertThat(l3.lineageImpact()).containsEntry("affectedCount", 1);
        verify(lineageService).propagateDirty(eq(5L), eq("storyboardScene"), eq(50L), anyString(), eq(1L), eq(false));
        // P2-2: 确认路由层不再重复发送第二条 LINEAGE_DIRTY_PROPAGATED（仅由 ImpactLineageService 发布）
        verify(outbox, never()).publishEvent(eq(5L), any(), eq(Phase2bEventTypes.LINEAGE_DIRTY_PROPAGATED), any(), any(), any());
    }

    @Test
    void productionRunEnforcesUniqueReviewerLockAndEscalatesOnFifthRevision() {
        ProductionRunMapper runMapper = mock(ProductionRunMapper.class);
        ProductionStageStateMapper stageMapper = mock(ProductionStageStateMapper.class);
        DecisionInboxService decisionService = mock(DecisionInboxService.class);
        Phase2bOwnershipValidator ownership = new Phase2bOwnershipValidator(null, null, null, null, null);
        ReactiveEventOutboxService outbox = mock(ReactiveEventOutboxService.class);

        var service = new ProductionRunRuntimeService(mock(RunEpochService.class), mock(ChargeLedgerService.class),
                runMapper, stageMapper, decisionService, ownership, outbox);

        ProductionRunEntity run = ProductionRunEntity.builder()
                .id(100L).projectId(9L).runCode("RUN-01").reviewerSessionId("reviewer-locked-A")
                .currentStageCode("STORY_SYNOPSIS").status("RUNNING").version(1).build();
        ProductionStageStateEntity stage = ProductionStageStateEntity.builder()
                .id(101L).runId(100L).projectId(9L).stageOrder(1).stageCode("STORY_SYNOPSIS")
                .stageName("故事梗概").status("IN_REVIEW").revisionRound(4).maxRevisionRounds(5).version(4).build();

        when(runMapper.selectByIdForUpdate(100L)).thenReturn(run);
        when(stageMapper.selectByRunAndStageForUpdate(100L, "STORY_SYNOPSIS")).thenReturn(stage);
        when(stageMapper.selectList(any())).thenReturn(List.of(stage));

        // 1. 非法更换评审会话直接拦截 REVIEWER_SESSION_MISMATCH
        assertThatThrownBy(() -> service.advanceStage(9L, 100L,
                new ProductionRunRuntimeService.AdvanceStageRequest(
                        "STORY_SYNOPSIS", "REQUEST_REVISION", "reviewer-hijack-B", "改"), 3L, false))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                .isEqualTo("REVIEWER_SESSION_MISMATCH");

        // 2. 使用唯一复用评审会话提交第 5 次修订失败 -> 自动挂起并向决策台提交升级单
        when(decisionService.submit(eq(9L), any(), eq(3L))).thenReturn(new DecisionInboxService.DecisionView(
                777L, 9L, "EXCEPTION_ESCALATION", "REWORK_LIMIT", "工序修订达上限升级", "summary",
                "PENDING", null, null, List.of(), Map.of(), 3L, "PRODUCTION_RUN_RUNTIME", null,
                null, null, null, null, null, Map.of(), 0, LocalDateTime.now(), LocalDateTime.now()));
        var escalated = service.advanceStage(9L, 100L,
                new ProductionRunRuntimeService.AdvanceStageRequest(
                        "STORY_SYNOPSIS", "REQUEST_REVISION", "reviewer-locked-A", "第5轮仍未通过"), 3L, false);
        assertThat(escalated.status()).isEqualTo("PAUSED_ESCALATED");
        assertThat(stage.getStatus()).isEqualTo("ESCALATED");
        assertThat(stage.getRevisionRound()).isEqualTo(5);
        assertThat(stage.getLastDecisionId()).isEqualTo(777L);
        verify(decisionService).submit(eq(9L), any(), eq(3L));
    }

    @Test
    @SuppressWarnings("unchecked")
    void outboxDispatcherRetriesAndDeadLettersFailedWebhooksWithHmacHeaders() throws Exception {
        EventOutboxMapper outboxMapper = mock(EventOutboxMapper.class);
        EventSubscriptionMapper subMapper = mock(EventSubscriptionMapper.class);
        EventDeliveryLogMapper logMapper = mock(EventDeliveryLogMapper.class);
        EventConsumerCursorMapper cursorMapper = mock(EventConsumerCursorMapper.class);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(503, -1);
            }
        });
        server.start();
        var outbox = new ReactiveEventOutboxService(
                outboxMapper, subMapper, logMapper, cursorMapper,
                new WebhookUrlValidator(true, "", ""),
                new Phase2bOwnershipValidator(null, null, null, null, null),
                null, json, new CredentialCipher("", false));

        EventOutboxEntity event = EventOutboxEntity.builder()
                .id(501L).projectId(3L).eventType(Phase2bEventTypes.TOURNAMENT_RESOLVED)
                .aggregateKind("tournamentSession").aggregateId(11L).payloadJson("{\"winner\":1}")
                .status("PENDING").attemptCount(1).maxAttempts(2).nextAttemptAt(LocalDateTime.now())
                .createTime(LocalDateTime.now()).build();
        EventSubscriptionEntity sub = EventSubscriptionEntity.builder()
                .id(601L).projectId(3L).subscriberName("test-sub")
                .targetUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/hook").secretKey("whsec_secret123")
                .eventTypesJson("[\"TOURNAMENT_RESOLVED\"]").active(1).timeoutMs(3000).maxRetries(2).build();

        when(outboxMapper.selectPendingBatchForUpdateSkipLocked(isNull(), eq(10), any())).thenReturn(List.of(event));
        when(outboxMapper.selectByIdForUpdate(501L)).thenReturn(event);
        when(subMapper.selectList(any())).thenReturn(List.of(sub));

        ReactiveEventOutboxService.DispatchSummary summary;
        try {
            summary = outbox.dispatchPendingBatch("unit-worker", 10);
        } finally {
            server.stop(0);
        }
        assertThat(event.getLastError()).isEqualTo("HTTP 503");
        assertThat(summary.claimedCount()).isEqualTo(1);
        assertThat(summary.deadLetterCount()).isEqualTo(1);
        assertThat(event.getStatus()).isEqualTo("DEAD_LETTER");
        assertThat(event.getAttemptCount()).isEqualTo(2);

        // P2-1: 项目级 dispatch 仅传入当前 projectId
        when(outboxMapper.selectPendingBatchForUpdateSkipLocked(eq(3L), eq(5), any())).thenReturn(List.of());
        var projectScoped = outbox.dispatchPendingBatch(3L, "manual-api", 5);
        assertThat(projectScoped.claimedCount()).isZero();
        verify(outboxMapper).selectPendingBatchForUpdateSkipLocked(eq(3L), eq(5), any());
    }

    @Test
    void lazyBudgetPoolInitComputes30And70PercentFromProjectTotalBudget() {
        BudgetPoolAllocationMapper poolMapper = mock(BudgetPoolAllocationMapper.class);
        TournamentSessionMapper sessionMapper = mock(TournamentSessionMapper.class);
        TournamentCandidateMapper candidateMapper = mock(TournamentCandidateMapper.class);
        AestheticMemoryMapper aestheticMapper = mock(AestheticMemoryMapper.class);
        AestheticMemoryService aestheticService = mock(AestheticMemoryService.class);
        BudgetObservabilityService budgetService = mock(BudgetObservabilityService.class);
        Phase2bOwnershipValidator ownership = new Phase2bOwnershipValidator(null, null, null, null, null);
        ReactiveEventOutboxService outbox = mock(ReactiveEventOutboxService.class);

        when(budgetService.getBudgetStatus(42L)).thenReturn(new BudgetObservabilityService.BudgetStatus(
                42L, 2000, 80, 0, 2000, 0.0, 10, 25, 0, 0, true, false, false, 1, List.of(), null));
        BudgetPoolAllocationEntity initialized = BudgetPoolAllocationEntity.builder()
                .id(1L).projectId(42L).explorationQuota(600).explorationConsumed(0)
                .productionQuota(1400).productionConsumed(0).hardStopEnabled(1).version(0).build();
        when(poolMapper.selectOne(any())).thenReturn(null);
        when(poolMapper.selectByProjectIdForUpdate(42L)).thenReturn(initialized);

        var service = new VariantTournamentService(
                poolMapper, sessionMapper, candidateMapper, aestheticMapper, aestheticService,
                budgetService, ownership, outbox, null, json);
        var result = service.chargePool(42L, VariantTournamentService.POOL_EXPLORATION, 50, "探索", 1L);
        verify(poolMapper).insertIgnoreIfAbsent(42L, 600, 1400);
        assertThat(result.explorationQuota()).isEqualTo(600);
        assertThat(result.productionQuota()).isEqualTo(1400);
        assertThat(result.explorationConsumed()).isEqualTo(50);
    }

    @Test
    void shotRecipeFeedbackAdjustsWinRateScoreAndDeactivatesUnderperformers() {
        ShotRecipeMapper recipeMapper = mock(ShotRecipeMapper.class);
        TargetTrajectoryStepMapper stepMapper = mock(TargetTrajectoryStepMapper.class);
        RepairPrescriptionMapper rxMapper = mock(RepairPrescriptionMapper.class);
        Phase2bOwnershipValidator ownership = new Phase2bOwnershipValidator(null, null, null, null, null);
        var flywheel = new ShotRecipeFlywheelService(recipeMapper, stepMapper, rxMapper, ownership, json);

        ShotRecipeEntity recipe = ShotRecipeEntity.builder()
                .id(901L).projectId(4L).scope("PROJECT").title("雨夜打斗推镜")
                .genreStyleTag("赛博悬疑").sceneCategory("雨夜打斗").framingScale("中景").cameraMotion("缓慢推镜")
                .optimalDurationMinSec(new BigDecimal("3.00")).optimalDurationMaxSec(new BigDecimal("5.00"))
                .promptSlotSkeletonJson("{}").reuseCount(0).approvedCount(1).rejectedCount(0)
                .winRateScore(new BigDecimal("0.7500")).active(1).build();
        when(recipeMapper.selectByIdForUpdate(901L)).thenReturn(recipe);

        var boosted = flywheel.recordFeedback(4L, new ShotRecipeFlywheelService.RecipeFeedbackRequest(901L, true, "过审"));
        assertThat(boosted.winRateScore()).isGreaterThan(new BigDecimal("0.7500"));
        assertThat(boosted.active()).isTrue();

        // 连续多次打回后平滑胜率自动衰减并触发优胜劣汰停用
        for (int i = 0; i < 12; i++) {
            flywheel.recordFeedback(4L, new ShotRecipeFlywheelService.RecipeFeedbackRequest(901L, false, "崩坏"));
        }
        assertThat(recipe.getWinRateScore().doubleValue()).isLessThan(0.30);
        assertThat(recipe.getActive()).isEqualTo(0);
    }

    @Test
    void trajectoryLedgerComputesPromptDimensionAndDurationDiffAcrossVersions() {
        TargetTrajectoryStepMapper stepMapper = mock(TargetTrajectoryStepMapper.class);
        Phase2bOwnershipValidator ownership = ownedTargets(8L, List.of(500L));
        var ledger = new TrajectoryLedgerService(stepMapper, ownership, json);

        TargetTrajectoryStepEntity v0 = TargetTrajectoryStepEntity.builder()
                .id(1L).projectId(8L).episodeNumber(1).targetKind("shot").targetId(500L)
                .versionNo(0).durationSec(new BigDecimal("7.50")).actionBeatCount(3)
                .promptDimensionsJson(json.write(Map.of("cameraMotion", "手持快跟", "atomicActionArc", "连招三段")))
                .promptText("旧提示词").refMediaIdsJson("[]").modelCode("h3").modelParamsJson("{}")
                .repairLevel("INITIAL").computeUnitsCost(50).verdictStatus("REJECTED")
                .createTime(LocalDateTime.now()).build();
        TargetTrajectoryStepEntity v1 = TargetTrajectoryStepEntity.builder()
                .id(2L).projectId(8L).episodeNumber(1).targetKind("shot").targetId(500L)
                .versionNo(1).durationSec(new BigDecimal("4.00")).actionBeatCount(1)
                .promptDimensionsJson(json.write(Map.of("cameraMotion", "平稳推镜", "atomicActionArc", "单次格挡")))
                .promptText("新提示词").promptDiffSummary("[L2] 时长 7.50s -> 4.00s")
                .refMediaIdsJson("[]").modelCode("h3").modelParamsJson("{}")
                .repairLevel("L2").computeUnitsCost(30).verdictStatus("APPROVED")
                .createTime(LocalDateTime.now()).build();
        when(stepMapper.selectList(any())).thenReturn(List.of(v0, v1));

        var diff = ledger.getTrajectoryDiff(8L, "shot", 500L);
        assertThat(diff.totalVersions()).isEqualTo(2);
        assertThat(diff.totalComputeUnitsCost()).isEqualTo(80);
        assertThat(diff.transitions()).hasSize(1);
        assertThat(diff.transitions().getFirst().durationDeltaSec()).isEqualByComparingTo(new BigDecimal("-3.50"));
        assertThat(diff.transitions().getFirst().actionBeatDelta()).isEqualTo(-2);
        assertThat(diff.transitions().getFirst().changedPromptDimensions()).hasSize(2);
    }
}
