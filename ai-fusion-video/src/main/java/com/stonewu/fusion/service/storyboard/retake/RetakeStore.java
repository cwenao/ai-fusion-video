package com.stonewu.fusion.service.storyboard.retake;

import com.stonewu.fusion.service.editor.EditorEditPolicy;

import com.stonewu.fusion.service.storyboard.VideoEditGuard;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.storyboard.StoryboardRetake;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardRetakeMapper;
import com.stonewu.fusion.mapper.system.UserMapper;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.ResourceQueryService;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;
import com.stonewu.fusion.service.resource.model.ResourceSnapshot;
import com.stonewu.fusion.service.storyboard.ShotVideoState;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import static com.stonewu.fusion.service.storyboard.retake.RetakeDraft.*;

@Component
@RequiredArgsConstructor
class RetakeStore {
    private final ChargeLedgerService charges;
    private final StoryboardRetakeMapper rows;
    private final CanvasAccessPolicy access;
    private final ResourceQueryService resources;
    private final ResourceCommandService commands;
    private final RetakeMedia media;
    private final ProjectMapper projects;
    private final UserMapper users;
    private final CanvasJson json;
    private final VideoEditGuard guard;
    private final EditorEditPolicy policy;

    record Request(Scope scope, RetakeOperation operation, ObjectNode input, String requestId, String hash) {
    }

    ResourceSnapshot shot(Scope scope, boolean write) {
        var shot = resources.get(CanvasValueType.SHOT, scope.shotId(), scope.actor());
        if (!Objects.equals(scope.projectId(), shot.header().projectId())
                || scope.sceneId() != shot.data().path("storyboardSceneId").asLong()) {
            throw new BusinessException(404, "本场次中未找到该分镜");
        }
        if (write) {
            access.requireProjectEditor(scope.projectId(), scope.actor());
        }
        return shot;
    }

    void requireCurrent(Scope scope, ResourceSnapshot shot, RetakeDraft draft, boolean lock) {
        requireEditable(scope, shot);
        if (draft.expectedVersion != shot.header().version() || !draft.current.equals(current(scope, shot, lock))) {
            throw new BusinessException(409, "分镜或底片已更换，草稿已保留，请重新核对版本");
        }
        // 旧修订器没有可独立授权的局部锁范围，整条底片和所有候选都按当前绑定核对。
        media.requireEditableCandidates(scope, List.of(draft.base));
        media.check(scope, draft.base, MediaKind.VIDEO, lock);
    }

    void requirePreviewTarget(Scope scope, boolean publishing) {
        if (publishing) {
            projects.lock(scope.projectId());
        }
        requireEditable(scope, shot(scope, false));
    }

    private void requireEditable(Scope scope, ResourceSnapshot shot) {
        policy.requireActive(scope.projectId());
        ShotVideoState.requireEditable(shot.data());
        guard.requireUnlockedSelections(List.of(scope.shotId()));
    }

    Source current(Scope scope, ResourceSnapshot shot, boolean lock) {
        String video = shot.data().path(ShotVideoState.videoField(shot.data())).textValue();
        if (!MediaReference.managed(video)) {
            throw new BusinessException("请先将分镜视频原件导入项目");
        }
        return media.require(scope, MediaReference.id(video), MediaKind.VIDEO, lock);
    }

    List<StoryboardRetakeMapper.History> history(Scope scope) {
        return rows.history(scope.projectId(), scope.shotId());
    }

    List<String> drafts(Scope scope) {
        return rows.selectList(Wrappers.<StoryboardRetake>lambdaQuery().select(StoryboardRetake::getDraftId)
                        .eq(StoryboardRetake::getProjectId, scope.projectId()).eq(StoryboardRetake::getShotId, scope.shotId())
                        .eq(StoryboardRetake::getActorUserId, scope.actor().userId())
                        .eq(StoryboardRetake::getOperation, RetakeOperation.OPEN.name())
                        .orderByDesc(StoryboardRetake::getId))
                .stream().map(StoryboardRetake::getDraftId).toList();
    }

