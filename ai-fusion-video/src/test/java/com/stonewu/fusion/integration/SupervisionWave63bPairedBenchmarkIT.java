package com.stonewu.fusion.integration;

import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import com.stonewu.fusion.service.supervision.SubtitleOcrVerifier;
import com.stonewu.fusion.service.supervision.AsrTranscriptVerifier;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.ChargeReservation;
import com.stonewu.fusion.entity.supervision.phase2a.VoiceCastBindingEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VocalActingScoreEntity;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.supervision.ChargeReservationMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.assertj.core.api.Assertions.*;

/** 各组在同一隔离库、同一脚本和费率下复演。导演工时是操作模型，盲检器只看导出的匿名母带。 */
@Import(SupervisionWave63aDirectorBridgeIT.BarrierConfig.class)
@TestPropertySource(properties = "app.supervision.orca.poll-ms=3600000")
class SupervisionWave63bPairedBenchmarkIT extends SupervisionWave72Support {
    @MockitoSpyBean AsrTranscriptVerifier speech;
    @MockitoSpyBean SubtitleOcrVerifier captions;

    @Autowired BudgetObservabilityService budgets;
    @Autowired ChargeReservationMapper bills;
    @Autowired ChargeLedgerService charges;
    @Autowired DirectorDeskService desk;
    @Autowired GroupedSignOffService signing;
    @Autowired ProductionRunRuntimeService runs;
    @Autowired ReshootPlanService plans;
    @Autowired BoundedSelfHealService heal;
    @Autowired PerformanceSoundscapeMasteringService mastering;

    private static final List<Result> legacy = new ArrayList<>();
    private static final List<Result> current = new ArrayList<>();

    @BeforeAll
    static void begin() {
        legacy.clear();
        current.clear();
    }

    enum Work {
        CALIBRATION, REVIEW, BILLING, REWORK, LOSS
    }

    record Attempt(String step, int actions, long units, Work work) {
        boolean failed() {
            return work == Work.LOSS;
        }
    }

    record Result(int pair, int seconds, int deadline, List<Attempt> attempts, int passes, int submissions) {
        long paid() {
            return attempts.stream().mapToLong(Attempt::units).sum();
        }

        long effort() {
            return attempts.stream().mapToLong(a -> 12L * a.actions()).sum() + (long) seconds * submissions;
        }

        boolean onTime() {
            return effort() + 2L * seconds <= deadline;
        }

        long failures() {
            return attempts.stream().filter(Attempt::failed).mapToLong(Attempt::actions).sum();
        }

        long lost() {
            return attempts.stream().filter(Attempt::failed).mapToLong(Attempt::units).sum();
        }
    }

    // 一次预览、核对或裁决折算为同一时间单位，完整看片按片长另计。每个失败的业务尝试独立入账。
    private static final List<String> SCRIPTS = List.of("再见山门", "归山新季", "中途折返", "连镜失真", "故人换声",
            "庭院换片", "灯下批注", "失联账单", "两地终审", "夜雨盲评");

    private static final long SEED = 2026122973L;

    static List<Arguments> assignment() {
        var ids = new ArrayList<Integer>();
        for (int i = 1; i <= SCRIPTS.size(); i++) {
            ids.add(i);
        }
        Collections.shuffle(ids, new Random(SEED));
        var pairs = new ArrayList<Arguments>();
        for (int index = 0; index < ids.size(); index++) {
            pairs.add(Arguments.of(ids.get(index), index % 2 == 0));
        }
        return pairs;
    }

