package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.supervision.OverrideAuthorizationMapper;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.ResourceQueryService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourceCreateCommand;
import com.stonewu.fusion.service.resource.model.ResourceDeleteCommand;
import com.stonewu.fusion.service.resource.model.StoryboardChildrenCommand;
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.UUID;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.PROJECT;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SCRIPT_EPISODE;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SCRIPT_SCENE;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SHOT;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.STORYBOARD;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.STORYBOARD_EPISODE;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.STORYBOARD_SCENE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GovernanceDeletionIT extends SupervisionPhase5IntegrationSupport {
    @Autowired
    ResourceCommandService commands;
    @Autowired
    ResourceQueryService queries;
    @Autowired
    ResourceReadRepository records;
    @Autowired
    TargetLeaseService leases;
    @Autowired
    OverrideAuthorizationMapper grants;
    @Autowired
    ImpactLineageService impacts;

    private User owner;
    private ResourceCommandContext context;
    private Fixture f;
    private long shot;

    @BeforeEach
    void prepare() {
        owner = user();
        context = ResourceCommandContext.user(new CanvasActor(owner.getId(), null), null);
        f = fixture(owner, 1);
        shot = emptyShot(f).getId();
    }

    private long id(CanvasValueType type) {
        return switch (type) {
            case PROJECT -> f.project();
            case STORYBOARD -> f.board();
            case STORYBOARD_EPISODE -> f.episode();
            case STORYBOARD_SCENE -> f.scene();
            case SHOT -> shot;
            default -> throw new IllegalArgumentException();
        };
    }

    private String key() {
        return UUID.randomUUID().toString();
    }

    private void delete(CanvasValueType type) {
        int version = records.require(type, id(type), false).version();
        if (type == STORYBOARD) {
            commands.execute(new StoryboardChildrenCommand(key(), STORYBOARD, f.board(), version,
                    StoryboardChildrenCommand.Mode.CLEAR, List.of(), List.of()), context);
        } else {
            commands.execute(new ResourceDeleteCommand(key(), type, id(type), version), context);
        }
    }

    private void assertIntact(int shotVersion) {
        for (var type : List.of(PROJECT, STORYBOARD, STORYBOARD_EPISODE, STORYBOARD_SCENE, SHOT)) {
            var row = records.historical(type, id(type));
            assertThat(row.deleted()).isFalse();
            assertThat(row.version()).isEqualTo(type == SHOT ? shotVersion : 0);
        }
    }

    @ParameterizedTest
    @EnumSource(value = CanvasValueType.class, names = {"SHOT", "STORYBOARD_SCENE", "STORYBOARD_EPISODE",
            "STORYBOARD", "PROJECT"})
    void deleteAndClearNeverSeedGovernanceForRemovedResources(CanvasValueType type) {
        delete(type);
        for (var child : List.of(SHOT, STORYBOARD_SCENE, STORYBOARD_EPISODE, STORYBOARD, PROJECT)) {
            if (type == STORYBOARD && child == STORYBOARD) {
                break;
            }
            assertThat(records.historical(child, id(child)).deleted()).isTrue();
            if (child != PROJECT) {
                assertThat(governanceService.getSnapshot(f.project(), child.code(), id(child)).id()).isNull();
            }
            if (child == type) {
                break;
            }
        }
        assertThat(governanceService.listByProject(f.project(), null, "DIRTY")).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"SHOT,LOCKED", "SHOT,APPROVED", "STORYBOARD_SCENE,LOCKED", "STORYBOARD_SCENE,APPROVED",
            "STORYBOARD_EPISODE,LOCKED", "STORYBOARD_EPISODE,APPROVED"})
    void protectedTargetBlocksDirectAndCascadedDeletion(CanvasValueType target, TargetGovernanceState state) {
        governanceService.transition(f.project(), target.code(), id(target), null, state, owner.getId(), "审片", null, true);
        for (var type : List.of(target, STORYBOARD, PROJECT)) {
            assertConflict(() -> delete(type), "LOCKED_OVERWRITE_FORBIDDEN");
            assertIntact(target == SHOT && state == TargetGovernanceState.LOCKED ? 1 : 0);
        }
    }

    @ParameterizedTest
    @EnumSource(value = CanvasValueType.class, names = {"SHOT", "STORYBOARD_SCENE", "STORYBOARD_EPISODE"})
    void activeLeaseBlocksEvenManagerAndRollsBackWholeTree(CanvasValueType target) {
        SupervisionTestActor.as(owner.getId(), () -> leases.acquire(f.project(),
                List.of(new TargetLeaseService.LeaseTarget(target.code(), id(target))), "other", null, 60, "剪辑"));
        for (var type : List.of(target, STORYBOARD, PROJECT)) {
            assertConflict(() -> SupervisionRequestContext.runWith(
                    new SupervisionRequestContext.Scope("manager", null, null, true), () -> delete(type)),
                    "LEASE_CONFLICT");
            assertIntact(0);
        }
    }

    @Test
    void leaseHolderNeedsBothTheRightIdentityAndLeaseToken() {
        var lease = SupervisionTestActor.as(owner.getId(), () -> leases.acquire(f.project(),
                List.of(new TargetLeaseService.LeaseTarget("shot", shot)), "owner", null, 60, "剪辑")).getFirst();
        var noToken = new SupervisionRequestContext.Scope("owner", null, null, false);
        assertConflict(() -> SupervisionRequestContext.runWith(noToken, () -> delete(SHOT)), "LEASE_CONFLICT");
        assertIntact(0);
        var holder = new SupervisionRequestContext.Scope("owner", null, null, false, List.of(lease.leaseToken()), false);
        SupervisionRequestContext.runWith(holder, () -> delete(SHOT));
        assertThat(records.historical(SHOT, shot).deleted()).isTrue();
    }

    @Test
    void grantConsumedExactlyOnceAndRestoredOnLaterDenial() {
        lock(f, "shot", shot, owner);
        lock(f, "storyboardScene", f.scene(), owner);
        var grant = governanceService.issueOverrideAuthorization(f.project(), null, "shot", shot,
                "SINGLE_USE", owner.getId(), "批准删除", 10);
        var scope = new SupervisionRequestContext.Scope(null, null, grant.getAuthToken(), false);
        // 单镜授权不能用于删除包含其他锁定场次的整板，越权失败后必须回滚原许可。
        assertThatThrownBy(() -> SupervisionRequestContext.runWith(scope, () -> delete(STORYBOARD)))
                .isInstanceOfSatisfying(SupervisionException.class, denied -> {
                    assertThat(denied.getCode()).isEqualTo(403);
                    assertThat(denied.getErrorCode()).isEqualTo("ACCESS_DENIED");
                });
        assertIntact(1);
        assertThat(grants.selectById(grant.getId()).getRemainingUses()).isOne();
        governanceService.transition(f.project(), "storyboardScene", f.scene(), null,
                TargetGovernanceState.DRAFT, owner.getId(), "解除场次锁定", null, true);
        SupervisionRequestContext.runWith(scope, () -> delete(SHOT));
        assertThat(grants.selectById(grant.getId()).getRemainingUses()).isZero();
        assertThat(storyboardItemMapper.selectById(shot)).isNull();
    }

    @Test
    void managerCanDeleteLockedShotAndInvalidGrantCannotBypassStandaloneLock() {
        storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                .eq(StoryboardItem::getId, shot).set(StoryboardItem::getVideoLocked, true));
        assertConflict(() -> SupervisionRequestContext.runWith(
                new SupervisionRequestContext.Scope(null, null, "invalid", false), () -> delete(PROJECT)),
                "LOCKED_OVERWRITE_FORBIDDEN");
        assertIntact(0);
        lock(f, "shot", shot, owner);
        SupervisionRequestContext.runWith(new SupervisionRequestContext.Scope(null, null, null, true),
                () -> delete(STORYBOARD));
        assertThat(storyboardItemMapper.selectById(shot)).isNull();
    }

    @ParameterizedTest
    @EnumSource(value = CanvasValueType.class, names = {"SCRIPT_SCENE", "SCRIPT_EPISODE", "PROJECT"})
    void deletingScriptMarksOnlySurvivingDescendantsDirty(CanvasValueType target) {
        long project = commands.execute(new ResourceCreateCommand(key(), PROJECT, null,
                mapper.createObjectNode().put("name", "剧本级联")), context).result().required("id").longValue();
        long script = queries.script(project, context.actor()).required("id").longValue();
        long episode = commands.execute(new ResourceCreateCommand(key(), SCRIPT_EPISODE, project,
                mapper.createObjectNode().put("scriptId", script).put("parentVersion", 0).put("episodeNumber", 1)),
                context).result().required("id").longValue();
        long scene = commands.execute(new ResourceCreateCommand(key(), SCRIPT_SCENE, project,
                mapper.createObjectNode().put("episodeId", episode).put("parentVersion", 0).put("sceneHeading", "山门")),
                context).result().required("id").longValue();
        impacts.addEdge(project, "scriptScene", scene, "scriptEpisode", episode, "场次影响分集");
        long targetId = target == PROJECT ? project : target == SCRIPT_EPISODE ? episode : scene;
        int version = records.require(target, targetId, false).version();
        commands.execute(new ResourceDeleteCommand(key(), target, targetId, version), context);
        assertThat(records.historical(SCRIPT_SCENE, scene).deleted()).isTrue();
        assertThat(records.historical(SCRIPT_EPISODE, episode).deleted()).isEqualTo(target != SCRIPT_SCENE);
        var dirty = governanceService.listByProject(project, null, "DIRTY");
        if (target == SCRIPT_SCENE) {
            assertThat(dirty).singleElement().satisfies(row -> {
                assertThat(row.targetKind()).isEqualTo("scriptEpisode");
                assertThat(row.targetId()).isEqualTo(episode);
            });
        } else {
            assertThat(dirty).isEmpty();
        }
    }

    private void assertConflict(Runnable action, String code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(SupervisionException.class, ex -> {
            assertThat(ex.getCode()).isEqualTo(409);
            assertThat(ex.getErrorCode()).isEqualTo(code);
        });
    }
}
