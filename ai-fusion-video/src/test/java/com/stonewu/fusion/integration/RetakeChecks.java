package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.media.MediaResourceEntity;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.service.generation.job.PaidDispatchService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.media.MediaJobEntity;
import com.stonewu.fusion.mapper.media.MediaJobMapper;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.ai.AiModelService;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.canvas.run.mcp.CanvasMcpSchemas;
import com.stonewu.fusion.service.generation.GenerationModelCapabilityService;
import com.stonewu.fusion.service.generation.StoryboardVideoReferences;
import com.stonewu.fusion.service.generation.job.GenerationJobCommands;
import com.stonewu.fusion.service.generation.job.GenerationModelSnapshot;
import com.stonewu.fusion.service.generation.job.GenerationSubmissionService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.job.MediaJobWorker;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.ResourceQueryService;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;
import com.stonewu.fusion.service.storyboard.retake.StoryboardRetakes;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.integration.MediaResourceTestContext.*;
import static com.stonewu.fusion.service.storyboard.retake.RetakeOperation.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

final class RetakeChecks {
    static void register(AnnotationConfigApplicationContext context) {
        context.register(CanvasMcpSchemas.class);
        for (Class<?> type : List.of(AiModelService.class, GenerationModelCapabilityService.class,
                StoryboardVideoReferences.class, GenerationJobCommands.class, GenerationModelSnapshot.class,
                GenerationSubmissionService.class, PaidDispatchService.class)) {
            context.getBeanFactory().registerSingleton(type.getSimpleName(), mock(type));
        }
        context.scan("com.stonewu.fusion.service.storyboard.retake");
    }