    @ParameterizedTest(name = "Pair-{0} AI优先={1}")
    @MethodSource("assignment")
    void paired(int pair, boolean aiFirst) throws Exception {
        var source = Files.createTempFile(tempDir, "take-", ".mp4");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "testsrc2=size=320x180:rate=12:duration=3",
                "-f", "lavfi", "-i", "sine=frequency=" + (300 + pair * 20) + ":duration=3",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", source.toString()), 30);
        Result left;
        Result right;
        if (aiFirst) {
            right = assisted(pair, source);
            left = produce(pair, source, false, legacyScript(pair));
        } else {
            left = produce(pair, source, false, legacyScript(pair));
            right = assisted(pair, source);
        }
        assertThat(right.seconds()).isEqualTo(left.seconds());
        assertThat(right.deadline()).isEqualTo(left.deadline());
        legacy.add(left);
        current.add(right);
        System.out.printf("W73C PAIR sandbox seed=%d pair=%02d first=%s baseline=%s ai=%s%n", SEED, pair,
                aiFirst ? "AI" : "BASE", detail(left), detail(right));
        System.out.printf("PAIR %02d %s %s%n", pair, line(left), line(right));
    }

    private Result assisted(int pair, Path source) throws Exception {
        var before = lastBill();
        var steps = new ArrayList<Attempt>();
        scenario(pair, steps, source);
        // 本地供应商没有账单回调，按事前约定的封顶价结清所有已受理作业。
        for (var job : after(before)) {
            if ("ACCEPTED".equals(job.getStatus()) || ChargeLedgerService.ACCRUED.equals(job.getStatus())) {
                charges.settle(job.getProjectId(), job.getSubmissionKey(), new ChargeLedgerService.Bill(
                        "local-" + job.getSubmissionKey(), job.getQuoteUpperBound(), "CHARGED"));
            }
        }
        var receipts = after(before);
        if (pair == 1) {
            System.out.println("首集实际结算 " + receipts.stream().map(r -> r.getModality() + r.getActualUnits()).toList());
        }
        for (var row : receipts) {
            if ("SETTLED".equals(row.getStatus())) {
                boolean failed = pair == 3 || pair == 8;
                steps.add(new Attempt(row.getSubmissionKey(), 1, row.getActualUnits(), failed ? Work.LOSS : Work.BILLING));
            } else {
                assertThat(row.getStatus()).isIn("RESERVED", "RELEASED");
                assertThat(row.getActualUnits()).isIn(null, 0);
            }
        }
        if (pair == 5) {
            // 声线与调色仅执行本地滤镜，预演阶段不得创建商单，后续正式制作仍须逐笔计费。
            assertThat(receipts).isEmpty();
            assertThat(steps.stream().mapToLong(Attempt::units).sum()).isZero();
        } else if (pair == 1 || pair == 3 || pair == 8) {
            assertThat(steps.stream().mapToLong(Attempt::units).sum()).isPositive();
        }
        // 账单与人工操作分别核算，防止重试、迟到产物和未知扣费在筛选最终成片时消失。
        assertThat(steps.stream().mapToLong(Attempt::units).sum()).isEqualTo(receipts.stream()
                .filter(row -> row.getActualUnits() != null).mapToLong(ChargeReservation::getActualUnits).sum());
        return produce(pair, source, true, steps);
    }

