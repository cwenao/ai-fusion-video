package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.media.MediaResourceEntity;
import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.mapper.supervision.OverrideAuthorizationMapper;
import com.stonewu.fusion.service.supervision.PartialSignOffService;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.entity.supervision.TargetGovernanceEntity;
import com.stonewu.fusion.entity.supervision.TargetReviewEventEntity;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.supervision.TargetReviewEventMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aMediaCompositorHelper;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aOwnershipHelper;
import com.stonewu.fusion.service.supervision.phase4a.SubShotSurgeryAndMangaFxService;
import com.stonewu.fusion.service.supervision.phase4b.ExecutiveBriefAndDirectiveService;
import org.aopalliance.intercept.MethodInterceptor;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.NameMatchMethodPointcut;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Role;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SupervisionWave2Pr2bConcurrencyLocksIT extends SupervisionPhase5IntegrationSupport {
    @Autowired
    TargetLeaseService leases;
    @Autowired
    PartialSignOffService signOff;
    @Autowired
    OverrideAuthorizationMapper overrides;
    @Autowired
    MediaResourceMapper media;

    private static final AtomicInteger MEDIA_CALLS = new AtomicInteger();
    private static final AtomicInteger SHOT_UPDATES = new AtomicInteger();
    private static final ConcurrentLinkedQueue<Integer> ISOLATIONS = new ConcurrentLinkedQueue<>();

    // 只读取 MyBatis 当前事务的隔离元数据，所有 SQL 均交给真实执行器。
    @Intercepts(@Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class}))
    static class WriteObserver implements Interceptor {
        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            String statement = ((MappedStatement) invocation.getArgs()[0]).getId();
            if (statement.endsWith("TargetGovernanceMapper.insertIgnoreIfAbsent")) {
                var tx = ((Executor) invocation.getTarget()).getTransaction();
                ISOLATIONS.add(tx.getConnection().getTransactionIsolation());
            }
            if (statement.endsWith("ResourceMutationMapper.patch")
                    && invocation.getArgs()[1] instanceof Map<?, ?> params && "SHOT".equals(String.valueOf(params.get("type")))) {
                SHOT_UPDATES.incrementAndGet();
            }
            return invocation.proceed();
        }
    }

    @Autowired
    Phase4aOwnershipHelper ownership;
    @Autowired
    SubShotSurgeryAndMangaFxService fx;
    @Autowired
    ExecutiveBriefAndDirectiveService directives;
    @Autowired
    AnimaticAndTimelineService timelines;
    @Autowired
    TargetReviewEventMapper reviews;
    @Autowired
    PlatformTransactionManager transactions;

    private Fixture f;
    private User owner;
    private CanvasActor actor;
    private Long shotId;
    private String source;

    // 真实合成返回时暂停指定线程，精确控制慢 I/O 和短事务间的交错，不替换任何业务结果。
    private static final ThreadLocal<Runnable> AFTER_RENDER = new ThreadLocal<>();

    @TestConfiguration
    static class RenderBarrier {
        @Bean
        WriteObserver observeWrites() {
            return new WriteObserver();
        }

        @Bean
        @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
        DefaultPointcutAdvisor countMediaCalls() {
            var pointcut = new NameMatchMethodPointcut();
            pointcut.setClassFilter(Phase2aManagedMediaHelper.class::isAssignableFrom);
            pointcut.setMappedNames("runFfmpeg", "probeFile", "ingestArtifact");
            return new DefaultPointcutAdvisor(pointcut, (MethodInterceptor) invocation -> {
                MEDIA_CALLS.incrementAndGet();
                return invocation.proceed();
            });
        }

        @Bean
        @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
        DefaultPointcutAdvisor afterComposition() {
            var pointcut = new NameMatchMethodPointcut();
            pointcut.setClassFilter(Phase4aMediaCompositorHelper.class::isAssignableFrom);
            pointcut.setMappedNames("executeSubShotSurgerySplice", "renderMangaFxVideo");
            return new DefaultPointcutAdvisor(pointcut, (MethodInterceptor) invocation -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                Object result = invocation.proceed();
                Runnable pause = AFTER_RENDER.get();
                if (pause != null) {
                    pause.run();
                }
                return result;
            });
        }
    }

    @BeforeEach
    void setupProject() {
        owner = user();
        actor = new CanvasActor(owner.getId(), null);
        f = fixture(owner, 1);
    }

    private void approve(List<Long> ids) {
        var items = ids.stream().map(id -> {
            var diff = signOff.getTargetDiff(f.project(), "shot", id);
            return new PartialSignOffService.TargetItemRef("shot", id, null, diff.targetVersion(), diff.dependencyDigest());
        }).toList();
        signOff.batchSignOff(f.project(), new PartialSignOffService.BatchSignOffRequest(items, List.of(), true),
                owner.getId());
    }

    // 竞争者可能先换版。只允许明确的旧证据冲突，重新读取后仍须完成全部原定签收。
    private void reviewAfterConcurrentChange(List<Long> ids) {
        for (int attempt = 0; attempt < 5; attempt++) {
            try {
                approve(ids);
                return;
            } catch (SupervisionException conflict) {
                assertThat(conflict.getErrorCode()).isEqualTo("APPROVAL_EVIDENCE_STALE");
            }
        }
        throw new AssertionError("无法稳定获取审片证据");
    }

    private void race(Runnable... tasks) throws Exception {
        var ready = new CountDownLatch(tasks.length);
        var go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(tasks.length)) {
            List<Future<?>> results = new ArrayList<>();
            for (var task : tasks) {
                results.add(pool.submit(() -> {
                    meet(ready, go);
                    SupervisionTestActor.as(owner.getId(), () -> {
                        task.run();
                        return true;
                    });
                }));
            }
            await(ready);
            go.countDown();
            for (var result : results) {
                result.get(30, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    @Order(1)
    void numericLockOrderAcrossLeaseSignOffUnlockAndDirective() throws Exception {
        // 新容器先创建真实的个位、双位数主键，两个请求以相反顺序提交。
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ids.add(emptyShot(f).getId());
        }
        Long low = ids.get(8);
        Long high = ids.get(9);
        assertThat(low).isLessThan(10L);
        assertThat(high).isGreaterThanOrEqualTo(10L);
        List<Long> pair = List.of(high, low);
        for (int i = 0; i < 10; i++) {
            var preview = directives.dryRunDirectorDirective(f.project(),
                    new ExecutiveBriefAndDirectiveService.DryRunDirectiveRequest(null, "绑定LUT：MEMORY_DESAT_COOL",
                            new ExecutiveBriefAndDirectiveService.ScopeSelector(null, null, null, null, null, pair), null));
            assertThat(preview.matchedTargets()).hasSize(2);
            race(() -> {
                var grants = leases.acquire(f.project(), List.of(new TargetLeaseService.LeaseTarget("shot", low),
                        new TargetLeaseService.LeaseTarget("shot", high)), "director", null, 60, "并发审片");
                assertThat(grants).hasSize(2);
                for (var grant : grants) {
                    leases.release(f.project(), grant.leaseToken(), "director");
                }
            }, () -> reviewAfterConcurrentChange(pair), () -> governanceService.issueOverrideAuthorizations(
                    f.project(), null, "shot", pair, "UNLOCK", owner.getId(), "重新审片", 10), () -> {
                try {
                    execute(preview.directiveCode());
                } catch (SupervisionException ex) {
                    assertThat(ex.getErrorCode()).isEqualTo("LEASE_CONFLICT");
                }
            });
        }
        for (Long id : pair) {
            assertThat(governanceService.getSnapshot(f.project(), "shot", id).revisionCount()).isEqualTo(10);
        }
    }

    @Test
    void concurrentColdWritersUseReadCommittedAndCreateOneRow() throws Exception {
        ISOLATIONS.clear();
        for (int i = 0; i < 8; i++) {
            Long id = emptyShot(f).getId();
            race(() -> lock(f, "shot", id, owner),
                    () -> governanceService.markDirty(f.project(), "shot", id, "storyboardScene", f.scene(), "变更", true),
                    () -> governanceService.requireWritable(f.project(), "shot", id, false, false, null, true),
                    () -> reviewAfterConcurrentChange(List.of(id)));
            var rows = governance.selectList(Wrappers.<TargetGovernanceEntity>lambdaQuery()
                    .eq(TargetGovernanceEntity::getProjectId, f.project())
                    .eq(TargetGovernanceEntity::getTargetKind, "shot").eq(TargetGovernanceEntity::getTargetId, id));
            assertThat(rows).singleElement().satisfies(row -> assertThat(row.getVersion()).isEqualTo(3));
        }
        assertThat(ISOLATIONS).hasSizeGreaterThanOrEqualTo(8)
                .containsOnly(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Test
    void outerRepeatableReadOnlyCommitsTheColdSeed() {
        Long id = emptyShot(f).getId();
        ISOLATIONS.clear();
        var outer = new TransactionTemplate(transactions);
        outer.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        outer.executeWithoutResult(status -> {
            lock(f, "shot", id, owner);
            governanceService.requireWritable(f.project(), "shot", id, false, false, null, true);
            status.setRollbackOnly();
        });
        assertThat(ISOLATIONS).containsExactly(TransactionDefinition.ISOLATION_READ_COMMITTED);
        assertThat(governanceService.getSnapshot(f.project(), "shot", id).state()).isEqualTo("DRAFT");
        assertThat(storyboardItemMapper.selectById(id).getVideoLocked()).isNotEqualTo(true);
    }

    @Test
    void diffChecksOwnershipAndSignOffUpdatesShotOnce() throws Exception {
        Long id = emptyShot(f).getId();
        Long foreign = emptyShot(fixture(owner, 2)).getId();
        String path = "/api/supervision/projects/" + f.project() + "/signoff/diff?targetKind=shot&targetId=";
        String auth = jwt(owner);
        assertThat(rawRequest(auth, "GET", path + foreign, null).statusCode()).isEqualTo(403);
        assertThat(rawRequest(auth, "GET", path + Long.MAX_VALUE, null).statusCode()).isEqualTo(404);
        SHOT_UPDATES.set(0);
        approve(List.of(id));
        assertThat(SHOT_UPDATES.get()).isOne();
        assertThat(storyboardItemMapper.selectById(id).getVideoReviewStatus()).isEqualTo("APPROVED");
        assertThat(rawRequest(auth, "GET", path + id, null).statusCode()).isEqualTo(200);
        SHOT_UPDATES.set(0);
        var diff = signOff.getTargetDiff(f.project(), "shot", id);
        signOff.batchSignOff(f.project(), new PartialSignOffService.BatchSignOffRequest(List.of(), List.of(
                new PartialSignOffService.RejectionItem("shot", id, List.of(), null, "重剪",
                        diff.targetVersion(), diff.dependencyDigest())), false), owner.getId());
        assertThat(SHOT_UPDATES.get()).isOne();
        var result = storyboardItemMapper.selectById(id);
        assertThat(result.getVideoReviewStatus()).isEqualTo("PENDING");
        assertThat(result.getVideoLocked()).isFalse();
    }

    private String base() {
        return "/api/projects/" + f.project() + "/supervision/phase4a/";
    }

    private long mediaCount() {
        return media.selectCount(Wrappers.<MediaResourceEntity>lambdaQuery()
                .eq(MediaResourceEntity::getProjectId, f.project()));
    }

    private String editorAuth() {
        User editor = user();
        projectMemberMapper.insert(ProjectMember.builder().projectId(f.project()).userId(editor.getId()).role(3).build());
        return jwt(editor);
    }

    private Map<String, Object> planBody() {
        return Map.of("shotId", shotId, "sourceVideoMediaId", source,
                "keepRanges", List.of(Map.of("startMs", 0, "endMs", 1000)), "surgeryStrategy", "SPEED_RAMP_TRIM");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void managerCanReplaceInitiallyLockedVideoWithOrWithoutGrant(boolean surgery) throws Exception {
        prepareFx();
        lock(f, "shot", shotId, owner);
        String auth = jwt(owner);
        long before = mediaCount();
        if (surgery) {
            var grant = governanceService.issueOverrideAuthorization(f.project(), null, "shot", shotId,
                    "SINGLE_USE", owner.getId(), "试剪", 10);
            long planId = restPost(auth, base() + "surgery/plans", planBody()).at("/data/id").asLong();
            assertThat(rawPost(auth, base() + "surgery/plans/" + planId + "/splice",
                    Map.of("applyToShot", true, "overrideToken", grant.getAuthToken())).statusCode()).isEqualTo(200);
            assertThat(overrides.selectById(grant.getId()).getRemainingUses()).isOne();
            assertThat(surgeryPlanMapper.selectById(planId).getSplicedOutputMediaId()).isNotBlank();
            assertThat(mediaCount()).isEqualTo(before + 2);
        } else {
            restPost(auth, base() + "manga-fx/render", Map.of("shotId", shotId, "applyToTimeline", true));
            assertThat(fx.getMangaFxSpec(f.project(), shotId).renderedFxMediaId()).isNotBlank();
            assertThat(mediaCount()).isEqualTo(before + 1);
        }
        assertReplacement(2);
    }

    private void assertReplacement(int expectedVersion) {
        var current = storyboardItemMapper.selectById(shotId);
        assertThat(current.getVideoLocked()).isFalse();
        assertThat(current.getVideoReviewStatus()).isEqualTo("PENDING");
        assertThat(current.getVideoUrl()).isEqualTo(current.getGeneratedVideoUrl()).isNotEqualTo(MediaReference.of(source));
        assertThat(current.getVersion()).isEqualTo(expectedVersion);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void editorNeedsGrantBeforeAnyMediaIo(boolean governed) throws Exception {
        prepareFx();
        String auth = editorAuth();
        long planId = restPost(jwt(owner), base() + "surgery/plans", planBody()).at("/data/id").asLong();
        if (governed) {
            lock(f, "shot", shotId, owner);
        } else {
            storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                    .eq(StoryboardItem::getId, shotId).set(StoryboardItem::getVideoLocked, true));
        }
        long before = mediaCount();
        MEDIA_CALLS.set(0);
        assertThat(rawPost(auth, base() + "surgery/plans", planBody()).statusCode()).isEqualTo(409);
        assertThat(rawPost(auth, base() + "surgery/plans/" + planId + "/splice",
                Map.of("applyToShot", true)).statusCode()).isEqualTo(409);
        assertThat(rawPost(auth, base() + "manga-fx/render", Map.of("shotId", shotId)).statusCode()).isEqualTo(409);
        assertThat(MEDIA_CALLS.get()).isZero();
        assertThat(mediaCount()).isEqualTo(before);
        var grant = governanceService.issueOverrideAuthorization(f.project(), null, "shot", shotId,
                "SINGLE_USE", owner.getId(), "允许换片", 10);
        assertThat(rawPost(auth, base() + "manga-fx/render", Map.of("shotId", shotId, "applyToTimeline", true,
                "overrideToken", grant.getAuthToken())).statusCode()).isEqualTo(200);
        assertThat(MEDIA_CALLS.get()).isPositive();
        assertThat(overrides.selectById(grant.getId()).getRemainingUses()).isZero();
        assertReplacement(governed ? 2 : 1);
    }

    @Test
    void managerCannotOverwriteNewLockDuringRendering() throws Exception {
        prepareFx();
        assertConflict(() -> fx.renderMangaFx(f.project(), new SubShotSurgeryAndMangaFxService.MangaFxRenderRequest(
                shotId, null, 320, 180, 24, true, null, null), actor, true), () -> lock(f, "shot", shotId, owner));
        assertThat(storyboardItemMapper.selectById(shotId).getVideoLocked()).isTrue();
        assertThat(fx.getMangaFxSpec(f.project(), shotId).renderedFxMediaId()).isNull();
    }

    private String clip(String color) throws Exception {
        String key = UUID.randomUUID().toString();
        Path file = tempDir.resolve(key + ".mp4");
        Process process = new ProcessBuilder(System.getProperty("test.ffmpeg.path", "ffmpeg"),
                "-loglevel", "error", "-nostdin", "-f", "lavfi", "-i", "color=c=" + color + ":s=320x180:r=24:d=2",
                "-c:v", "libx264", "-preset", "ultrafast", file.toString()).inheritIO().start();
        assertThat(process.waitFor()).isZero();
        return intake(file, file.getFileName().toString(), "video/mp4", key, f.project(), actor);
    }

    private void prepareShot() throws Exception {
        source = clip("red");
        shotId = shot(f, 1, source).getId();
    }

    private void prepareFx() throws Exception {
        prepareShot();
        fx.upsertMangaFxSpec(f.project(), new SubShotSurgeryAndMangaFxService.MangaFxSpecUpsertRequest(
                shotId, "FULL", "NONE", List.of(), List.of(), List.of(), "NONE", List.of(), null, null),
                owner.getId(), false);
    }

    private String directive() {
        var preview = directives.dryRunDirectorDirective(f.project(),
                new ExecutiveBriefAndDirectiveService.DryRunDirectiveRequest(null, "绑定LUT：MEMORY_DESAT_COOL",
                        null, null));
        assertThat(preview.matchedTargets()).isNotEmpty();
        return preview.directiveCode();
    }

    private void execute(String code) {
        directives.executeDirectorDirective(f.project(), new ExecutiveBriefAndDirectiveService.ExecuteDirectiveRequest(
                code, true, false, null), owner.getId(), true);
    }

    private SubShotSurgeryAndMangaFxService.MangaFxSpecView render(boolean apply) {
        return fx.renderMangaFx(f.project(), new SubShotSurgeryAndMangaFxService.MangaFxRenderRequest(
                shotId, null, 320, 180, 24, apply, null, null), actor, false);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void concurrentSwapRejectsSpliceIncludingTimelineOnly(boolean direct) throws Exception {
        prepareShot();
        String replacement = MediaReference.of(clip("blue"));
        var manifest = timelines.upsertTimelineManifest(f.project(),
                new AnimaticAndTimelineService.TimelineManifestUpsertRequest(f.episode(), null, "原剪", 24, 320, 180,
                        List.of(new AnimaticAndTimelineService.VideoClip(shotId, "1", f.scene(), source, "VIDEO",
                                0, 1, 1, null, null, null)), List.of(), List.of(), List.of(), null), owner.getId());
        var plan = fx.createSurgeryPlan(f.project(), new SubShotSurgeryAndMangaFxService.SurgeryPlanCreateRequest(
                shotId, source, List.of(new Phase4aMediaCompositorHelper.TimeRangeMs(0, 1000)), List.of(),
                "SPEED_RAMP_TRIM", null, null, null), actor, false);
        assertConflict(() -> fx.executeSurgerySplice(f.project(), plan.id(),
                new SubShotSurgeryAndMangaFxService.SurgerySpliceRequest(null, 1.0, direct, !direct, null, null),
                actor, false), () -> storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                .eq(StoryboardItem::getId, shotId).set(StoryboardItem::getGeneratedVideoUrl, replacement)));
        assertThat(storyboardItemMapper.selectById(shotId).getGeneratedVideoUrl()).isEqualTo(replacement);
        assertThat(surgeryPlanMapper.selectById(plan.id()).getSplicedOutputMediaId()).isNull();
        assertThat(timelines.getTimelineManifest(f.project(), manifest.id()).videoClips()).isEqualTo(manifest.videoClips());
    }

    @Test
    void mediaSwapWithoutVersionInvalidatesFxPreview() throws Exception {
        prepareFx();
        String replacement = MediaReference.of(clip("blue"));
        assertConflict(() -> render(false), () -> storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                .eq(StoryboardItem::getId, shotId).set(StoryboardItem::getVideoUrl, replacement)));
        assertThat(storyboardItemMapper.selectById(shotId).getVideoUrl()).isEqualTo(replacement);
        assertThat(fx.getMangaFxSpec(f.project(), shotId).renderedFxMediaId()).isNull();
    }

    @Test
    void versionAloneRejectsFxWriteback() throws Exception {
        prepareFx();
        assertConflict(() -> render(true), () -> storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                .eq(StoryboardItem::getId, shotId).set(StoryboardItem::getVersion, 1)));
        assertThat(fx.getMangaFxSpec(f.project(), shotId).renderedFxMediaId()).isNull();
        assertThat(storyboardItemMapper.selectById(shotId).getVideoUrl()).isEqualTo(MediaReference.of(source));
    }

    @Test
    void directiveLutInvalidatesRenderEvenWithoutTimelineWrite() throws Exception {
        prepareFx();
        String code = directive();
        assertConflict(() -> render(false), () -> execute(code));
        assertUpdatedLut();
    }

    @Test
    void specChangeWithoutShotVersionInvalidatesRender() throws Exception {
        prepareFx();
        assertConflict(() -> render(true), () -> fx.upsertMangaFxSpecFromDirective(
                f.project(), shotId, null, null, "MEMORY_DESAT_COOL"));
        assertUpdatedLut();
    }

    private void assertUpdatedLut() {
        var spec = fx.getMangaFxSpec(f.project(), shotId);
        assertThat(spec.moodLutPreset()).isEqualTo("MEMORY_DESAT_COOL");
        assertThat(spec.renderedFxMediaId()).isNull();
        assertThat(spec.appliedToTimeline()).isFalse();
    }

    @Test
    void unrelatedTextSurvivesSuccessfulFxReplacement() throws Exception {
        prepareFx();
        storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                .eq(StoryboardItem::getId, shotId).set(StoryboardItem::getGeneratedVideoUrl, MediaReference.of(source)));
        AFTER_RENDER.set(() -> storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                .eq(StoryboardItem::getId, shotId).set(StoryboardItem::getContent, "改稿")));
        try {
            var result = render(true);
            StoryboardItem current = storyboardItemMapper.selectById(shotId);
            assertThat(current.getContent()).isEqualTo("改稿");
            assertThat(current.getVersion()).isEqualTo(1);
            assertThat(current.getGeneratedVideoUrl()).isEqualTo(MediaReference.of(result.renderedFxMediaId()));
        } finally {
            AFTER_RENDER.remove();
        }
    }

    @Test
    void foreignAndMissingTargetsCannotLeaveGovernanceOrSignOffRows() throws Exception {
        Fixture other = fixture(owner, 2);
        long foreign = emptyShot(other).getId();
        String base = "/api/supervision/projects/" + f.project() + "/";
        String auth = jwt(owner);
        for (String kind : List.of("shot", "storyboardScene", "storyboardEpisode")) {
            long otherId = switch (kind) {
                case "shot" -> foreign;
                case "storyboardScene" -> other.scene();
                default -> other.episode();
            };
            for (long id : List.of(otherId, Long.MAX_VALUE)) {
                int expected = id == otherId ? 403 : 404;
                var target = Map.of("targetKind", kind, "targetId", id);
                assertThatThrownBy(() -> governanceService.markDirty(f.project(), kind, id, "shot", foreign,
                        "上游变更", true)).isInstanceOfSatisfying(SupervisionException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(expected));
                assertThatThrownBy(() -> governanceService.issueOverrideAuthorizations(f.project(), null, kind,
                        List.of(id), "UNLOCK", owner.getId(), "解锁", 10)).isInstanceOfSatisfying(
                        SupervisionException.class, ex -> assertThat(ex.getCode()).isEqualTo(expected));
                assertThat(rawPost(auth, base + "governance/transition",
                        Map.of("targetKind", kind, "targetId", id, "targetState", "LOCKED")).statusCode())
                        .isEqualTo(expected);
                assertThat(rawPost(auth, base + "signoff/batch",
                        Map.of("approvals", List.of(target), "lockApproved", true)).statusCode()).isEqualTo(expected);
            }
        }
        long valid = emptyShot(f).getId();
        assertThat(rawPost(auth, base + "signoff/batch", Map.of("approvals", List.of(
                Map.of("targetKind", "shot", "targetId", valid)), "rejections", List.of(
                Map.of("targetKind", "shot", "targetId", foreign, "note", "重拍")))).statusCode()).isEqualTo(403);
        assertThat(governance.selectCount(Wrappers.<TargetGovernanceEntity>lambdaQuery()
                .eq(TargetGovernanceEntity::getProjectId, f.project()))).isZero();
        assertThat(reviews.selectCount(Wrappers.<TargetReviewEventEntity>lambdaQuery()
                .eq(TargetReviewEventEntity::getProjectId, f.project()))).isZero();
        assertThat(storyboardItemMapper.selectById(foreign).getVideoLocked()).isNotEqualTo(true);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void helperHoldsGovernanceLockUntilCommit(boolean initialized) throws Exception {
        shotId = emptyShot(f).getId();
        if (initialized) {
            governanceService.getOrCreate(f.project(), TargetKinds.SHOT, shotId);
        }
        var started = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var pending = new TransactionTemplate(transactions).execute(status -> {
                ownership.requireControlledWriteAllowed(f.project(), TargetKinds.SHOT, shotId,
                        false, false, null, null, true);
                var lock = workers.submit(() -> {
                    started.countDown();
                    lock(f, TargetKinds.SHOT, shotId, owner);
                });
                await(started);
                assertThatThrownBy(() -> lock.get(500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                return lock;
            });
            pending.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status ->
                    ownership.requireControlledWriteAllowed(f.project(), TargetKinds.SHOT, shotId,
                            false, false, null, null, false))).isInstanceOfSatisfying(SupervisionException.class,
                    ex -> assertThat(ex.getCode()).isEqualTo(409));
        }
    }

    @Test
    void directivesAndLocksRaceRealFxWritebacks() throws Exception {
        prepareShot();
        Long second = shot(f, 2, source).getId();
        // 逆序建规格，使规格主键与镜头主键顺序相反。
        for (Long id : List.of(second, shotId)) {
            fx.upsertMangaFxSpecFromDirective(f.project(), id, "FULL", null, "NONE");
        }
        for (int round = 0; round < 10; round++) {
            String code = directive();
            String otherCode = directive();
            var ready = new CountDownLatch(4);
            var start = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(4)) {
                var writeback = pool.submit(() -> {
                    AFTER_RENDER.set(() -> meet(ready, start));
                    try {
                        render(true);
                    } catch (SupervisionException ex) {
                        assertThat(ex.getCode()).isEqualTo(409);
                    } finally {
                        AFTER_RENDER.remove();
                    }
                });
                var change = pool.submit(() -> {
                    meet(ready, start);
                    execute(code);
                });
                var competing = pool.submit(() -> {
                    meet(ready, start);
                    execute(otherCode);
                });
                var protect = pool.submit(() -> {
                    meet(ready, start);
                    lock(f, "shot", shotId, owner);
                });
                try {
                    await(ready);
                } finally {
                    start.countDown();
                }
                change.get(30, TimeUnit.SECONDS);
                competing.get(30, TimeUnit.SECONDS);
                protect.get(30, TimeUnit.SECONDS);
                writeback.get(30, TimeUnit.SECONDS);
            }
            assertUpdatedLut();
            assertThat(storyboardItemMapper.selectById(shotId).getVideoLocked()).isTrue();
            assertThat(storyboardItemMapper.selectById(second).getVersion()).isEqualTo(2 * (round + 1));
            governanceService.transition(f.project(), "shot", shotId, null,
                    TargetGovernanceState.DRAFT, owner.getId(), "继续剪辑", null, true);
        }
    }

    private void assertConflict(Supplier<?> render, Runnable change) throws Exception {
        var ready = new CountDownLatch(1);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var result = pool.submit(() -> {
                AFTER_RENDER.set(() -> meet(ready, start));
                try {
                    return render.get();
                } finally {
                    AFTER_RENDER.remove();
                }
            });
            try {
                await(ready);
                change.run();
            } finally {
                start.countDown();
            }
            assertThatThrownBy(() -> result.get(30, TimeUnit.SECONDS)).cause()
                    .isInstanceOfSatisfying(SupervisionException.class, ex -> assertThat(ex.getCode()).isEqualTo(409));
        }
    }

    private static void meet(CountDownLatch ready, CountDownLatch start) {
        ready.countDown();
        await(start);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError(ex);
        }
    }
}
