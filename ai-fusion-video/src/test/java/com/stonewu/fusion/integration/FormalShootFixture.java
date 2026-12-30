package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.mapper.supervision.phase4b.WorldStateSnapshotMapper;
import com.stonewu.fusion.entity.supervision.phase4b.WorldStateSnapshotEntity;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
import com.stonewu.fusion.mapper.supervision.phase4a.VocalActingScoreMapper;
import com.stonewu.fusion.entity.supervision.phase4a.VocalActingScoreEntity;
import com.stonewu.fusion.mapper.supervision.phase4a.VisualAnchorMatrixMapper;
import com.stonewu.fusion.entity.supervision.phase4a.VisualAnchorMatrixEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineManifestEntity;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.mapper.supervision.phase4a.ShotReferencePackMapper;
import com.stonewu.fusion.service.supervision.ShotExecutionCompiler;
import com.stonewu.fusion.entity.supervision.phase4a.ShotReferencePackEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.PromptShotSpecMapper;
import com.stonewu.fusion.entity.supervision.phase2a.PromptShotSpecEntity;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeEpisodeContractMapper;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeEpisodeContractEntity;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeBeatNodeMapper;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeBeatNodeEntity;
import com.stonewu.fusion.service.supervision.phase3a.NarrativeBeatEpistemicService;
import com.stonewu.fusion.mapper.supervision.ModelDefaultPolicyMapper;
import com.stonewu.fusion.entity.supervision.ModelDefaultPolicy;
import com.stonewu.fusion.mapper.supervision.phase3b.ModelCapabilityProfileMapper;
import com.stonewu.fusion.entity.supervision.phase3b.ModelCapabilityProfileEntity;
import com.stonewu.fusion.service.supervision.FormalAdmissionService;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.stonewu.fusion.mapper.ai.AiModelMapper;
import com.stonewu.fusion.entity.ai.AiModel;
import java.nio.file.Files;
import java.math.BigDecimal;
import java.util.Map;
import com.stonewu.fusion.service.media.MediaReference;
import java.util.List;
import org.springframework.context.ApplicationContext;

/** 用真实托管素材、审批服务与当前镜头快照构造开拍授权，保留原有供应商协议断言。 */
final class FormalShootFixture {
    private final ApplicationContext context;
    private final CanvasJson json;
    private String approvedPicture;

    FormalShootFixture withPicture(String reference) {
        approvedPicture = MediaReference.id(reference);
        return this;
    }

    FormalShootFixture(ApplicationContext context) {
        this.context = context;
        this.json = context.getBean(CanvasJson.class);
    }

    void prompt(long project, StoryboardItem shot) {
        context.getBean(PromptShotSpecMapper.class).insert(PromptShotSpecEntity.builder()
                .projectId(project).episodeId(shot.getStoryboardEpisodeId()).sceneId(shot.getStoryboardSceneId())
                .shotId(shot.getId()).targetVersion(shot.getVersion()).targetDurationSec(BigDecimal.valueOf(4))
                .modelProfile("H3_DEFAULT").subjectVariantAnchors("穿黑色风衣的短发青年站在石阶上")
                .sceneLightingAnchor("雨夜走廊左侧暖色灯光映在潮湿的地面上")
                .framingAndAxis("MS 中景平视，人物保持画面右侧").cameraMovement("STATIC_LOCK")
                .initialFrameState("开场青年面向画面右侧，手掌轻触门框")
                .atomicActionArc("青年缓缓抬眼望向画面左侧的窗外")
                .endFrameHandoffState("结束时青年视线停在左侧窗口，身体不动")
                .styleAndNegativeGuards("胶片质感，禁止多肢体和画面闪烁")
                .compiledPrompt(shot.getVideoPrompt()).gatePassed(1).completenessScore(100).build());
    }

    String prepare(long project, long episode, long owner, Long videoModel, List<Long> ids, String draft)
            throws Exception {
        return prepare(project, episode, owner, videoModel, ids, draft, false);
    }

    String prepare(long project, long episode, long owner, Long videoModel, List<Long> ids, String draft,
                   boolean independentlyReviewedVoice) throws Exception {
        return prepare(project, episode, owner, videoModel, ids, draft, independentlyReviewedVoice, true);
    }