    // 实验前冻结的旧流程操作清单。输入由配对剧本定义，不读取另一臂的动作或结算结果。
    private List<Attempt> legacyScript(int pair) {
        var operations = new ArrayList<Attempt>();
        switch (pair) {
            case 1 -> {
                operations.add(new Attempt("提前开拍和急停拦截", 4, 0, Work.LOSS));
                operations.add(new Attempt("核对样声、引导、开拍与母带", 4, 0, Work.REVIEW));
            }
            case 2 -> {
                operations.add(new Attempt("错误继承映射", 8, 0, Work.LOSS));
                operations.add(new Attempt("交接与锚点核验", 2, 0, Work.REVIEW));
            }
            case 3 -> {
                operations.add(new Attempt("旧代次及超支", 3, 0, Work.LOSS));
                operations.add(new Attempt("停拍、拷贝及恢复", 3, 0, Work.REWORK));
            }
            case 4 -> {
                operations.add(new Attempt("连镜失真", 3, 0, Work.LOSS));
                operations.add(new Attempt("两项目分别巡检", 2, 0, Work.REVIEW));
                operations.add(new Attempt("分别裁决", 3, 0, Work.REVIEW));
            }
            case 5 -> {
                operations.add(new Attempt("整批退回", 1, 0, Work.LOSS));
                operations.add(new Attempt("改声、比较和确认", 3, 0, Work.REWORK));
            }
            case 6 -> {
                operations.add(new Attempt("片源冲突", 1, 0, Work.LOSS));
                operations.add(new Attempt("复查", 1, 0, Work.REVIEW));
            }
            case 7 -> {
                operations.add(new Attempt("越界、重放和无效规则", 7, 0, Work.LOSS));
                operations.add(new Attempt("锁稿、批注、复核、确认和撤回", 5, 0, Work.REWORK));
            }
            case 8 -> {
                operations.add(new Attempt("重试、越权核账和无报价", 6, 0, Work.LOSS));
                operations.add(new Attempt("原单人工核账", 1, 0, Work.BILLING));
            }
            case 9 -> {
                operations.add(new Attempt("断流和重复审批", 2, 0, Work.LOSS));
                operations.add(new Attempt("回签", 1, 0, Work.REVIEW));
            }
            case 10 -> {
                operations.add(new Attempt("缺证及未校准", 3, 0, Work.LOSS));
                operations.add(new Attempt("四维复核", 4, 0, Work.CALIBRATION));
            }
            default -> throw new AssertionError(pair);
        }
        return operations;
    }

    private void legacyInvoices(int pair, Fixture f, User owner, long run, List<StoryboardItem> shots,
                                Path clip, List<Attempt> log) throws Exception {
        // 同一供应商费表和外部账单。旧流程每个受影响镜头独立生成两版，不享受代表镜节省。
        var first = shots.getFirst().getId();
        switch (pair) {
            case 1 -> {
                for (int i = 0; i < 2; i++) {
                    log.add(new Attempt("画面", 1, bill(f, run, owner, first, "IMAGE", 5), Work.REVIEW));
                    log.add(new Attempt("语音", 1, bill(f, run, owner, first, "AUDIO", 15), Work.REVIEW));
                }
                log.add(new Attempt("开拍", 1, bill(f, run, owner, first, "VIDEO", 10), Work.REVIEW));
            }
            case 3 -> log.add(new Attempt("迟到废片", 1, bill(f, run, owner, first, "VIDEO", 720), Work.LOSS));
            case 5 -> {
                for (var shot : shots.subList(0, 4)) {
                    for (var filter : List.of("colorbalance=rs=0.10:bs=-0.08", "null")) {
                        var output = Files.createTempFile(tempDir, "legacy-", ".mp4");
                        mediaHelper.runFfmpeg(List.of("-i", clip.toString(), "-vf", filter, "-af",
                                "null".equals(filter) ? "aresample=48000,asetrate=43200,aresample=48000,atempo=1.111111" : "anull",
                                "-c:v", "libx264", "-c:a", "aac", output.toString()), 30);
                        assertThat(mediaHelper.probeFile(output).hasAudio()).isTrue();
                        int price = (int) Math.ceil(mediaHelper.probeFile(clip).durationSec());
                        log.add(new Attempt("逐镜试制", 1, bill(f, run, owner, shot.getId(), "VIDEO", price), Work.REWORK));
                    }
                }
            }
            case 8 -> log.add(new Attempt("断连扣费", 1, bill(f, run, owner, first, "VIDEO", 53), Work.LOSS));
        }
    }

    private String line(Result r) {
        return "%ds/%du/%d失败/%du失败/%d过%d审/%s".formatted(r.effort(), r.paid(), r.failures(), r.lost(),
                r.passes(), r.submissions(), r.onTime() ? "准时" : "逾期");
    }

    private long lastBill() {
        var row = bills.selectOne(Wrappers.<ChargeReservation>lambdaQuery()
                .orderByDesc(ChargeReservation::getId).last("LIMIT 1"));
        return row == null ? 0 : row.getId();
    }

