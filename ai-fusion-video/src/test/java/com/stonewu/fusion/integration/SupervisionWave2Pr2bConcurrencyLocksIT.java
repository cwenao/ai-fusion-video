package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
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
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SupervisionWave2Pr2bConcurrencyLocksIT extends SupervisionPhase5IntegrationSupport {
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
