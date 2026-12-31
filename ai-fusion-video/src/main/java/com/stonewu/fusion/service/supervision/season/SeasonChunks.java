package com.stonewu.fusion.service.supervision.season;

import com.stonewu.fusion.service.supervision.RenderTracks;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonEpisodeDagNodeEntity;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonEpisodeDagNodeMapper;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import com.stonewu.fusion.service.supervision.phase3b.Phase3bOwnershipHelper;
import com.stonewu.fusion.service.supervision.season.SeasonProvider.Action;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.*;
import java.util.function.BooleanSupplier;

import static com.stonewu.fusion.service.supervision.phase3b.SeasonBatchDagAndCircuitBreakerService.*;
import static com.stonewu.fusion.service.supervision.season.SeasonShotPlans.STATIC;
import static com.stonewu.fusion.service.supervision.season.SeasonProvider.Action.*;

@Slf4j
@Component
@RequiredArgsConstructor
public class SeasonChunks {
    private final Phase3bOwnershipHelper ownership;
    private final SeasonEpisodeDagNodeMapper nodes;
    private final ObjectProvider<SeasonProvider> providers;
    private final SeasonMedia media;
    private final SeasonShotPlans shotPlans;
    private final SeasonQueue queue;
    private final AssetItemMapper assetItems;
    private final SeasonRenders renders;
    private final CanvasJson json;

    public record Result(ObjectNode progress, boolean complete, String error, boolean retryable, String shotId) {
    }

    private List<StoryboardItem> shots(SeasonEpisodeDagNodeEntity node) {
        if (node.getEpisodeNumber() != 0) {
            return ownership.findProjectStoryboardItemsByEpisode(node.getProjectId(), node.getEpisodeId());
        }
        return ownership.findProjectStoryboardEpisodes(node.getProjectId()).stream().flatMap(ep ->
                ownership.findProjectStoryboardItemsByEpisode(node.getProjectId(), ep.getId()).stream()).limit(5).toList();
    }

    private JsonNode upstream(SeasonEpisodeDagNodeEntity node, ObjectNode progress) {
        if (STAGE_BIBLE_LOCK.equals(node.getStageCode())) {
            return json.object(Map.of());
        }
        long prior = json.read(node.getDependsOnNodeIdsJson(), JsonNode.class).required(0).asLong();
        var source = nodes.selectById(prior);
        if (!source.getBatchId().equals(node.getBatchId()) || !"SUCCEEDED".equals(source.getStatus())) {
            throw SupervisionException.invalid("请先完成上游节点");
        }
        var result = json.read(source.getProgressJson(), JsonNode.class);
        if (STAGE_VIDEO_GENERATION.equals(node.getStageCode())) {
            if (progress.has("epoch") && progress.get("epoch").longValue() != node.getClaimedRunEpoch()) {
                throw SupervisionException.invalid("运行代次已变化，请重新合审");
            }
            progress.put("animaticDecision", result.required("animaticDecision").longValue());
            progress.put("epoch", node.getClaimedRunEpoch());
        }
        return result.required("artifacts");
    }