    private List<ChargeReservation> after(long id) {
        return bills.selectList(Wrappers.<ChargeReservation>lambdaQuery().gt(ChargeReservation::getId, id));
    }

    private Result produce(int pair, Path clip, boolean grouped, List<Attempt> attempts) throws Exception {
        var owner = user();
        var actor = new CanvasActor(owner.getId(), null);
        var f = fixture(owner, 1);
        budgets.updateBudgetConfig(f.project(), 1000, null, null, null, true, null);
        int count = 12;
        long run = run(f, owner);
        var media = ingest(f, actor, clip);
        var shots = new ArrayList<StoryboardItem>();
        for (int i = 1; i <= count; i++) {
            var item = shot(f, i, media);
            item.setContent(SCRIPTS.get(pair - 1) + " · 入山 " + i);
            storyboardItemMapper.updateById(item);
            shots.add(item);
            bill(f, run, owner, item.getId(), "VIDEO", 3);
        }
        if (grouped) {
            var rows = signing.preview(f.project(), f.episode());
            assertThat(rows.stream().mapToInt(g -> g.shots().size()).sum()).isEqualTo(count);
            for (var group : rows) {
                var response = signing.submit(f.project(), new GroupedSignOffService.Request(List.of(group), true), owner.getId());
                assertThat(response).extracting(GroupedSignOffService.Result::status).containsExactly("SIGNED");
                attempts.add(new Attempt("核对共依赖并签收", 2, 0, Work.REVIEW));
            }
        } else {
            legacyInvoices(pair, f, owner, run, shots, clip, attempts);
            for (var item : shots) {
                var state = governanceService.getSnapshot(f.project(), "shot", item.getId());
                assertThat(state.state()).isEqualTo("DRAFT");
                lock(f, "shot", item.getId(), owner);
                attempts.add(new Attempt("逐镜核对并签收", 2, 0, Work.REVIEW));
            }
        }
        for (var item : shots) {
            assertThat(governanceService.getSnapshot(f.project(), "shot", item.getId()).state()).isEqualTo("LOCKED");
        }
        assertThat(budgets.snapshot(f.project()).maxComputeUnits()).isEqualTo(1000);
        var money = plans.totals(f.project());
        long production = grouped ? money.spentActualUnits()
                : money.spentActualUnits() - attempts.stream().mapToLong(Attempt::units).sum();
        assertThat(production).isEqualTo(count * 3L);
        assertThat(money.reservedUnits()).isZero();
        attempts.add(new Attempt("提交母带", 1, production, Work.REVIEW));
        var delivery = labelContext.getBean(DeliverySnapshotService.class);
        var ticket = delivery.freeze(f.project(), f.episode(), run, null);
        delivery.sign(f.project(), f.episode(), ticket, null, actor.userId());
        var master = RenderAwait.publish(mastering, delivery,
                mastering.renderMasteredEpisode(f.project(),
                new PerformanceSoundscapeMasteringService.MasterRenderRequest(f.episode(), null,
                        320, 180, 12, false, null, null), actor, false));
        var output = mediaHelper.copyManagedMediaToTemp(f.project(), MediaReference.of(master.masteredVideoMediaId()),
                actor, "blind-", ".mp4");
        int seconds = count * 3;
        int submissions = 1;
        try {
            if (pair == 6) {
                // 同一份片源漂移故障脚本，错误短版先送盲检，再送修订母带。
                assertThat(blind(clip, seconds)).isFalse();
                attempts.add(new Attempt("片长不符退回", 1, 0, Work.LOSS));
                submissions++;
            }
            boolean approved = blind(output, seconds);
            assertThat(approved).as("必须产出合格母带").isTrue();
            return new Result(pair, seconds, 510, List.copyOf(attempts), 1, submissions);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    private boolean blind(Path file, int seconds) throws Exception {
        var probe = mediaHelper.probeFile(file);
        return probe.hasVideo() && probe.hasAudio() && probe.width() == 1920 && probe.height() == 1080 && probe.channels() == 2
                && probe.sampleRate() == 48000
                && Math.abs(probe.durationSec() - seconds) < 0.5;
    }

    private int bill(Fixture f, long run, User owner, long shot, String modality, int price) {
        var key = UUID.randomUUID().toString();
        charges.reserveAndBegin(new ChargeLedgerService.Intent(f.project(), run, 1L, key, "shot:" + shot,
                modality, price, owner.getId()), null);
        charges.accepted(key);
        return charges.settle(f.project(), key, new ChargeLedgerService.Bill("invoice-" + key, price, "CHARGED")).getActualUnits();
    }

    private long run(Fixture f, User owner) {
        return runs.createOrGetRun(f.project(), new ProductionRunRuntimeService.CreateOrGetRunRequest(
                "paired", "E1", "director", "reviewer"), owner.getId()).id();
    }

    private String ingest(Fixture f, CanvasActor actor, Path file) throws Exception {
        return mediaHelper.ingestGuide(f.project(), file, "source.mp4", "video/mp4", "original", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
    }

    // 复用经容器验证的协议夹具与断言。每次创建独立项目、身份和本地供应商，不复用测试结果。
    private <T> T fixtureBean(Class<T> type) {
        return labelContext.getAutowireCapableBeanFactory().createBean(type);
    }

    private void scenario(int pair, List<Attempt> log, Path clip) throws Exception {
        switch (pair) {
            case 1, 9, 10 -> {
                var loop = fixtureBean(SupervisionWave62bAutonomyLoopIT.class);
                loop.speech = speech;
                loop.captions = captions;
                loop.start();
                try {
                    if (pair == 1) {
                        loop.projectToMasterUsesRealAdmissionQueuesLedgerAndEmergencyBrake();
                        log.add(new Attempt("提前开拍和急停拦截", 4, 0, Work.LOSS));
                        log.add(new Attempt("样声、引导、开拍与母带确认", 4, 0, Work.REVIEW));
                    } else if (pair == 9) {
                        loop.disconnectedStreamDrainsMultiplePagesAndConsumerAcksRemainIndependent();
                        var visual = fixtureBean(SupervisionWave73bFleetOrcaAndCallbackIT.class);
                        visual.prepareProject();
                        visual.setup();
                        try {
                            visual.retryIsFencedAndEscalatesWithSseAndSingleSmallImage();
                        } finally {
                            visual.stop();
                        }
                        director(pair);
                        log.add(new Attempt("过期游标与并发抢签落败", 2, 0, Work.LOSS));
                        log.add(new Attempt("回签", 1, 0, Work.REVIEW));
                    } else {
                        loop.encryptedVisionRejectsPrivateHostsAndOnlyCompleteCalibratedEvidenceCanSign();
                        log.add(new Attempt("降级、缺证与未校准拦截", 3, 0, Work.LOSS));
                        log.add(new Attempt("四维校准确认", 4, 0, Work.CALIBRATION));
                    }
                } finally {
                    loop.close();
                }
            }
            case 2 -> {
                var canon = fixtureBean(SupervisionWave61aKernelIntegrityIT.class);
                canon.prepare();
                canon.handoverValidatesKeysRollsBackAndRefreshesBothSceneLists();
                canon.lookdevUsesParentAssetAndOnlyMatchingTypedAnchors();
                log.add(new Attempt("非法键、重复键、错指回滚", 8, 0, Work.LOSS));
                log.add(new Attempt("交接与锚点核验", 2, 0, Work.REVIEW));
            }
            case 3, 8 -> {
                var kernel = fixtureBean(SupervisionWave62aAutonomyKernelIT.class);
                kernel.start();
                if (pair == 3) {
                    kernel.pauseFencesLateMediaAndBranchesCannotMintMoney();
                    log.add(new Attempt("暂停、分叉、回滚", 3, 0, Work.REWORK));
                    log.add(new Attempt("旧代次和超支被拒", 3, 0, Work.LOSS));
                } else {
                    kernel.disconnectAfterChargeQueriesOriginalKeyAndRequiresAuditedAdministrator();
                    log.add(new Attempt("重试、越权核账和无报价被拒", 6, 0, Work.LOSS));
                    log.add(new Attempt("人工核账", 1, 0, Work.BILLING));
                }
            }
            case 4 -> {
                commonCause(log, clip);
                var fleet = fixtureBean(SupervisionWave73bFleetOrcaAndCallbackIT.class);
                fleet.prepareProject();
                fleet.setup();
                fleet.fleetFiltersBeforeGroupingAndKeepsEvidenceAndSlack();
                log.add(new Attempt("跨项目风险巡检", 1, 0, Work.REVIEW));
            }
            case 5 -> voice(log, clip);
            case 6, 7 -> {
                director(pair);
                log.add(new Attempt(pair == 6 ? "组冲突" : "越界、重放与无效规则", pair == 6 ? 1 : 7, 0, Work.LOSS));
                log.add(new Attempt(pair == 6 ? "另一组签收" : "签发、画框、草拟、确认与撤销", pair == 6 ? 1 : 5, 0, Work.REWORK));
            }
            default -> throw new AssertionError(pair);
        }
    }

    private void director(int pair) throws Exception {
        var bridge = fixtureBean(SupervisionWave63aDirectorBridgeIT.class);
        bridge.prepare();
        try {
            if (pair == 6) {
                bridge.driftReopensOnlyTheEntireAffectedGroup();
            } else if (pair == 7) {
                bridge.redlineRollsBackGrantWhenFrameIsOutsideClip();
                bridge.promotionRequiresReplayAndOnlyAffectsSubsequentWork();
            } else {
                bridge.signedL3OnlyAndOneWinnerEvenWhenBrowserAndOrcaRace();
            }
        } finally {
            bridge.close();
        }
    }

    private void commonCause(List<Attempt> log, Path clip) throws Exception {
        var owner = user();
        var f = fixture(owner, 1);
        var actor = new CanvasActor(owner.getId(), null);
        long run = run(f, owner);
        var media = ingest(f, actor, clip);
        for (int i = 1; i <= 3; i++) {
            var item = shot(f, i, media);
            var branch = heal.repair(f.project(), new BoundedSelfHealService.Request(UUID.randomUUID().toString(),
                    run, 1, item.getId(), item.getVersion(), "PERFORMANCE_DYNAMICS", 400, 2300,
                    new BoundedSelfHealService.Region(.1, .7, .8, .25), 100, List.of("A_CORE")), actor);
            assertThat(branch.getStatus()).isEqualTo(i == 3 ? "COMMON_CAUSE" : "HUMAN_REVIEW");
            log.add(new Attempt("同码熔断", 1, 0, Work.LOSS));
        }
        var overview = rawRequest(jwt(owner), "GET", "/api/supervision/fleet/overview", Map.of());
        assertThat(overview.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(overview.body()).at("/data/groups/0/items").size()).isEqualTo(3);
        var cards = desk.decisions(f.project());
        assertThat(cards).hasSize(1);
        assertThat(cards.getFirst().items()).hasSize(3);
        for (var item : cards.getFirst().items()) {
            restPost(jwt(owner), "/api/supervision/projects/" + f.project() + "/decisions/" + item.decisionId()
                    + "/decide", Map.of("action", "APPROVE_AND_LOCK", "expectedVersion", item.decisionVersion()));
        }
        assertThat(desk.decisions(f.project())).isEmpty();
        log.add(new Attempt("同因合卡裁决", 1, 0, Work.REVIEW));
    }

    private void voice(List<Attempt> log, Path clip) throws Exception {
        var owner = user();
        var f = fixture(owner, 1);
        var actor = new CanvasActor(owner.getId(), null);
        long run = run(f, owner);
        var media = ingest(f, actor, clip);
        var hero = Asset.builder().projectId(f.project()).ownerType(1).ownerId(owner.getId())
                .userId(owner.getId()).type("character").name("阿雨").build();
        assetMapper.insert(hero);
        var voice = VoiceCastBindingEntity.builder().projectId(f.project()).characterAssetId(hero.getId())
                .voiceCode("A").voiceName("角色").build();
        casts.insert(voice);
        var ids = new ArrayList<Long>();
        for (int i = 1; i <= 4; i++) {
            var item = shot(f, i, media);
            ids.add(item.getId());
            scores.insert(VocalActingScoreEntity.builder().projectId(f.project()).shotId(item.getId()).episodeId(f.episode())
                    .speakerCharacterId(hero.getId()).prosodyGatePassed(1).dialogueText("再见").emotionTag("SAD").build());
        }
        voice.setVoiceCode("B");
        casts.updateById(voice);
        var source = new ReshootPlanService.Source("voice", voice.getId(), run, 1);
        var impact = plans.preview(f.project(), source);
        assertThat(impact.affectedShots()).hasSize(4);
        assertThat(impact.representativeRequired()).isTrue();
        assertThatThrownBy(() -> plans.requireProduction(f.project(), run, 1L, ids)).isInstanceOf(SupervisionException.class);
        log.add(new Attempt("整批冻结", 1, 0, Work.LOSS));
        var first = impact.affectedShots().getFirst();
        String base = "/api/supervision/projects/" + f.project();
        var trial = restPost(jwt(owner), base + "/tournaments/representative", Map.of(
                "requestId", "voice-pair", "source", source, "representativeShotId", first.shotId(),
                "targetVersion", first.targetVersion(), "dependencyDigest", first.dependencyDigest(),
                "variants", List.of("LOW", "WARM"))).path("data");
        assertThat(trial.path("trialMode").asText()).isEqualTo("LOCAL_PREVIEW");
        assertThat(trial.path("candidates").size()).isEqualTo(2);
        assertThat(trial.at("/candidates/0/durationMs")).isEqualTo(trial.at("/candidates/1/durationMs"));
        restPost(jwt(owner), base + "/decisions/" + trial.path("decisionId").asLong() + "/decide",
                Map.of("action", "SELECT_WINNER", "expectedVersion", 0, "winnerCandidateId", trial.at("/candidates/0/candidateId")));
        var fleet = rawRequest(jwt(owner), "GET", "/api/supervision/fleet/overview", Map.of());
        assertThat(mapper.readTree(fleet.body()).findValuesAsText("deepLink")).anyMatch(link ->
                link.contains("targetId=" + first.shotId()) && link.endsWith("&sessionId=" + trial.path("sessionId").asText()));
        restPost(jwt(owner), base + "/lineage/approve-representative", Map.of("representativeApproved", true,
                "sessionId", trial.path("sessionId"), "targetVersion", first.targetVersion(),
                "dependencyDigest", first.dependencyDigest(), "scopeDigest", impact.scopeDigest()));
        plans.requireProduction(f.project(), run, 1L, ids);
        // 对比视图须按片源匹配质检，另一版仍只有本地探测。
        String video = trial.at("/candidates/1/videoUrl").asText().substring("/api/media-content/".length());
        critics.insert(VlmCriticReportEntity.builder().projectId(f.project()).targetKind("shot").targetId(first.shotId())
                .mediaResourceId(video).providerMode("LOCAL_DETERMINISTIC").evidenceGrade("HEURISTIC_DEGRADED")
                .overallScore(64).characterConsistencyScore(75).verdict("SELF_HEAL_REQUIRED").build());
        var comparison = labelContext.getBean(RepresentativeTrialService.class).compare(f.project(), trial.path("sessionId").asLong());
        assertThat(comparison.candidates().getFirst().evidenceGrade()).isEqualTo("LOCAL_PROBE");
        assertThat(comparison.candidates().getLast().evidenceGrade()).isEqualTo("HEURISTIC_DEGRADED");
        assertThat(comparison.candidates().getLast().qualityScore()).isEqualByComparingTo("64");
        log.add(new Attempt("改声试制、同步选优与确认", 3, 0, Work.REWORK));
    }

    record Metrics(double effortPerMinute, double passRate, double unitCost, double onTimeRate) {
    }

    private static Metrics metrics(List<Result> rows) {
        assertThat(rows).hasSize(10);
        double minutes = rows.stream().mapToInt(Result::seconds).sum() / 60.0;
        assertThat(rows.stream().mapToLong(Result::lost).sum()).isGreaterThanOrEqualTo(773);
        for (var row : rows) {
            var failures = row.attempts().stream().filter(Attempt::failed).toList();
            assertThat(failures).allMatch(a -> a.actions() > 0);
            assertThat(row.paid() - row.lost()).isEqualTo(row.attempts().stream()
                    .filter(a -> !a.failed()).mapToLong(Attempt::units).sum());
            assertThat(row.effort() - failures.stream().mapToLong(a -> 12L * a.actions()).sum())
                    .isEqualTo(row.attempts().stream().filter(a -> !a.failed()).mapToLong(a -> 12L * a.actions()).sum()
                            + (long) row.seconds() * row.submissions());
        }
        return new Metrics(rows.stream().mapToLong(Result::effort).sum() / minutes,
                rows.stream().mapToInt(Result::passes).sum() / (double) rows.stream().mapToInt(Result::submissions).sum(),
                rows.stream().mapToLong(Result::paid).sum() / minutes,
                rows.stream().filter(Result::onTime).count() / (double) rows.size());
    }

    private static long seconds(Result row, Work work) {
        long operations = row.attempts().stream().filter(a -> a.work() == work).mapToLong(Attempt::actions).sum();
        long playback = switch (work) {
            case REVIEW -> row.seconds();
            case LOSS -> (long) row.seconds() * (row.submissions() - 1);
            default -> 0L;
        };
        return operations * 12 + playback;
    }

    private static String detail(Result row) {
        var times = Arrays.stream(Work.values()).mapToLong(w -> seconds(row, w)).toArray();
        assertThat(Arrays.stream(times).sum()).isEqualTo(row.effort());
        assertThat(row.paid()).isLessThanOrEqualTo(1000);
        return Arrays.toString(times) + "/" + row.paid() + "u/" + (row.onTime() ? row.seconds() : 0) + "s";
    }

    private static double productivity(String arm, List<Result> rows) {
        var times = Arrays.stream(Work.values()).mapToLong(w -> rows.stream().mapToLong(r -> seconds(r, w)).sum()).toArray();
        long eligible = rows.stream().filter(Result::onTime).filter(r -> r.passes() > 0).mapToLong(Result::seconds).sum();
        assertThat(Arrays.stream(times).min().orElseThrow()).isPositive();
        double result = eligible * 60d / Arrays.stream(times).sum();
        System.out.printf("W73C EFFORT sandbox model %s work=%s eligible=%ds minutesPerHour=%.9f%n",
                arm, Arrays.toString(times), eligible, result);
        return result;
    }

    @AfterAll
    static void northStar() {
        double baseline = productivity("BASE", legacy);
        assertThat(baseline).isPositive();
        double uplift = 100 * (productivity("AI", current) / baseline - 1);
        System.out.printf("W73C UPLIFT sandbox model %.8f%%%n", uplift);
        assertThat(uplift).isGreaterThanOrEqualTo(40);
        var old = metrics(legacy);
        var now = metrics(current);
        double reductionPct = 100 * (1 - now.effortPerMinute() / old.effortPerMinute());
        System.out.println("NORTH " + old + " -> " + now + " reductionPct=" + reductionPct);
        assertThat(reductionPct).isGreaterThanOrEqualTo(50.0);
        assertThat(now.passRate()).isGreaterThanOrEqualTo(old.passRate());
        assertThat(now.unitCost()).isLessThanOrEqualTo(old.unitCost());
        assertThat(now.onTimeRate()).isGreaterThanOrEqualTo(old.onTimeRate());
    }
}
