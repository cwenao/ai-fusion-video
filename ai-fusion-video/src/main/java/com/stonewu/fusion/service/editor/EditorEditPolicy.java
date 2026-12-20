package com.stonewu.fusion.service.editor;

import com.stonewu.fusion.service.production.StageBaselines;
import com.stonewu.fusion.service.generation.GenerationKind;

import com.stonewu.fusion.entity.editor.EditorProject;

import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.mapper.editor.EditorProjectMapper;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.resource.model.*;
import com.stonewu.fusion.service.storyboard.ShotVideoState;
import com.stonewu.fusion.service.storyboard.VideoEditGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SHOT;
import static com.stonewu.fusion.service.editor.EditorProtocol.conflict;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SCRIPT_SCENE;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.ASSET;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.ASSET_ITEM;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.STORYBOARD_SCENE;
import static com.stonewu.fusion.service.editor.EditorProtocol.denied;
import static com.stonewu.fusion.service.storyboard.ShotVideoState.*;

@Component
@RequiredArgsConstructor
public class EditorEditPolicy {
    private final EditorProjectMapper projects;
    private final StageBaselines stages;
    private final VideoEditGuard guard;
    private final CanvasAccessPolicy access;
    private final EditorCommands commands;
    private final ResourceReadRepository resources;

    // 在资源命令提交前检查实际写集合。历史恢复和批量命令的旧值由原写入器采集。
    public void check(ResourceCommand command, ResourceCommandContext context, ResourceMutation mutation) {
        // END 只关闭已失败或取消的原作业，不能发布任何媒体。项目冻结时也要允许清理运行状态。
        if (command instanceof ComposeWritebackCommand job && job.stage() == ComposeWritebackCommand.Stage.END) {
            return;
        }
        // videoLockReason 仅在单镜独立锁定命令中通过输入校验。父级升版也属于同一笔解锁。
        var lock = command instanceof ResourcePatchCommand patch && patch.resourceType() == SHOT
                && patch.patch().has("videoLockReason") ? patch.patch().required(LOCKED) : null;
        boolean unlock = lock != null && !lock.booleanValue();
        var affectedShots = new ArrayList<Long>();
        var modes = new HashMap<Long, Boolean>();
        Map<Long, JsonNode> previous = null;
        var upstream = new HashSet<String>();
        for (var change : mutation.changes()) {
            if (change.projectId() == null) {
                continue;
            }
            if (!modes.computeIfAbsent(change.projectId(), this::managed)) {
                continue;
            }
            String through = switch (change.resourceType()) {
                case ASSET, ASSET_ITEM -> "SCRIPT";
                case STORYBOARD, STORYBOARD_EPISODE, STORYBOARD_SCENE, SHOT -> "ART";
                default -> null;
            };
            if (through != null && !unlock && upstream.add(change.projectId() + "/" + through)) {
                stages.require(change.projectId(), through);
            }
            if (!Set.of(SHOT, STORYBOARD_SCENE, ASSET, ASSET_ITEM, SCRIPT_SCENE).contains(change.resourceType())) {
                continue;
            }
            if (change.resourceType() == SHOT) {
                affectedShots.add(change.resourceId());
                if (previous == null) {
                    previous = new HashMap<>();
                    collectShots(mutation.previousValues(), previous);
                }
                var before = previous.get(change.resourceId());
                var fields = change.changedFields();
                boolean replacesVideo = fields.contains("generatedVideoUrl") || fields.contains("videoUrl");
                if (fields.contains(LOCKED) || fields.contains(REVIEW) && !(replacesVideo && resetOnReplacement(change, before))) {
                    if (!context.origin().equals("user") || command.requestId().startsWith("mcp:")) {
                        throw denied();
                    }
                    access.requireProjectManager(change.projectId(), context.actor());
                }
                if (fields.contains(LOCKED) && lock == null) {
                    throw conflict("请单独锁定或解锁视频，并填写原因");
                }
                if (before != null && before.path(LOCKED).asBoolean() && !unlock) {
                    throw ShotVideoState.locked(change.resourceId());
                }
            }
            commands.emit(change.projectId(), "target.changed", change.resourceType().code() + "_" + change.resourceId(),
                    change.version());
        }
        if (!affectedShots.isEmpty()) {
            guard.requireUnlockedSelections(affectedShots);
        }
    }

    public void requireActive(long project) {
        requireActive(projects.selectById(project));
    }

    // 换片时原写入器会自动退回待审，不能仅凭请求包含视频字段放行审批。
    private boolean resetOnReplacement(ResourceChange change, JsonNode before) {
        var header = resources.require(SHOT, change.resourceId(), false);
        var after = resources.data(header);
        return before != null && !sameVideo(before, after) && PENDING.equals(after.path(REVIEW).textValue());
    }

    public boolean managed(long project) {
        var row = projects.selectById(project);
        requireActive(row);
        return row != null && "STUDIO".equals(row.getModeCode());
    }

    // 已受理请求可以查看原回执和转存媒体。新受理与真正发送前分别核对暂停状态。
    public void requireGenerationEnabled(Long project, GenerationKind kind) {
        if (project != null && managed(project)) {
            stages.require(project, kind == GenerationKind.IMAGE ? "SCRIPT" : "BOARD");
        }
    }

    private void requireActive(EditorProject project) {
        if (project != null && "FROZEN".equals(project.getModeCode())) {
            throw conflict("项目制作已暂停，请联系项目负责人恢复");
        }
    }

    private void collectShots(JsonNode previous, Map<Long, JsonNode> shots) {
        for (var operation : previous.path("operations")) {
            collectShots(operation, shots);
        }
        for (var entry : previous.path("resources")) {
            var header = entry.path("header");
            if (header.path("resourceType").asText().equals(SHOT.code())) {
                shots.putIfAbsent(header.required("resourceId").longValue(), entry.required("data"));
            }
        }
    }
}