    String prepare(long project, long episode, long owner, Long videoModel, List<Long> ids, String draft,
                   boolean independentlyReviewedVoice, boolean approved) throws Exception {
        var helper = context.getBean(Phase2aManagedMediaHelper.class);
        var actor = new CanvasActor(owner, null);
        var temp = Files.createTempDirectory("wave61-preproduction");
        String image;
        String preview;
        try {
            var guide = temp.resolve("guide.png");
            helper.runFfmpeg(List.of("-f", "lavfi", "-i", "color=c=blue:s=320x180:d=1",
                    "-frames:v", "1", "-threads", "1", guide.toString()), 30);
            image = helper.ingestGuide(project, guide, "guide.png", "image/png", "guide", actor,
                    ArtifactPurpose.ANIMATIC_GUIDE_FRAME, MediaKind.IMAGE).id();
            var audio = temp.resolve("sample.wav");
            helper.runFfmpeg(List.of("-f", "lavfi", "-i", "sine=frequency=440:duration=2", audio.toString()), 30);
            String sample = helper.ingestArtifact(project, audio, "sample.wav", "audio/wav", "sample", actor).id();
            var video = temp.resolve("preview.mp4");
            helper.runFfmpeg(List.of("-loop", "1", "-i", guide.toString(), "-i", audio.toString(),
                    "-c:v", "libx264", "-pix_fmt", "yuv420p", "-t", "2", video.toString()), 30);
            preview = helper.ingestGuide(project, video, "preview.mp4", "video/mp4", "preview", actor,
                    ArtifactPurpose.PRE_PRODUCTION_GUIDE, MediaKind.VIDEO).id();
            var hero = Asset.builder().projectId(project).userId(owner).ownerId(owner).ownerType(1)
                    .name("听审角色").type("character").version(0).build();
            context.getBean(AssetMapper.class).insert(hero);
            context.getBean(VocalActingScoreMapper.class).insert(VocalActingScoreEntity.builder()
                    .projectId(project).shotId(ids.getFirst()).episodeId(episode).speakerCharacterId(hero.getId())
                    .evidenceGrade(independentlyReviewedVoice ? "REAL_VLM_AUDIO" : null)
                    .missingMandatoryChecksJson(independentlyReviewedVoice ? "[]" : null)
                    .prosodyGatePassed(1).sourceAudioMediaId(sample).dialogueText("再见").emotionTag("SAD").build());
            var vocal = context.getBean(VocalProsodyAndAcousticService.class);
            var reading = vocal.renderTableRead(project, new VocalProsodyAndAcousticService.TableReadRenderRequest(
                    episode, false, null, null, null, null), actor, true);
            RenderAwait.table(context.getBean(LocalRenderJobs.class), project, reading.renderJobId());
            if (approved) {
                vocal.approveOrGetTableRead(project, new VocalProsodyAndAcousticService.TableReadActionRequest(
                        episode, "APPROVE", "听审通过", null, null), owner, true);
            }
        } finally {
            try (var files = Files.list(temp)) {
                for (var file : files.toList()) {
                    Files.delete(file);
                }
            }
            Files.delete(temp);
        }
        context.getBean(NarrativeEpisodeContractMapper.class).insert(NarrativeEpisodeContractEntity.builder()
                .projectId(project).episodeId(episode).episodeNumber(1).isFinale(1).build());
        context.getBean(NarrativeBeatNodeMapper.class).insert(NarrativeBeatNodeEntity.builder().projectId(project)
                .episodeNumber(1).beatOrder(1).beatType("OPENING_3S_HOOK").startEstSec(BigDecimal.ZERO)
                .durationEstSec(BigDecimal.valueOf(3)).actionDensityScore(95).tensionScore(95)
                .linkedShotIdsJson(json.write(ids)).summary("骤雨中忽然传来敲门声").build());
        if (approved) {
            context.getBean(NarrativeBeatEpistemicService.class).evaluateNarrativeGate(project, 1, true);
        }
        context.getBean(WorldStateSnapshotMapper.class).insert(WorldStateSnapshotEntity.builder().projectId(project)
                .episodeNo(1).boundaryType("ENTRY").entityKey("storyboardEpisode:" + episode)
                .locationSceneCode("S1").stateHash(json.hash(List.of(episode, "S1"))).build());
        var model = videoModel == null ? null : context.getBean(AiModelMapper.class).selectById(videoModel);
        if (model != null) {
            permit(project, model);
            profile(project, model.getCode(), null);
        }
        String approvedImage = approvedPicture == null ? image : approvedPicture;
        context.getBean(VisualAnchorMatrixMapper.class).insert(VisualAnchorMatrixEntity.builder().projectId(project)
                .targetKind("PROP").targetId(episode).propDetailMediaId(approvedImage).gatePassed(1).completenessScore(100).build());
        for (long id : ids) {
            var shot = context.getBean(StoryboardItemMapper.class).selectById(id);
            var specs = context.getBean(PromptShotSpecMapper.class);
            if (!specs.exists(Wrappers.<PromptShotSpecEntity>lambdaQuery().eq(PromptShotSpecEntity::getShotId, id))) {
                prompt(project, shot);
            } else {
                specs.update(null, Wrappers.<PromptShotSpecEntity>lambdaUpdate().eq(PromptShotSpecEntity::getShotId, id)
                        .set(PromptShotSpecEntity::getTargetVersion, shot.getVersion()));
            }
            // 单图渠道把选定首帧同时登记为镜头锚点，避免人为额外添加一张无关图片。
            boolean frame = MediaReference.managed(shot.getFirstFrameImageUrl());
            String anchor = frame ? MediaReference.id(shot.getFirstFrameImageUrl()) : approvedImage;
            if (frame) {
                context.getBean(VisualAnchorMatrixMapper.class).insert(VisualAnchorMatrixEntity.builder()
                        .projectId(project).targetKind("CHARACTER_VARIANT").targetId(id).frontMediaId(anchor)
                        .gatePassed(1).completenessScore(100).build());
            }
            context.getBean(ShotReferencePackMapper.class).insert(ShotReferencePackEntity.builder()
                    .projectId(project).shotId(id).readinessPassed(1).selectedSlotBindingsJson(json.write(List.of(
                            Map.of("targetKind", frame ? "CHARACTER_VARIANT" : "PROP", "targetId", frame ? id : episode,
                                    "slotKind", frame ? "FRONT" : "PROP_DETAIL", "mediaId", anchor)))).build());
            if (model == null) {
                continue;
            }
            route(project, episode, shot, model, draft);
        }
        var manifests = context.getBean(TimelineManifestMapper.class);
        var manifest = TimelineManifestEntity.builder().projectId(project).episodeId(episode)
                .scopeKey("EP:" + episode).title("动态预演").animaticMediaId(preview)
                .videoClipsJson(json.write(ids.stream().map(id -> Map.of("shotId", id, "mediaResourceId", image)).toList()))
                .build();
        manifests.insert(manifest);
        if (!approved) {
            return preview;
        }
        var decisions = context.getBean(DecisionInboxService.class);
        var decision = decisions.submit(project, new DecisionInboxService.SubmitDecisionRequest(
                "MILESTONE_LOCK", "ANIMATIC_PRE_VIZ", "确认预演", null, TargetKinds.STORYBOARD_EPISODE, episode,
                List.of(episode), Map.of("manifestId", manifest.getId(), "animaticMediaId", preview),
                "DIRECTOR", null, false), owner);
        manifest.setAnimaticDecisionId(decision.id());
        manifests.updateById(manifest);
        decisions.decide(project, decision.id(), new DecisionInboxService.DecideRequest(
                "APPROVE_AND_LOCK", null, List.of(), null, null, null, 0), owner);
        for (long id : ids) {
            context.getBean(FormalAdmissionService.class).require(project, id);
        }
        return preview;
    }