    public Result execute(SeasonQueue.Claim claim, BooleanSupplier active) {
        MediaIoBoundary.requireOutsideTransaction();
        var node = claim.node();
        ObjectNode progress = node.getProgressJson() == null ? json.object(Map.of("offset", 0, "artifacts", Map.of()))
                : json.read(node.getProgressJson(), ObjectNode.class);
        String id = "";
        try {
            var items = shots(node);
            var previous = upstream(node, progress);
            var block = new Block(claim, active, progress);
            int offset = progress.required("offset").asInt();
            int end = Math.min(offset + 20, items.size());
            if (end < offset || items.isEmpty() || node.getEpisodeNumber() == 0 && end != 5) {
                throw SupervisionException.invalid("请检查分镜数量");
            }
            boolean prepare = STAGE_BIBLE_LOCK.equals(node.getStageCode()) || STAGE_SCRIPT_STORYBOARD.equals(node.getStageCode());
            var inputs = prepare ? shotPlans.load(block.project, items.subList(offset, end)) : Map.<Long, SeasonShotPlans.Input>of();
            for (int i = offset; i < end; i++) {
                var shot = items.get(i);
                id = shot.getId().toString();
                var output = block.process(shot, previous.path(id), inputs.get(shot.getId()));
                progress.withObject("/artifacts").set(id, output);
                progress.put("offset", i + 1);
                progress.remove("jobs");
                progress.remove("formalVoice");
                if (STAGE_VIDEO_GENERATION.equals(node.getStageCode())) {
                    queue.checkpoint(claim, progress);
                }
            }
            if (end == items.size() && STAGE_ANIMATIC_GATE.equals(node.getStageCode())) {
                if (!PrincipalScope.runWith(block.context.principal(), null, () -> renders.ready(block.project,
                        node.getEpisodeId(), block.actor, items, progress))) {
                    progress.put("pending", "EPISODE_RENDER");
                    throw new Pending();
                }
                progress.remove("pending");
                var review = progress.withObject("/review");
                review.put("audioHash", block.verify(review.required("audio").asText(), MediaKind.AUDIO, true));
                review.put("animaticHash", block.verify(review.required("animatic").asText(), MediaKind.VIDEO, true));
            }
            return new Result(progress, end == items.size(), null, false, id);
        } catch (Pending pending) {
            return new Result(progress, false, null, false, id);
        } catch (SupervisionException e) {
            log.warn("季计划节点 {} 业务拒绝 {} 缺失门禁 {}", node.getId(), e.getErrorCode(), e.getDetails().get("missingGates"));
            return new Result(progress, false, e.getErrorCode(),
                    Set.of("TEMPORARILY_UNAVAILABLE", "RETRYABLE_CONFLICT", "REQUEST_IN_PROGRESS").contains(e.getErrorCode()), id);
        } catch (BusinessException e) {
            log.warn("季计划节点 {} 动作拒绝 {}", node.getId(), e.getClass().getSimpleName());
            return new Result(progress, false, "ACTION_REJECTED", false, id);
        } catch (IOException | RuntimeException e) {
            log.warn("季计划节点 {} 镜头 {} 未完成，类型 {}", node.getId(), id, e.getClass().getSimpleName());
            return new Result(progress, false, "ARTIFACT_OR_PROVIDER_FAILURE", true, id);
        }
    }

    // 暂存未完成的供应商任务并释放执行槽位。下一次领活按原业务键回读。
    private static final class Pending extends RuntimeException {
    }

    private final class Block {
        private final SeasonQueue.Claim claim;
        private final SeasonIntent.Context context;
        private final long project;
        private final CanvasActor actor;
        private final BooleanSupplier active;
        private final Map<String, String> verified = new HashMap<>();

        private final ObjectNode progress;

        Block(SeasonQueue.Claim claim, BooleanSupplier active, ObjectNode progress) {
            this.progress = progress;
            this.claim = claim;
            this.active = active;
            context = json.read(claim.batch().getIntentJson(), SeasonIntent.Context.class);
            project = claim.batch().getProjectId();
            actor = new CanvasActor(context.principal().userId(), context.principal().teamId());
        }

        private String verify(String id, MediaKind kind, boolean audio) throws IOException {
            String key = kind + ":" + id + ":" + audio;
            if (!verified.containsKey(key)) {
                verified.put(key, media.verify(project, actor, id, kind, audio));
            }
            return verified.get(key);
        }

        private ObjectNode perform(Action action, ObjectNode args) {
            if (!active.getAsBoolean()) {
                throw SupervisionException.invalid("节点租约已失效");
            }
            if (action != GENERATION_GET) {
                args.put("requestId", json.hash(List.of(claim.batch().getId(), claim.node().getClaimedRunEpoch(),
                        action, args)));
            }
            return providers.getObject().perform(project, context.principal(), action, args);
        }

