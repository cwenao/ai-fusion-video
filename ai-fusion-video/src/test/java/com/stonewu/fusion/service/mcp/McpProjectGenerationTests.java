package com.stonewu.fusion.service.mcp;

import com.stonewu.fusion.service.supervision.DirectorAuditLog;
import com.stonewu.fusion.mapper.supervision.ChargeReservationMapper;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.service.generation.job.PaidDispatchService;
import com.stonewu.fusion.service.supervision.DispatchGuard;
import com.stonewu.fusion.service.supervision.ReshootPlanService;
import org.springframework.test.util.ReflectionTestUtils;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.controller.ai.vo.AiChatReqVO;
import com.stonewu.fusion.entity.ai.AgentRun;
import com.stonewu.fusion.mapper.project.McpProjectCredentialMapper;
import com.stonewu.fusion.repository.ai.AgentRunRepository;
import com.stonewu.fusion.repository.media.MediaResourceRepository.Row;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.repository.resource.AssetReadRepository;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.repository.resource.StoryboardReadRepository;
import com.stonewu.fusion.security.McpProjectSecurity;
import com.stonewu.fusion.service.ai.agentscope.AgentScopePipelineRunService;
import com.stonewu.fusion.service.ai.run.kernel.AgentKernelSnapshotPayload;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.canvas.run.mcp.CanvasMcpSchemas;
import com.stonewu.fusion.service.generation.ProjectGenerationScope;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.Grant;
import com.stonewu.fusion.service.media.MediaAccessPolicy;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.model.MediaFacts;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.ResourceQueryService;
import com.stonewu.fusion.service.resource.StoryboardResourceQueryService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourceCommandReceipt;
import com.stonewu.fusion.service.resource.model.ResourceHeader;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;
import com.stonewu.fusion.service.resource.model.ResourceSnapshot;
import com.stonewu.fusion.service.storyboard.VideoEditGuard;
import com.stonewu.fusion.service.storyboard.dto.ShotVideoChange;
import com.stonewu.fusion.service.storyboard.retake.RetakeOperation;
import com.stonewu.fusion.service.storyboard.retake.StoryboardRetakes;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.system.SystemConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class McpProjectGenerationTests {
    private static final long PROJECT = 11L;
    private static final long SCENE = 25L;
    private static final String VIDEO_ID = "3d1a27c5-440e-4b20-b024-99bfaf259ba2";
    private final ObjectMapper mapper = new ObjectMapper();
    private final CanvasJson json = new CanvasJson(mapper);
    private final CanvasActor actor = new CanvasActor(8L, 3L);
    private final Grant writer = new Grant("writer", PROJECT, actor, McpProjectCredentials.READ_WRITE);
    private final Grant reader = new Grant("reader", PROJECT, actor, McpProjectCredentials.READ);
    private final ResourceQueryService resources = mock(ResourceQueryService.class);
    private final StoryboardReadRepository boards = mock(StoryboardReadRepository.class);
    private final MediaResourceRepository mediaRows = mock(MediaResourceRepository.class);
    private final SystemConfigService settings = mock(SystemConfigService.class);
    private final AgentScopePipelineRunService pipelines = mock(AgentScopePipelineRunService.class);
    private final AgentRunRepository runs = mock(AgentRunRepository.class);
    private final StoryboardRetakes retakes = mock(StoryboardRetakes.class);
    private final StoryboardResourceQueryService queries = mock(StoryboardResourceQueryService.class);
    private final ResourceReadRepository rows = mock(ResourceReadRepository.class);
    private final ResourceCommandService commands = mock(ResourceCommandService.class);
    private final McpProjectEndpoint endpoint;

    McpProjectGenerationTests() {
        var schemas = new McpProjectToolSchemas(new CanvasMcpSchemas(), json);
        var credentials = new McpProjectCredentials(mock(McpProjectCredentialMapper.class), mock(CanvasAccessPolicy.class));
        var media = new McpProjectMedia(mediaRows, mock(MediaAccessPolicy.class), mock(MediaIntakeService.class),
                credentials, json, settings);
        var videos = new McpProjectVideos(resources, boards, media, queries, json, mock(VideoEditGuard.class));
        var idempotencyLedger = mock(IdempotencyLedgerService.class);
        var generation = new McpProjectGeneration(pipelines, runs, resources, videos, json,
                mock(TargetGovernanceService.class), mock(TargetLeaseService.class),
                idempotencyLedger, mock(BudgetObservabilityService.class));
        ReflectionTestUtils.setField(generation, "auditRows", mock(ChargeReservationMapper.class));
        ReflectionTestUtils.setField(generation, "dispatchGuard", mock(DispatchGuard.class));
        // 未冻结场景仍应继续执行归属、锁态和整批准入校验。
        ReflectionTestUtils.setField(generation, "reshoots", mock(ReshootPlanService.class));
        var paid = mock(PaidDispatchService.class);
        when(paid.assetModel(PROJECT, actor.userId(), 6L)).thenReturn(6L);
        var plan = ShotTierRoutingPlanEntity.builder().planVersion(1L).targetVersion(6)
                .purpose("FORMAL_PRINCIPAL_SHOOT").routingDigest("bound").build();
        when(paid.route(PROJECT, 31L)).thenReturn(new PaidDispatchService.Route(plan, AiModel.builder().id(42L).build()));
        ReflectionTestUtils.setField(generation, "paid", paid);
        var projects = new McpProjectResources(rows, boards, mock(AssetReadRepository.class), resources, schemas, media, json);
        var tools = new McpProjectTools(credentials, schemas, projects, media, generation,
                videos, retakes, commands, json, mock(McpProjectProduction.class));
        when(idempotencyLedger.executeIdempotent(any(), any(), any(), any(), any(), any()))
                .thenAnswer(call -> call.<Supplier<IdempotencyLedgerService.LedgerResult>>getArgument(5).get());
        endpoint = new McpProjectEndpoint(tools, schemas, mock(DirectorAuditLog.class));
    }

    @AfterEach
    void closeEndpoint() {
        endpoint.close();
    }

    @Test
    void exposesAllGenerationAndVideoLinkToolsAndDeniesReadOnlySubmissions() throws Exception {
        var tools = rpc(writer, "tools/list", Map.of()).path("tools");
        assertThat(tools.findValuesAsText("name")).contains("fusion_asset_image_generate",
                "fusion_asset_image_batch_generate", "fusion_storyboard_video_generate",
                "fusion_storyboard_video_batch_generate", "fusion_storyboard_video_get",
                "fusion_storyboard_video_batch_get", "fusion_generation_get");

        var args = Map.of("projectId", "11", "requestId", "images-1", "assetItemIds", List.of("42"), "imageModelId", "6");
        assertThat(call(reader, "fusion_asset_image_batch_generate", args).at("/error/code").asText())
                .isEqualTo("ACCESS_DENIED");
        var rejected = new HashMap<String, Object>(args);
        rejected.put("assetItemIds", List.of("42", "42"));
        assertThat(call(writer, "fusion_asset_image_batch_generate", rejected).at("/error/code").asText())
                .isEqualTo("INVALID_ARGUMENT");
        verifyNoInteractions(pipelines, runs);
    }

    @Test
    void retakeStatusAndPreviewShareProjectScopeAndNeverStartTheFullShotPipeline() throws Exception {
        var args = new HashMap<String, Object>(Map.of("projectId", "11", "sceneId", "25", "shotId", "31",
                "draftId", VIDEO_ID));
        when(retakes.execute(RetakeOperation.STATUS, json.object(args), actor))
                .thenReturn(json.object(Map.of("draftVersion", 3)));
        assertThat(call(reader, "fusion_storyboard_retake_status", args).at("/data/draftVersion").asInt()).isEqualTo(3);
        args.put("requestId", "cut-1");
        args.put("draftVersion", 3);
        args.put("edits", List.of(Map.of("candidateId", VIDEO_ID, "inFrame", 24,
                "target", Map.of("start", 48, "end", 101))));
        when(retakes.execute(RetakeOperation.PREVIEW, json.object(args), actor))
                .thenReturn(json.object(Map.of("previewId", VIDEO_ID)));
        assertThat(call(reader, "fusion_storyboard_retake_preview", args).at("/error/code").asText())
                .isEqualTo("ACCESS_DENIED");
        assertThat(call(writer, "fusion_storyboard_retake_preview", args).at("/data/previewId").asText())
                .isEqualTo(VIDEO_ID);
        verify(retakes).execute(RetakeOperation.PREVIEW, json.object(args), actor);
        verifyNoInteractions(pipelines, runs);
    }

    @Test
    void retakeConfirmationForwardsOnlyTheReviewedShortTakeAndOrderedReferences() throws Exception {
        var args = new HashMap<String, Object>();
        args.putAll(Map.of("projectId", "11", "sceneId", "25", "shotId", "31", "draftId", VIDEO_ID,
                "draftVersion", 3, "target", Map.of("start", 60, "end", 66), "modelId", "7"));
        args.putAll(Map.of("mode", "references", "guides", "both", "references", List.of(1, 0),
                "workflowVersionId", "39", "resolution", "1216x688", "ratio", "16:9", "seed", 123, "prompt", "仅食指蜷动"));
        var token = "a".repeat(64);
        when(retakes.execute(RetakeOperation.PLAN, json.object(args), actor))
                .thenReturn(json.object(Map.of("confirmation", token, "totalSeconds", 5)));
        var plan = call(reader, "fusion_storyboard_retake_plan", args);
        assertThat(plan.at("/data/totalSeconds").intValue()).isEqualTo(5);
        args.put("confirmation", plan.at("/data/confirmation").textValue());
        args.put("requestId", "six-frame-retake");
        when(retakes.execute(RetakeOperation.GENERATE, json.object(args), actor))
                .thenReturn(json.object(Map.of("draftVersion", 4)));
        assertThat(call(writer, "fusion_storyboard_retake_generate", args).at("/data/draftVersion").intValue())
                .isEqualTo(4);
        verifyNoInteractions(pipelines, runs);
    }

    @Test
    void retakeBatchRequiresCompleteSegmentsAndRejectsMixedSelectionFormsBeforeDispatch() throws Exception {
        var args = new HashMap<String, Object>(Map.of("projectId", "11", "sceneId", "25", "shotId", "31",
                "draftId", VIDEO_ID, "draftVersion", 3, "modelId", "7", "workflowVersionId", "39",
                "resolution", "1216x688", "ratio", "16:9"));
        var first = Map.of("target", Map.of("start", 60, "end", 66), "prompt", "探鼻息", "mode", "references",
                "guides", "both", "references", List.of(0), "seed", 125);
        var second = Map.of("target", Map.of("start", 264, "end", 336), "prompt", "蜷动食指", "mode", "references",
                "guides", "none", "references", List.of(1), "seed", 128);
        var tool = "fusion_storyboard_retake_plan";
        args.put("segments", List.of());
        assertThat(call(reader, tool, args).at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");
        args.put("segments", List.of(first, Map.of("prompt", "缺失选区")));
        assertThat(call(reader, tool, args).at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");
        args.put("segments", List.of(first, second));
        args.put("prompt", "歧义动作");
        assertThat(call(reader, tool, args).at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");
        verifyNoInteractions(retakes);
        args.remove("prompt");
        when(retakes.execute(RetakeOperation.PLAN, json.object(args), actor))
                .thenReturn(json.object(Map.of("totalSeconds", 10)));
        assertThat(call(reader, tool, args).at("/data/totalSeconds").asInt()).isEqualTo(10);
        args.put("requestId", "two-actions");
        args.put("confirmation", "a".repeat(64));
        String generate = "fusion_storyboard_retake_generate";
        assertThat(call(reader, generate, args).at("/error/code").asText()).isEqualTo("ACCESS_DENIED");
        when(retakes.execute(RetakeOperation.GENERATE, json.object(args), actor))
                .thenReturn(json.object(Map.of("draftVersion", 4)));
        assertThat(call(writer, generate, args).at("/data/draftVersion").intValue()).isEqualTo(4);
        verifyNoInteractions(pipelines, runs);
    }

    @Test
    void sendsOnlySelectedAssetItemsToTheImagePipelineAndReplaysTheSameRun() throws Exception {
        resource(ASSET_ITEM, 41L, PROJECT, Map.of("assetId", 17L));
        resource(ASSET_ITEM, 42L, PROJECT, Map.of("assetId", 18L));
        stubAdmission();
        var args = Map.of("projectId", "11", "requestId", "images-1", "assetItemIds", List.of("42", "41"),
                "imageModelId", "6", "orchestrationModelId", "7", "aspectRatio", "4:3", "resolution", "2K");
        String tool = "fusion_asset_image_batch_generate";
        var result = call(writer, tool, args);
        assertThat(result.path("requestId").asText()).isEqualTo("images-1");
        assertThat(result.at("/data/targetIds")).extracting(JsonNode::asText).containsExactly("42", "41");
        String runId = result.at("/data/runId").asText();
        assertThat(runId).matches(ProjectGenerationScope.RUN_ID_PATTERN);
        assertThat(call(writer, tool, args)).isEqualTo(result);
        var changed = new HashMap<String, Object>(args);
        changed.put("imageModelId", "8");
        assertThat(call(writer, tool, changed).at("/error/code").asText()).isEqualTo("REQUEST_CONFLICT");
        assertThat(call(writer, "fusion_generation_get", Map.of("projectId", "11", "runId", runId))
                .path("data")).isEqualTo(result.path("data"));
        assertThat(call(reader, "fusion_generation_get", Map.of("projectId", "11", "runId", runId))
                .at("/error/code").asText()).isEqualTo("ACCESS_DENIED");
        var otherTeam = new Grant("other", PROJECT, new CanvasActor(actor.userId(), 9L), McpProjectCredentials.READ);
        assertThat(call(otherTeam, "fusion_generation_get", Map.of("projectId", "11", "runId", runId))
                .at("/error/code").asText()).isEqualTo("ACCESS_DENIED");

        var request = ArgumentCaptor.forClass(AiChatReqVO.class);
        verify(pipelines).startProjectGeneration(request.capture(), eq(actor), eq(runId), any());
        assertThat(request.getValue().getAgentType()).isEqualTo("asset_image_gen");
        assertThat(request.getValue().getModelId()).isEqualTo(7L);
        assertThat(request.getValue().getContext()).containsEntry("selectedAssetIds", List.of(18L, 17L))
                .containsEntry("selectedAssetItemIds", List.of(42L, 41L)).containsEntry("assetImageModelId", 6L)
                .containsEntry("assetImageAspectRatio", "4:3").containsEntry("assetImageResolution", "2K");
    }

    @Test
    void validatesTheWholeSceneSelectionBeforeStartingAVideoPipeline() throws Exception {
        resource(STORYBOARD_SCENE, SCENE, PROJECT, Map.of("storyboardId", 13L));
        resource(SHOT, 31L, PROJECT, Map.of("storyboardSceneId", SCENE));
        resource(SHOT, 32L, PROJECT, Map.of("storyboardSceneId", 26L));
        var batch = Map.of("projectId", "11", "requestId", "videos-1", "sceneId", "25", "shotIds", List.of("31", "32"));
        assertThat(call(writer, "fusion_storyboard_video_batch_generate", batch).at("/error/code").asText())
                .isEqualTo("RESOURCE_NOT_FOUND");
        verifyNoInteractions(pipelines);

        stubAdmission();
        var single = Map.of("projectId", "11", "requestId", "videos-2", "sceneId", "25", "shotId", "31",
                "regenerate", true, "reviewModelId", "9");
        var admitted = call(writer, "fusion_storyboard_video_generate", single);
        assertThat(admitted.at("/data/sceneId").asText()).isEqualTo("25");
        // 已有实际运行记录时也不能向其他凭证泄露该视频任务是否已被调度。
        var query = Map.of("projectId", "11", "runId", admitted.at("/data/runId").asText());
        assertThat(call(reader, "fusion_generation_get", query).at("/error/code").asText())
                .isEqualTo("RESOURCE_NOT_FOUND");
        var request = ArgumentCaptor.forClass(AiChatReqVO.class);
        var scope = ArgumentCaptor.forClass(ProjectGenerationScope.class);
        verify(pipelines).startProjectGeneration(request.capture(), eq(actor), anyString(), scope.capture());
        assertThat(request.getValue().getAgentType()).isEqualTo("storyboard_video_gen");
        assertThat(request.getValue().getGenerationReviewModelId()).isEqualTo(9L);
        assertThat(request.getValue().getContext()).containsEntry("selectedStoryboardItemIds", List.of(31L))
                .containsEntry("storyboardId", 13L).containsEntry("storyboardSceneId", SCENE).containsEntry("promptOnly", false);
        assertThat(scope.getValue().regenerate()).isTrue();
    }

    @Test
    void returnsTheCurrentManagedVideoAndKeepsMissingVideosInBatchOrder() throws Exception {
        resource(STORYBOARD_SCENE, SCENE, PROJECT, Map.of("storyboardId", 13L));
        resource(SHOT, 31L, PROJECT, Map.of("storyboardSceneId", SCENE, "generatedVideoUrl", "media://" + VIDEO_ID,
                "videoUrl", "https://example.com/previous.mp4"));
        resource(SHOT, 32L, PROJECT, Map.of("storyboardSceneId", SCENE));
        resource(SHOT, 33L, PROJECT, Map.of("storyboardSceneId", SCENE, "videoUrl", "source.mp4"));
        when(settings.resolvePublicUrl("source.mp4")).thenReturn("https://example.com/source.mp4");
        var content = new MediaFacts(MediaKind.VIDEO, "video/mp4", 100L, "hash", 32, 32, 1000L, false);
        var media = new MediaResource(VIDEO_ID, PROJECT, 2, 3L, 8L, "片段.mp4", content, "READY", 1, null, null, null);
        when(mediaRows.get(VIDEO_ID, false)).thenReturn(new Row(media, "request", "blob", 1L, null, 3L));

        var batch = call(reader, "fusion_storyboard_video_batch_get",
                Map.of("projectId", "11", "sceneId", "25", "shotIds", List.of("32", "31", "33"))).at("/data/items");
        assertThat(batch.findValuesAsText("shotId")).containsExactly("32", "31", "33");
        assertThat(batch.findValuesAsText("state")).containsExactly("not_generated", "ready", "ready");
        assertThat(batch.at("/0/videoUrl").isNull()).isTrue();
        assertThat(batch.at("/1/slot").asText()).isEqualTo("generatedVideo");
        assertThat(batch.at("/1/videoUrl").asText()).isEqualTo("/api/mcp/projects/11/media/" + VIDEO_ID + "/content");
        assertThat(batch.at("/1/requiresAuthorization").asBoolean()).isTrue();
        assertThat(batch.at("/2/videoUrl").asText()).isEqualTo("https://example.com/source.mp4");

        when(boards.pageChildren(SHOT, STORYBOARD_SCENE, SCENE, 2, 1))
                .thenReturn(new Page<Long>(2, 1, 3).setRecords(List.of(32L)));
        var page = call(reader, "fusion_storyboard_video_batch_get",
                Map.of("projectId", "11", "sceneId", "25", "page", 2, "pageSize", 1)).path("data");
        assertThat(page.path("hasMore").asBoolean()).isTrue();
        assertThat(page.path("items").findValuesAsText("shotId")).containsExactly("32");
        var single = call(reader, "fusion_storyboard_video_get", Map.of("projectId", "11", "sceneId", "25", "shotId", "31"));
        assertThat(single.path("data")).isEqualTo(batch.get(1));
        when(mediaRows.get(VIDEO_ID, false)).thenReturn(new Row(new MediaResource(VIDEO_ID, 99L, 2, 3L, 8L, "片段.mp4",
                content, "READY", 1, null, null, null), "request", "blob", 1L, null, 3L));
        var unavailable = call(reader, "fusion_storyboard_video_get",
                Map.of("projectId", "11", "sceneId", "25", "shotId", "31")).path("data");
        assertThat(unavailable.path("state").asText()).isEqualTo("unavailable");
        assertThat(unavailable.path("videoUrl").isNull()).isTrue();
    }

    @Test
    void reviewPatchRequiresWriteAccessAndReturnsTheNewShotState() throws Exception {
        var update = "fusion_storyboard_update";
        var fields = Map.of("videoReviewStatus", "APPROVED", "videoLocked", true);
        var args = new HashMap<String, Object>(Map.of("projectId", "11", "kind", "shot", "id", "31",
                "requestId", "approval-1", "expectedVersion", 6, "patch", fields));
        assertThat(call(reader, update, args).at("/error/code").asText()).isEqualTo("ACCESS_DENIED");
        args.put("patch", Map.of("videoReviewStatus", "DONE"));
        assertThat(call(writer, update, args).at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");
        args.put("patch", Map.of("videoLocked", "true"));
        assertThat(call(writer, update, args).at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");
        verifyNoInteractions(commands);

        args.put("patch", fields);
        when(rows.find(SHOT, 31L, false, false)).thenReturn(Optional.of(new ResourceHeader(SHOT, 31, PROJECT, 6, false)));
        var saved = json.object(fields).put("id", 31).put("version", 7).put("storyboardSceneId", SCENE);
        when(commands.execute(any(ResourcePatchCommand.class), eq(ResourceCommandContext.user(actor, null))))
                .thenReturn(new ResourceCommandReceipt("cmd", "approval-1", saved, List.of()));
        var result = call(writer, update, args).at("/data/resource");
        assertThat(result.path("version").intValue()).isEqualTo(7);
        assertThat(result.at("/fields/videoLocked").booleanValue()).isTrue();
        assertThat(result.at("/fields/videoReviewStatus").asText()).isEqualTo("APPROVED");
        var command = ArgumentCaptor.forClass(ResourcePatchCommand.class);
        verify(commands).execute(command.capture(), any());
        assertThat(command.getValue().expectedVersion()).isEqualTo(6);
        assertThat(command.getValue().patch()).isEqualTo(json.object(fields));
    }

    @Test
    void exposesReadOnlyVideoHistoryAndBlocksRegenerationOfLockedShotsBeforeAdmission() throws Exception {
        resource(STORYBOARD_SCENE, SCENE, PROJECT, Map.of("storyboardId", 13L));
        resource(SHOT, 31L, PROJECT, Map.of("storyboardSceneId", SCENE, "videoLocked", true,
                "videoReviewStatus", "APPROVED", "version", 6, "generatedVideoUrl", "media://" + VIDEO_ID));
        when(queries.videoHistory(31L, actor)).thenReturn(List.of(new ShotVideoChange(6, "8", "mcp",
                "2026-12-16T01:00:00Z", "IN_REVIEW", "APPROVED", false, true, false, null)));
        var args = Map.of("projectId", "11", "sceneId", "25", "shotId", "31");
        var data = call(reader, "fusion_storyboard_video_history", args).path("data");
        assertThat(data.path("version").asInt()).isEqualTo(6);
        assertThat(data.path("videoLocked").booleanValue()).isTrue();
        assertThat(data.path("videoReviewStatus").textValue()).isEqualTo("APPROVED");
        assertThat(data.at("/videoHistory/0/previousReviewStatus").textValue()).isEqualTo("IN_REVIEW");
        assertThat(data.toString()).doesNotContain(VIDEO_ID);
        var start = new HashMap<String, Object>(args);
        start.put("requestId", "locked-regeneration");
        start.put("regenerate", true);
        assertThat(call(writer, "fusion_storyboard_video_generate", start).at("/error/code").asText())
                .isEqualTo("VIDEO_LOCKED");
        verifyNoInteractions(pipelines);
    }

    private void stubAdmission() {
        var accepted = new HashMap<String, AgentRun>();
        when(runs.findRun(anyString())).thenAnswer(call -> accepted.get(call.getArgument(0)));
        when(pipelines.startProjectGeneration(any(), eq(actor), anyString(), any())).thenAnswer(call -> {
            String runId = call.getArgument(2);
            ProjectGenerationScope scope = call.getArgument(3);
            var snapshot = new AgentKernelSnapshotPayload(2, scope.pipeline().root(), "name", "description",
                    "prompt", Map.of(ProjectGenerationScope.VARIABLE, json.write(scope)), 3, "config", 1, "test", "test",
                    mapper.createObjectNode(), List.of(), "test");
            var run = AgentRun.builder().runId(runId).projectId(PROJECT).userId(actor.userId()).actorTeamId(actor.teamId())
                    .agentDefinitionSnapshotJson(json.write(snapshot)).status("RUNNING")
                    .deadlineAt(LocalDateTime.of(2026, 12, 9, 8, 0)).build();
            return Mono.fromRunnable(() -> accepted.put(runId, run));
        });
    }

    private void resource(CanvasValueType type, long id, long projectId, Map<String, Object> fields) {
        var data = json.object(fields).put("id", id);
        when(resources.get(type, id, actor)).thenReturn(new ResourceSnapshot(
                new ResourceHeader(type, id, projectId, 1, false), data));
    }

    private JsonNode call(Grant grant, String tool, Map<String, ?> args) throws Exception {
        return rpc(grant, "tools/call", Map.of("name", tool, "arguments", args)).path("structuredContent");
    }

    private JsonNode rpc(Grant grant, String method, Map<String, Object> params) throws Exception {
        var request = new MockHttpServletRequest("POST", McpProjectSecurity.ENDPOINT);
        request.setAttribute(McpProjectSecurity.class.getName() + ".grant", grant);
        request.addHeader("Accept", "application/json, text/event-stream");
        request.setContentType("application/json; charset=UTF-8");
        request.setContent(mapper.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params)));
        var response = new MockHttpServletResponse();
        endpoint.protocol(request, response);
        assertThat(response.getStatus()).isEqualTo(200);
        var body = mapper.readTree(response.getContentAsByteArray());
        assertThat(body.has("result")).withFailMessage(body.toString()).isTrue();
        return body.path("result");
    }
}