    void openForWriteback(long project, long episode, long director) {
        context.getBean(TargetGovernanceService.class).transition(project, TargetKinds.STORYBOARD_EPISODE, episode,
                null, TargetGovernanceState.DRAFT, director, "导演开放分集回填", null, true);
    }

    void route(long project, long episode, StoryboardItem shot, AiModel model, String draft) {
        long id = shot.getId();
        var plan = ShotTierRoutingPlanEntity.builder().projectId(project).episodeId(episode).shotId(id)
                .selectedModelCode(model.getCode()).selectedGenerationMode("MULTI_SUBJECT_R2V")
                .shotArchetype("OPENING_HOOK").shotTier("A_CORE").dialectFamily("INDEXED_SUBJECT_R2V")
                .tournamentBranchCount(1).budgetPoolTarget("PRODUCTION_POOL").estimatedComputeUnits(BigDecimal.TEN)
                .referenceBindingsJson("{}").fallbackChainJson(json.write(List.of(model.getCode())))
                .attemptIndex(0).status("ROUTED").targetVersion(shot.getVersion()).planVersion(1L)
                .purpose(ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT.name())
                .compiledDialectPrompt(shot.getVideoPrompt() == null || shot.getVideoPrompt().isBlank()
                        ? draft : shot.getVideoPrompt())
                .frozenQuoteJson(json.write(Map.of("compiledDigest", context.getBean(ShotExecutionCompiler.class)
                        .compile(project, id, true).compiledDigest(), "duration", 4, "estimatedUnits", 10, "unitPrice", 2.5,
                        "modelId", model.getId(), "apiConfigId", model.getApiConfigId()))).build();
        plan.setRoutingDigest(ApprovalDependencyDigestService.routingDigest(json, plan));
        context.getBean(ShotTierRoutingPlanMapper.class).insert(plan);
    }

    void profile(long project, String code, String next) {
        context.getBean(ModelCapabilityProfileMapper.class).insert(ModelCapabilityProfileEntity.builder()
                .projectId(project).modelCode(code).generationMode("MULTI_SUBJECT_R2V")
                .dialectFamily("INDEXED_SUBJECT_R2V").enabled(1).fallbackModelCode(next)
                .costUnitsPerSec(BigDecimal.valueOf(2)).build());
    }

    void permit(long project, AiModel model) {
        var permit = new ModelDefaultPolicy();
        permit.setProjectId(project);
        permit.setLayer("PERMIT");
        permit.setSubjectKey(model.getId().toString());
        permit.setModality("VIDEO");
        permit.setModelId(model.getId());
        permit.setApiConfigId(model.getApiConfigId());
        context.getBean(ModelDefaultPolicyMapper.class).insert(permit);
    }
}