        private String generate(StoryboardItem shot, Action action, ObjectNode args) throws IOException {
            args.put("productionRunId", claim.batch().getProductionRunId().toString())
                    .put("runEpoch", claim.node().getClaimedRunEpoch()).put("shotId", shot.getId().toString());
            if (action != STORYBOARD_VIDEO_GENERATE) {
                args.put("expectedVersion", shot.getVersion());
            }
            String identity = json.hash(List.of(action, args));
            var jobs = progress.withObject("/jobs");
            String key = action == STORYBOARD_VIDEO_GENERATE ? "runId" : "jobId";
            if (!jobs.has(identity)) {
                if (STAGE_BIBLE_LOCK.equals(claim.node().getStageCode())
                        || STAGE_SCRIPT_STORYBOARD.equals(claim.node().getStageCode())) {
                    queue.requireCurrentEpisode(project, shot.getStoryboardEpisodeId(), context);
                }
                jobs.put(identity, perform(action, args).required(key).asText());
            }
            var query = json.object(Map.of(key, jobs.get(identity).textValue()));
            if (action == STORYBOARD_VIDEO_GENERATE) {
                query.put("productionRunId", claim.batch().getProductionRunId())
                        .put("runEpoch", claim.node().getClaimedRunEpoch()).put("shotId", shot.getId());
            }
            var receipt = perform(GENERATION_GET, query);
            if (!receipt.required("terminal").asBoolean()) {
                progress.put("pending", identity);
                throw new Pending();
            }
            if (identity.equals(progress.path("pending").asText())) {
                progress.remove("pending");
            }
            if (!Set.of("SUCCEEDED", "COMPLETED").contains(receipt.path("status").asText())
                    || !receipt.path("mediaResourceIds").path(0).isTextual()) {
                log.warn("镜头 {} 生成状态 {} 错误码 {} 产物数 {}", shot.getId(), receipt.path("status").asText(),
                        receipt.path("errorCode").asText(), receipt.path("mediaResourceIds").size());
                throw SupervisionException.invalid("生成任务未产生可用媒体");
            }
            return receipt.get("mediaResourceIds").get(0).textValue();
        }

        private String frame(StoryboardItem shot, String type, String bound) throws IOException {
            if (bound != null) {
                return bound;
            }
            return generate(shot, STORYBOARD_FRAME_GENERATE, json.object(Map.of("frameType", type,
                    "imageModelId", context.modelIds().get("IMAGE").toString(), "purpose", "ANIMATIC_GUIDE_FRAME")));
        }