    RetakeDraft load(Scope scope, ObjectNode input) {
        var rowsFound = rows.selectPage(new Page<>(1, 1, false), Wrappers.<StoryboardRetake>lambdaQuery()
                .eq(StoryboardRetake::getDraftId, input.path("draftId").asText())
                .eq(StoryboardRetake::getProjectId, scope.projectId()).eq(StoryboardRetake::getShotId, scope.shotId())
                .eq(StoryboardRetake::getActorUserId, scope.actor().userId())
                .ne(StoryboardRetake::getOperation, RetakeOperation.RESTORE.name())
                .orderByDesc(StoryboardRetake::getDraftVersion)).getRecords();
        if (rowsFound.isEmpty()) {
            throw new BusinessException(404, "未找到可用的分镜修订草稿");
        }
        var row = rowsFound.getFirst();
        if (input.has("draftVersion") && row.getDraftVersion() != input.get("draftVersion").intValue()) {
            throw new BusinessException(409, "草稿已更新，请重新打开后核对");
        }
        return json.read(row.getSnapshotJson(), RetakeDraft.class);
    }

    RetakeDraft replay(Request request) {
        access.requireProjectEditor(request.scope.projectId(), request.scope.actor());
        var row = rows.selectOne(Wrappers.<StoryboardRetake>lambdaQuery()
                .eq(StoryboardRetake::getActorUserId, request.scope.actor().userId())
                .eq(StoryboardRetake::getRequestId, request.requestId));
        if (row == null) {
            return null;
        }
        if (!row.getRequestHash().equals(request.hash)) {
            throw new BusinessException(409, "请求标识已用于其他修订内容");
        }
        return json.read(row.getSnapshotJson(), RetakeDraft.class);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RetakeDraft save(Request request, RetakeDraft prepared, Consumer<RetakeDraft> mutation) {
        if (request.operation == RetakeOperation.CANCEL) {
            charges.lockDispatch();
        }
        var scope = request.scope;
        if (users.lockEnabled(scope.actor().userId()) == null) {
            throw new BusinessException(403, "当前账号不可用");
        }
        projects.lock(scope.projectId());
        var shot = shot(scope, true);
        var existing = replay(request);
        if (existing != null) {
            return existing;
        }
        var draft = prepared.draftVersion == 0 ? prepared : load(scope, request.input);
        if (request.operation != RetakeOperation.CANCEL) {
            requireCurrent(scope, shot, draft, true);
        }
        mutation.accept(draft);
        draft.draftVersion++;
        rows.insert(StoryboardRetake.builder().projectId(scope.projectId()).shotId(scope.shotId())
                .actorUserId(scope.actor().userId()).draftId(draft.draftId).draftVersion(draft.draftVersion)
                .operation(request.operation.name()).requestId(request.requestId).requestHash(request.hash)
                .snapshotJson(json.write(draft)).build());
        return draft;
    }

    void apply(Request request, RetakeDraft draft, Verified result) {
        media.requireMaster(result.master());
        draft.adoptedFrames = draft.edits.stream().mapToInt(edit -> edit.target().length()).sum();
        draft.appliedId = draft.previewId;
        patch(request, draft, result.master(), result.poster().url(), true);
    }

    void restore(Request request, RetakeDraft draft) {
        var scope = request.scope;
        var record = history(scope).stream().filter(row -> row.version() == request.input.path("historyVersion").intValue())
                .findFirst().orElseThrow(() -> new BusinessException("找不到此分镜的历史版本"));
        Source video = media.require(scope, MediaReference.id(record.video()), MediaKind.VIDEO, true);
        if (record.poster() != null) {
            media.require(scope, MediaReference.id(record.poster()), MediaKind.IMAGE, true);
        }
        patch(request, draft, video, record.poster(), record.generated());
    }

    private void patch(Request request, RetakeDraft draft, Source video, String poster, boolean generated) {
        ObjectNode fields = json.object(Map.of());
        if (generated) {
            fields.put("generatedVideoUrl", video.url());
        } else {
            fields.putNull("generatedVideoUrl").put("videoUrl", video.url());
        }
        fields.putObject("customDataChanges").put("videoPosterUrl", poster);
        var receipt = commands.patch(new ResourcePatchCommand("retake:" + request.hash, CanvasValueType.SHOT,
                request.scope.shotId(), draft.expectedVersion, fields), request.scope.context());
        draft.expectedVersion = receipt.result().get("version").intValue();
        draft.current = video;
    }
}