    static void verify(AnnotationConfigApplicationContext context, long shot, String base, MediaResource source,
                       MediaJobWorker worker) {
        var service = context.getBean(StoryboardRetakes.class);
        var json = context.getBean(CanvasJson.class);
        var resources = context.getBean(ResourceQueryService.class);
        var commands = context.getBean(ResourceCommandService.class);
        var before = resources.get(CanvasValueType.SHOT, shot, OWNER).data();
        var scope = json.object(Map.of("projectId", "71", "sceneId", before.get("storyboardSceneId").asText(),
                "shotId", String.valueOf(shot)));
        var metadata = json.object(Map.of("videoPrompt", "完整提示词", "duration", 1,
                "customData", Map.of("h3Shots", List.of(Map.of("seconds", "0–1")))));
        commands.patch(new ResourcePatchCommand(id(), CanvasValueType.SHOT, shot, 0, metadata), USER);
        var inspect = service.execute(INSPECT, scope, OWNER);
        assertThatThrownBy(() -> service.execute(INSPECT, scope, OTHER)).isInstanceOf(BusinessException.class);
        var version = scope.deepCopy().put("baseId", base).put("expectedVersion", 1)
                .put("baseVersion", inspect.at("/base/version").intValue());
        var open = version.deepCopy().put("requestId", id());
        open.putObject("work").put("start", 0).put("end", 12);
        open.putArray("cuts").add(6);
        var draft = service.execute(OPEN, open, OWNER);
        var key = scope.deepCopy().put("draftId", draft.get("draftId").asText());
        var bind = key.deepCopy().put("draftVersion", 1).put("requestId", id()).put("mediaId", source.id())
                .put("mediaVersion", source.version()).put("inFrame", 1);
        bind.putObject("target").put("start", 1).put("end", 11);
        var bound = service.execute(BIND, bind, OWNER);
        assertThat(bound.get("candidates")).hasSize(2);
        assertThat(service.execute(BIND, bind, OWNER).get("candidates")).isEqualTo(bound.get("candidates"));
        assertThatThrownBy(() -> service.execute(BIND, bind.deepCopy().put("inFrame", 0), OWNER))
                .hasMessageContaining("请求标识");
        var preview = key.deepCopy().put("draftVersion", 2).put("requestId", id());
        var edits = preview.putArray("edits");
        for (var item : bound.get("candidates")) {
            edits.addObject().put("candidateId", item.get("id").asText()).put("inFrame", item.get("inFrame").intValue())
                    .set("target", item.get("target"));
        }
        // 排队取消和过期后都可以复用同一批候选，旧任务不能用于回填。
        var queued = service.execute(PREVIEW, preview, OWNER);
        var cancel = key.deepCopy().put("draftVersion", queued.path("draftVersion").intValue())
                .put("requestId", id()).put("taskId", queued.path("previewId").asText());
        var cancelled = service.execute(CANCEL, cancel, OWNER);
        assertThat(worker.runOne()).isTrue();
        assertThat(service.execute(STATUS, key, OWNER).at("/preview/status").asText()).isEqualTo("CANCELLED");
        var expired = service.execute(PREVIEW, preview.deepCopy().put("requestId", id())
                .put("draftVersion", cancelled.path("draftVersion").intValue()), OWNER);
        context.getBean(MediaJobMapper.class).update(Wrappers.<MediaJobEntity>lambdaUpdate()
                .eq(MediaJobEntity::getId, expired.path("previewId").asText())
                .set(MediaJobEntity::getDeadlineAt, LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1)));
        assertThat(worker.runOne()).isTrue();
        assertThat(service.execute(STATUS, key, OWNER).at("/preview/status").asText()).isEqualTo("FAILED");
        var pending = service.execute(PREVIEW, preview.deepCopy().put("requestId", id())
                .put("draftVersion", expired.path("draftVersion").intValue()), OWNER);
        assertThat(worker.runOne()).isTrue();
        var ready = service.execute(STATUS, key, OWNER);
        assertThat(ready.at("/preview/status").asText()).as(ready.toString()).isEqualTo("SUCCEEDED");
        assertThat(resources.get(CanvasValueType.SHOT, shot, OWNER).header().version()).isEqualTo(1);
        var apply = version.deepCopy().put("requestId", id()).put("draftVersion", pending.get("draftVersion").intValue())
                .put("draftId", draft.get("draftId").asText()).put("previewId", pending.path("previewId").asText());
        assertThatThrownBy(() -> service.execute(APPLY, apply.deepCopy()
                .put("previewId", expired.path("previewId").asText()), OWNER)).hasMessageContaining("试剪已过期");
        var master = ready.at("/preview/results/master/mediaId").asText();
        var media = context.getBean(MediaResourceMapper.class);
        assertThat(media.selectById(master).getPurpose()).isEqualTo("FORMAL_PRINCIPAL_SHOOT");
        // 母版核验后才发现候选是前置素材时，应用必须回滚，保留草稿和原分镜。
        var originalPurpose = media.selectById(source.id()).getPurpose();
        media.update(null, Wrappers.<MediaResourceEntity>lambdaUpdate().eq(MediaResourceEntity::getId, source.id())
                .set(MediaResourceEntity::getPurpose, "PRE_PRODUCTION_GUIDE"));
        try {
            assertThatThrownBy(() -> service.execute(APPLY, apply, OWNER)).isInstanceOfSatisfying(
                    SupervisionException.class, failure ->
                            assertThat(failure.getErrorCode()).isEqualTo("ARTIFACT_PURPOSE_MISMATCH"));
            assertThat(resources.get(CanvasValueType.SHOT, shot, OWNER).header().version()).isEqualTo(1);
        } finally {
            media.update(null, Wrappers.<MediaResourceEntity>lambdaUpdate().eq(MediaResourceEntity::getId, source.id())
                    .set(MediaResourceEntity::getPurpose, originalPurpose));
        }
        var adopted = service.execute(APPLY, apply, OWNER);
        assertThat(service.execute(APPLY, apply, OWNER).path("expectedVersion").intValue()).isEqualTo(2);
        var after = resources.get(CanvasValueType.SHOT, shot, OWNER).data();
        assertThat(after.path("generatedVideoUrl").asText()).isEqualTo(
                MediaReference.of(ready.at("/preview/results/master/mediaId").asText()));
        assertThat(after.at("/customData/videoPosterUrl").asText()).isEqualTo(
                MediaReference.of(ready.at("/preview/results/poster/mediaId").asText()));
        assertThat(after.at("/customData/h3Shots")).isEqualTo(metadata.at("/customData/h3Shots"));
        assertThat(after.get("videoPrompt")).isEqualTo(metadata.get("videoPrompt"));
        assertThat(after.get("duration").asDouble()).isEqualTo(1);
        var undo = key.deepCopy().put("draftVersion", adopted.path("draftVersion").intValue()).put("requestId", id());
        undo.set("target", edits.get(0).get("target"));
        var reduced = service.execute(UNDO, undo, OWNER);
        assertThat(reduced.get("edits")).hasSize(1);
        assertThat(worker.runOne()).isTrue();
        assertThat(service.execute(STATUS, key, OWNER).at("/preview/status").asText()).isEqualTo("SUCCEEDED");
        var restore = scope.deepCopy().put("requestId", id()).put("historyVersion", 1).put("expectedVersion", 2)
                .put("baseId", adopted.at("/current/mediaId").asText())
                .put("baseVersion", adopted.at("/current/version").intValue());
        service.execute(RESTORE, restore, OWNER);
        assertThatThrownBy(() -> service.execute(APPLY, apply.deepCopy().put("requestId", id())
                .put("draftVersion", reduced.path("draftVersion").intValue())
                .put("expectedVersion", 2).put("previewId", reduced.path("previewId").asText()), OWNER))
                .hasMessageContaining("草稿已保留");
        var restored = resources.get(CanvasValueType.SHOT, shot, OWNER).data();
        assertThat(restored.hasNonNull("generatedVideoUrl")).isFalse();
        assertThat(restored.get("videoUrl").asText()).isEqualTo(MediaReference.of(base));
        assertThat(restored.at("/customData/videoPosterUrl").isMissingNode()).isTrue();
        verifyNoInteractions(context.getBean(GenerationSubmissionService.class));
    }
}