        private ObjectNode process(StoryboardItem shot, JsonNode prior, SeasonShotPlans.Input input) throws IOException {
            var id = shot.getId().toString();
            var episode = shot.getStoryboardEpisodeId().toString();
            var request = json.object(Map.of("shotId", id));
            var stage = claim.node().getStageCode();
            boolean spoken = shot.getDialogue() != null && !shot.getDialogue().isBlank();
            if (STATIC.equals(prior.path("generationMode").asText())) {
                RenderTracks.requireCloud(shot);
            }
            if (input != null) {
                input.requireReady(shot);
                if (!prior.isMissingNode()) {
                    return json.object(prior);
                }
                boolean local = input.local();
                if (context.localShots().contains(shot.getId()) && !local) {
                    throw new SupervisionException(409, "PLAN_STALE", "静态运镜路由已变更，请重新预检", Map.of());
                }
                var refs = request.deepCopy();
                if (shot.getPropIds() != null && !shot.getPropIds().isBlank()) {
                    var props = refs.putArray("propAssetIds");
                    for (var value : json.read(shot.getPropIds(), JsonNode.class)) {
                        var item = assetItems.selectById(value.asLong());
                        if (item == null) {
                            throw SupervisionException.notFound("请检查镜头的道具绑定");
                        }
                        props.add(item.getAssetId().toString());
                    }
                }
                var pack = perform(VIEW_AWARE_REF_PACK_COMPILE, refs);
                if (!pack.at("/refPack/readinessPassed").asBoolean()) {
                    throw SupervisionException.invalid("请补齐定妆与机位参考");
                }
                String first = frame(shot, "first", input.first());
                // 单帧预演的两个端点共用首图，不创建独立尾帧任务。
                String last = local ? first : frame(shot, "last", input.last());
                var proof = json.object(Map.of("first", first, "last", last, "referenceDigest", json.hash(pack),
                        "firstHash", verify(first, MediaKind.IMAGE, false), "lastHash", verify(last, MediaKind.IMAGE, false)));
                proof.put("inputVersion", shot.getVersion()).put("inputVideo", shot.getGeneratedVideoUrl())
                        .put("inputPrompt", shot.getVideoPrompt());
                if (spoken) {
                    var voice = generate(shot, DIALOGUE_TTS_SUBMIT, json.object(Map.of("purpose", "TABLE_READ_VOICE_SAMPLE",
                            "audioModelId", context.modelIds().get("TTS").toString())));
                    proof.put("voice", voice).put("voiceHash", verify(voice, MediaKind.AUDIO, true));
                    perform(VOCAL_ACTING_SCORE_UPSERT, request.deepCopy().put("episodeId", episode)
                            .put("dialogueText", shot.getDialogue()).put("emotionTag", "NEUTRAL").put("sourceAudioMediaId", voice));
                    if (!perform(VOCAL_PROSODY_EMOTION_GATE, request.deepCopy().put("episodeId", episode))
                            .at("/report/gatePassed").asBoolean()) {
                        throw SupervisionException.invalid("对白声演未通过");
                    }
                    perform(PERFORMANCE_DIALOGUE_ROUTE, request.deepCopy().put("deliveryMode", local || RenderTracks.voiceOver(shot)
                            ? "OFF_SCREEN_VO" : "ON_SCREEN_LIPSYNC")
                            .put("dialogueText", shot.getDialogue()));
                }
                var prompt = request.deepCopy().put("episodeId", episode)
                        .put("sceneId", shot.getStoryboardSceneId().toString()).put("syncToStoryboard", false);
                var slots = prompt.putObject("slots");
                String initial = shot.getFirstFramePrompt();
                if (input.first() != null && (initial == null || initial.isBlank())) {
                    initial = "起始构图、主体外观与位置以绑定首帧为准";
                }
                String end = shot.getLastFramePrompt();
                if (local) {
                    end = "沿首帧静态运镜，保持主体和场景连续";
                } else if (input.last() != null && (end == null || end.isBlank())) {
                    end = "结束构图、主体位置与姿态以绑定尾帧为准";
                }
                slots.put("initialFrameState", initial);
                slots.put("subjectVariantAnchors", initial);
                slots.put("endFrameHandoffState", end);
                var references = prompt.putArray("extraReferenceMediaIds").add(first);
                if (!first.equals(last)) {
                    references.add(last);
                }
                var fields = json.object(shot);
                for (var slot : Map.of("atomicActionArc", "content", "cameraMovement", "cameraMovement",
                        "sceneLightingAnchor", "sceneExpectation", "framingAndAxis", "cameraAngle",
                        "styleAndNegativeGuards", "videoPrompt").entrySet()) {
                    var value = fields.path(slot.getValue());
                    if (value.isTextual()) {
                        slots.put(slot.getKey(), value.asText());
                    }
                }
                if (!perform(VIDEO_PROMPT_COMPILE, prompt).at("/spec/gatePassed").asBoolean()) {
                    throw SupervisionException.invalid("请补齐视频提示词");
                }
                var route = request.deepCopy().put("episodeId", episode).put("hasDialogue", spoken).put("firstFrameMediaId", first);
                if (local) {
                    route.put("explicitTier", input.tier()).put("preferZeroGpu25d", true);
                } else {
                    route.put("lastFrameMediaId", last);
                }
                var plan = perform(SHOT_TIER_CLASSIFY_AND_ROUTE, route).required("plan");
                if (local && !STATIC.equals(plan.required("selectedGenerationMode").asText())) {
                    throw new SupervisionException(409, "PLAN_STALE", "静态运镜路由已变更，请重新预检", Map.of());
                }
                proof.put("generationMode", plan.required("selectedGenerationMode").asText())
                        .put("planVersion", plan.required("planVersion").asLong())
                        .put("shotTier", plan.required("shotTier").asText());
                return proof;
            }
            var proof = json.object(prior);
            if (STAGE_ANIMATIC_GATE.equals(stage)) {
                String clip = media.preview(project, actor, prior.required("first").asText(), prior.required("last").asText(),
                        prior.path("voice").asText(null), shot.getDuration().doubleValue());
                return proof.put("preview", clip).put("previewHash", verify(clip, MediaKind.VIDEO, true));
            }
            if (STAGE_VIDEO_GENERATION.equals(stage)) {
                if (spoken) {
                    if (!progress.has("formalVoice")) {
                        progress.put("formalVoice", generate(shot, DIALOGUE_TTS_SUBMIT, json.object(Map.of(
                                "purpose", "FORMAL_PRINCIPAL_SHOOT", "audioModelId", context.modelIds().get("TTS").toString()))));
                    }
                    var voice = progress.required("formalVoice").asText();
                    proof.put("formalVoice", voice).put("formalVoiceHash", verify(voice, MediaKind.AUDIO, true));
                }
                String video;
                if (STATIC.equals(prior.required("generationMode").asText())) {
                    if (!"B_TRANSITION".equals(prior.required("shotTier").asText())) {
                        throw SupervisionException.invalid("请核对静态运镜分档");
                    }
                    if (spoken) {
                        request.put("dialogueAudioMediaId", proof.required("formalVoice").asText());
                    }
                    video = perform(SHOT_B_TIER_25D_RENDER, request.put("stillImageMediaId", prior.required("first").asText())
                            .put("durationSec", shot.getDuration().doubleValue()).put("motionPreset", "SLOW_PUSH_IN")
                            .put("writeBackToShot", true)).required("renderedMediaId").asText();
                } else {
                    video = generate(shot, STORYBOARD_VIDEO_GENERATE, json.object(Map.of("sceneId",
                            shot.getStoryboardSceneId().toString(), "orchestrationModelId", context.modelIds().get("CHAT").toString())));
                }
                var saved = ownership.findOwnedShot(project, shot.getId());
                proof.put("outputVersion", saved.getVersion()).put("outputPromptHash", json.hash(saved.getVideoPrompt()));
                proof.put("renderTrackType", STATIC.equals(prior.path("generationMode").asText())
                        ? RenderTracks.LOCAL : RenderTracks.CLOUD);
                return proof.put("video", video).put("videoHash", verify(video, MediaKind.VIDEO, spoken));
            }
            var video = prior.required("video").asText();
            if (!verify(video, MediaKind.VIDEO, spoken).equals(prior.required("videoHash").asText())) {
                throw new IOException("交付媒体已变化");
            }
            if (spoken && !RenderTracks.voiceOver(shot) && !RenderTracks.LOCAL.equals(prior.path("renderTrackType").asText())
                    && !perform(PERFORMANCE_LIPSYNC_VERIFY, request.put("dialogueAudioMediaId",
                    prior.required("formalVoice").asText()).put("lipsyncVideoMediaId", video)).at("/dialogueTrack/gatePassed").asBoolean()) {
                throw new SupervisionException(409, "LIPSYNC_FAILED", "口型核验未通过", Map.of());
            }
            var target = json.object(Map.of("targetKind", "shot", "targetId", id, "mediaResourceId", video));
            if (!perform(MEDIA_PRECHECK_RUN, target.deepCopy().put("expectAudio", spoken)).path("passed").asBoolean()) {
                throw new SupervisionException(409, "PRECHECK_FAILED", "媒体预检未通过", Map.of());
            }
            var review = perform(VLM_CRITIC_EVALUATE, target);
            if ("SOFT_YELLOW_AESTHETIC".equals(review.at("/signalMetrics/deliveryQuality").asText())) {
                proof.put("advisory", "SOFT_YELLOW_AESTHETIC");
            }
            if (!"PASS".equals(review.path("verdict").asText())) {
                throw new SupervisionException(409, "VLM_REVIEW_FAILED", "镜头质检未通过", Map.of());
            }
            return proof;
        }
    }
}
