package com.stonewu.fusion.integration;

import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import com.stonewu.fusion.service.supervision.SubtitleOcrVerifier;
import com.stonewu.fusion.service.supervision.AsrTranscriptVerifier;
import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import com.stonewu.fusion.entity.supervision.director.RepresentativeTrial;
import com.stonewu.fusion.mapper.supervision.director.RepresentativeTrialMapper;
import com.stonewu.fusion.service.generation.video.strategy.dashscope.DashScopeVideoStrategy;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.supervision.phase4b.ReleasePackagerAndRetentionFlywheelService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.*;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.stonewu.fusion.service.supervision.kernel.EpisodeScheduleCircuitBreakerService.Plan;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import java.time.LocalDateTime;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.asset.Asset;
import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.entity.supervision.phase2a.VoiceCastBindingEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionRunEntity;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.entity.supervision.phase4a.*;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
import org.junit.jupiter.api.*;

import java.awt.Color;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.time.Duration;
import static org.awaitility.Awaitility.await;

import static org.assertj.core.api.Assertions.*;

class SupervisionWave72aMultimodalCompilerSnapshotIT extends SupervisionWave72Support {
    @MockitoSpyBean AsrTranscriptVerifier speech;
    @MockitoSpyBean SubtitleOcrVerifier captions;

    @Test
    void realRecheckReplacesDegradedProjectionWithoutLosingHistoricalEvidenceOrLeakingLabels() throws Exception {
        flyway.validate();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("1.1.4.4.34");
        String video = video(3);
        var shot = shot(f, 1, video);
        var req = new MediaPrecheckService.PrecheckRequest(f.project(), "shot", shot.getId(), video,
                null, 3.0, null, null, true, actor.userId());
        assertThat(precheck.runPrecheck(req, actor).evidenceGrade()).isEqualTo("HEURISTIC_DEGRADED");
        assertThat(review(shot, video).evidenceGrade()).isEqualTo("HEURISTIC_DEGRADED");
        assertThat(labels.trusted(f.project(), shot.getId(), null)).isFalse();
        channel();
        BlindLabelFixture.calibrate(labelContext, f.project(), shot.getId(), video, actor);
        assertThat(labels.qualified(BlindLabelFixture.STRATA, fixture(owner, 2).project())).isFalse();
        int historical = history.selectCount(Wrappers.<MultimodalRecheckHistory>query().eq("project_id", f.project())
                .eq("check_item", "VISUAL")).intValue();
        assertThat(review(shot, video).evidenceGrade()).isEqualTo("REAL_VLM_AUDIO");
        assertThat(labels.trusted(f.project(), shot.getId(), null)).isTrue();
        assertThat(review(shot, video).evidenceGrade()).isEqualTo("REAL_VLM_AUDIO");
        var rows = history.selectList(Wrappers.<MultimodalRecheckHistory>query().eq("project_id", f.project())
                .eq("check_item", "VISUAL").orderByAsc("id"));
        assertThat(rows).hasSize(historical + 2);
        assertThat(rows.getFirst().getVerdict()).isEqualTo("DEGRADED_BLOCKED");
        assertThat(rows.subList(historical, rows.size())).extracting(MultimodalRecheckHistory::getVerdict)
                .containsExactly("PASS", "PASS");
        shot.setDialogue("缺少实际对白检测");
        storyboardItemMapper.updateById(shot);
        review(shot, video);
        assertThat(labels.trusted(f.project(), shot.getId(), null)).isFalse();
        vision.setCode("changed-" + f.project());
        models.updateById(vision);
        assertThat(labels.qualified(BlindLabelFixture.STRATA, f.project())).isFalse();
        assertThat(labels.list(f.project(), actor)).isEmpty();
    }

    @Test
    void overlappingWindowsTransmitAnchorsIndependentVoiceAndBlockUnknownOrFailedTaboos() throws Exception {
        channel();
        String video = video(96);
        var shot = shot(f, 1, video);
        var png = tempDir.resolve("prop.png");
        writePng(png, 320, 180, Color.ORANGE);
        String image = mediaHelper.ingestGuide(f.project(), png, "prop.png", "image/png", "prop", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.IMAGE).id();
        anchors.insert(VisualAnchorMatrixEntity.builder().projectId(f.project()).targetKind("PROP").targetId(1L)
                .propDetailMediaId(image).gatePassed(1).completenessScore(100).build());
        var bindings = new ArrayList<Map<String, Object>>();
        bindings.add(Map.of("targetKind", "PROP", "targetId", 1, "slotKind", "PROP_DETAIL", "mediaId", image));
        var pictures = new ArrayList<>(List.of(image));
        for (String slot : List.of("FRONT", "SIDE_3Q", "BACK")) {
            var file = Files.createTempFile(tempDir, slot, ".png");
            writePng(file, 320, 180, new Color(slot.hashCode()));
            var id = mediaHelper.ingestGuide(f.project(), file, slot + ".png", "image/png", "ref", actor,
                    ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.IMAGE).id();
            bindings.add(Map.of("targetKind", "CHARACTER_VARIANT", "targetId", 2, "slotKind", slot, "mediaId", id));
            pictures.add(id);
        }
        anchors.insert(VisualAnchorMatrixEntity.builder().projectId(f.project()).targetKind("CHARACTER_VARIANT")
                .targetId(2L).frontMediaId(pictures.get(1)).side3qMediaId(pictures.get(2)).backMediaId(pictures.get(3))
                .gatePassed(1).completenessScore(100).build());
        packs.insert(ShotReferencePackEntity.builder().projectId(f.project()).shotId(shot.getId()).readinessPassed(1)
                .selectedSlotBindingsJson(mapper.writeValueAsString(bindings)).build());
        var wav = tempDir.resolve("sample.wav");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "sine=frequency=550:duration=3", wav.toString()), 30);
        String sample = mediaHelper.ingestGuide(f.project(), wav, "sample.wav", "audio/wav", "cast", actor,
                ArtifactPurpose.TABLE_READ_VOICE_SAMPLE, MediaKind.AUDIO).id();
        casts.insert(VoiceCastBindingEntity.builder().projectId(f.project()).characterAssetId(1L).voiceCode("Kore")
                .voiceName("主角").speechRate(new BigDecimal("1.20")).defaultEmotion("JOY")
                .sampleMediaId(sample).updatedBy(actor.userId()).build());
        var taboo = new PhysicalTaboo();
        taboo.setCode("PROP");
        taboo.setLabel("杯子悬浮");
        taboo.setProjectId(f.project());
        taboos.insert(taboo);
        var compiled = compiler.compile(f.project(), shot.getId(), true);
        assertThat(compiled.images()).containsExactlyElementsOf(pictures);
        var input = compiler.voice(compiled, "再见", "other");
        assertThat(input.voice()).isEqualTo("Kore");
        assertThat(input.speechRate()).isEqualByComparingTo("1.2");
        assertThat(input.emotion()).isEqualTo("JOY");
        assertThat(input.sampleMediaId()).isEqualTo(sample);
        var report = review(shot, video);
        assertThat(report.verdict()).isEqualTo("PASS");
        assertThat(requestsSeen).hasSize(2);
        for (var parts : requestsSeen) {
            assertThat(parts.findValues("input_audio")).hasSize(2);
            assertThat(parts.findValues("image_url")).hasSize(5);
            assertThat(parts.findValuesAsText("data")).doesNotHaveDuplicates();
        }
        var windows = mapper.valueToTree(report.signalMetrics().get("windows"));
        assertThat(windows.at("/0/end").asDouble()).isEqualTo(60);
        assertThat(windows.at("/1/start").asDouble()).isEqualTo(52);
        assertThat(windows.at("/1/checks/tabooChecks/0/evidenceTimestampSec").asDouble()).isEqualTo(53);
        assertThat(windows.at("/1/end").asDouble()).isGreaterThanOrEqualTo(96);
        for (String failure : List.of("FAIL", "UNKNOWN")) {
            verdict = failure;
            var rejected = review(shot, video);
            assertThat(rejected.verdict()).isNotEqualTo("PASS");
            if ("UNKNOWN".equals(failure)) {
                var checks = mapper.valueToTree(rejected.signalMetrics().get("tabooChecks"));
                assertThat(checks).hasSize(2);
                assertThat(checks.findValues("evidenceTimestampSec")).isEmpty();
            }
        }
        scores.insert(VocalActingScoreEntity.builder().projectId(f.project()).episodeId(f.episode()).shotId(shot.getId())
                .speakerCharacterId(1L).lineIndex(0).dialogueText("再见").emotionTag("NEUTRAL").sourceAudioMediaId(sample).build());
        var req = new VocalProsodyAndAcousticService.ProsodyGateRequest(f.episode(), shot.getId(), 0);
        for (int i = 0; i < 2; i++) {
            assertThat(acting.evaluateProsodyEmotionGate(f.project(), req, actor).evidenceGrade())
                    .isEqualTo("DETERMINISTIC_VERIFIED");
        }
        assertThat(history.selectCount(Wrappers.<MultimodalRecheckHistory>query().eq("project_id", f.project())
                .eq("line_idx", 0).eq("check_item", "VOCAL_DYNAMICS"))).isEqualTo(2);
    }

    @Test
    void dialogueRequiresBothMeasuredLinesAndCurrentRemoteLipReview() throws Exception {
        var file = Files.createTempFile(tempDir, "narration-", ".mp4");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "color=c=blue:s=320x180:r=12:d=3",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=3", "-c:v", "libx264",
                "-pix_fmt", "yuv420p", "-c:a", "aac", file.toString()), 30);
        String video = mediaHelper.ingestGuide(f.project(), file, "narration.mp4", "video/mp4", "formal", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
        var shot = shot(f, 1, video);
        shot.setDialogue("再见");
        storyboardItemMapper.updateById(shot);
        var wav = Files.createTempFile(tempDir, "dialogue-", ".wav");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "sine=frequency=440:duration=3", wav.toString()), 30);
        String voice = mediaHelper.ingestGuide(f.project(), wav, "dialogue.wav", "audio/wav", "voice", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.AUDIO).id();
        var route = new PerformanceSoundscapeMasteringService.DialogueRouteRequest(shot.getId(), null,
                "OFF_SCREEN_VO", "再见", null, Map.of(), voice, video, false, null, null, null);
        mastering.routeDialoguePerformance(f.project(), route, actor.userId(), true);
        var lips = new PerformanceSoundscapeMasteringService.LipsyncVerifyRequest(shot.getId(), voice, video);
        var local = precheck.runPrecheck(new MediaPrecheckService.PrecheckRequest(f.project(), "shot", shot.getId(),
                video, null, 3.0, "再见", null, true, actor.userId()), actor);
        assertThat(local.missingMandatoryChecksJson()).contains("SUBTITLE_OCR");
        assertThat(mapper.valueToTree(local.subtitleAlignment()).required("ocrReadings")).hasSize(3);
        var track = mastering.verifyLipsyncPerformance(f.project(), lips, actor);
        assertThat(track.evidenceGrade()).isEqualTo("HEURISTIC_DEGRADED");
        scores.insert(VocalActingScoreEntity.builder().projectId(f.project()).episodeId(f.episode()).shotId(shot.getId())
                .lineIndex(0).dialogueText("再见").emotionTag("NEUTRAL").sourceAudioMediaId(voice).build());
        acting.evaluateProsodyEmotionGate(f.project(), new VocalProsodyAndAcousticService.ProsodyGateRequest(
                f.episode(), shot.getId(), 0), actor);
        channel();
        BlindLabelFixture.calibrate(labelContext, f.project(), shot.getId(), video, actor);
        assertThat(labels.trusted(f.project(), shot.getId(), null)).isFalse();
        assertThat(review(shot, video).evidenceGrade()).isEqualTo("REAL_VLM_AUDIO");
        assertThat(mastering.getDialogueTrack(f.project(), shot.getId()).evidenceGrade()).isEqualTo("REAL_VLM_AUDIO");
        assertThat(acting.listVocalScores(f.project(), f.episode(), shot.getId()).getFirst().evidenceGrade())
                .isEqualTo("REAL_VLM_AUDIO");
        // 远程视觉复核不能代替独立转写和字幕识别。先验证缺项保留，补齐双路实测再复验。
        assertThat(precheck.getLatest(f.project(), "shot", shot.getId()).missingMandatoryChecksJson())
                .contains("TRANSCRIPTION", "SUBTITLE_OCR");
        RenderAwait.recognizeFixture(speech, captions, "再见");
        var measured = precheck.runPrecheck(new MediaPrecheckService.PrecheckRequest(f.project(), "shot", shot.getId(),
                video, null, 3.0, "再见", null, true, actor.userId()), actor);
        assertThat(measured.passed()).isTrue();
        assertThat(review(shot, video).evidenceGrade()).isEqualTo("REAL_VLM_AUDIO");
        assertThat(precheck.getLatest(f.project(), "shot", shot.getId()).missingMandatoryChecksJson()).isEqualTo("[]");
        assertThat(labelContext.getBean(RecheckEvidence.class).list(f.project(), shot.getId(), 0, 100)).anyMatch(r -> r.getCheckItem().equals("PRECHECK")
                && r.getMissingChecksJson().contains("SUBTITLE_OCR") && r.getVerdict().equals("DEGRADED_BLOCKED"));
        assertThat(track.gatePassed()).isTrue();
        assertThat(labels.trusted(f.project(), shot.getId(), null)).isTrue();
        mastering.verifyLipsyncPerformance(f.project(), lips, actor);
        assertThat(labels.trusted(f.project(), shot.getId(), null)).isFalse();
    }

    @Test
    void stillAndSilentShotsExplainExemptionsButDialogueWithoutAudioCannotPass() throws Exception {
        channel();
        var picture = Files.createTempFile(tempDir, "still-", ".png");
        writePng(picture, 320, 180, Color.ORANGE);
        var image = mediaHelper.ingestGuide(f.project(), picture, "image.png", "image/png", "still", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.IMAGE).id();
        var clip = Files.createTempFile(tempDir, "silent-", ".mp4");
        mediaHelper.runFfmpeg(List.of("-loop", "1", "-i", picture.toString(), "-t", "2", "-pix_fmt", "yuv420p",
                "-c:v", "libx264", clip.toString()), 30);
        var silent = mediaHelper.ingestGuide(f.project(), clip, "silent.mp4", "video/mp4", "silent", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
        var shot = shot(f, 1, silent);
        for (String id : List.of(image, silent)) {
            var review = review(shot, id);
            assertThat(review.evidenceGrade()).isEqualTo("REAL_VLM_AUDIO");
        }
        var skipped = history.selectList(Wrappers.<MultimodalRecheckHistory>query().eq("project_id", f.project())
                .eq("applicability", "NOT_APPLICABLE").eq("check_item", "LIPSYNC").orderByAsc("id"));
        assertThat(skipped).hasSize(2);
        assertThat(skipped.getFirst().getEvidencePayloadJson()).contains("STILL_IMAGE");
        assertThat(skipped.getLast().getEvidencePayloadJson()).contains("SILENT_CLIP");
        shot.setDialogue("请回答");
        storyboardItemMapper.updateById(shot);
        assertThat(review(shot, silent).verdict()).isNotEqualTo("PASS");
        assertThat(requestsSeen).hasSize(2);
    }

    @Test
    void signedVersionCannotBeTransferredToAnotherEpochOrVoice() throws Exception {
        var scene = shot(f, 1, video(3));
        // 本集旁白使用角色 1。未在本集出现的声线不得影响冻版，实际旁白换声仍须作废。
        scores.insert(VocalActingScoreEntity.builder().projectId(f.project()).episodeId(f.episode()).shotId(scene.getId())
                .speakerCharacterId(1L).lineIndex(0).dialogueText("山门").emotionTag("NEUTRAL").build());
        var first = sign();
        casts.insert(VoiceCastBindingEntity.builder().projectId(f.project()).characterAssetId(2L)
                .voiceName("其他集角色").voiceCode("Other").updatedBy(actor.userId()).build());
        assertThat(delivery.require(f.project(), f.episode(), first, null)).isEqualTo(first);
        casts.insert(VoiceCastBindingEntity.builder().projectId(f.project()).characterAssetId(1L)
                .voiceName("旁白").voiceCode("Kore").updatedBy(actor.userId()).build());
        assertThatThrownBy(this::render).isInstanceOf(DeliverySnapshotService.Stale.class);
        assertThat(frozen.selectById(first.deliverySnapshotId()).getStatus()).isEqualTo("INVALIDATED");
        var second = sign();
        assertThatThrownBy(() -> delivery.sign(f.project(), f.episode(), first, null, actor.userId()))
                .isInstanceOf(DeliverySnapshotService.Stale.class);
        labelContext.getBean(ProductionRunMapper.class).update(null, Wrappers.<ProductionRunEntity>update()
                .eq("project_id", f.project()).eq("id", run).set("run_epoch", 2));
        assertThatThrownBy(this::render).isInstanceOf(DeliverySnapshotService.Stale.class);
        assertThat(frozen.selectById(second.deliverySnapshotId()).getStatus()).isEqualTo("INVALIDATED");
    }

    @Test
    void deadlineDuringTrialDoesNotConvertCommittedPauseToRenderFailure() throws Exception {
        var item = shot(f, 1, video(20));
        var source = new ReshootPlanService.Source("global", f.project(), run, 1);
        var shot = labelContext.getBean(ReshootPlanService.class).preview(f.project(), source).affectedShots().getFirst();
        var request = new RepresentativeTrialService.Request(UUID.randomUUID().toString(), source, item.getId(),
                shot.targetVersion(), shot.dependencyDigest(), null);
        var runs = labelContext.getBean(ProductionRunMapper.class);
        var trials = labelContext.getBean(RepresentativeTrialMapper.class);
        var work = CompletableFuture.supplyAsync(() -> labelContext.getBean(RepresentativeTrialService.class)
                .create(f.project(), request, actor));
        // 两路免费预演都已在转码时收紧工期。首个回写提交暂停，另一分支的代次过期不得掩盖暂停。
        await().pollInterval(Duration.ofMillis(5)).atMost(Duration.ofSeconds(20)).until(() ->
                ProcessHandle.current().children().filter(process -> process.info().commandLine()
                        .orElse("").contains("trial-source-")).count() >= 2);
        var deadline = new Plan(LocalDateTime.now().minusMinutes(1), 0.9, 100, 200, List.of());
        runs.update(null, Wrappers.<ProductionRunEntity>update().eq("id", run)
                .set("schedule_json", mapper.writeValueAsString(deadline)));
        assertThatThrownBy(() -> work.get(60, TimeUnit.SECONDS)).hasRootCauseInstanceOf(RunEpochService.Held.class);
        var paused = runs.selectById(run);
        assertThat(paused.getStatus()).isEqualTo("PAUSED");
        assertThat(paused.getHoldDecisionId()).isPositive();
        var trial = trials.selectOne(Wrappers.<RepresentativeTrial>query().eq("project_id", f.project())
                .eq("request_id", request.requestId()));
        assertThat(trial.getStatus()).isNotEqualTo("FAILED");
    }

    @Test
    void dashScopeCannotDiscardAdditionalAnchorsOnLegacyChannels() {
        var strategy = labelContext.getBean(DashScopeVideoStrategy.class);
        var api = ApiConfig.builder().apiKey(UUID.randomUUID().toString()).apiUrl("http://127.0.0.1").build();
        for (String code : List.of("wan2.1-kf2v-plus", "wan2.5-i2v-preview")) {
            var model = AiModel.builder().code(code).config("{}").build();
            var task = VideoTask.builder().prompt("街角").referenceImageUrls("[\"actor\",\"prop\"]").build();
            assertThatThrownBy(() -> strategy.prepare(task, model, api)).isInstanceOf(BusinessException.class)
                    .hasMessageContaining("一张参考图");
            task.setReferenceImageUrls("[\"prop\"]");
            task.setFirstFrameImageUrl("actor");
            assertThatThrownBy(() -> strategy.prepare(task, model, api)).isInstanceOf(BusinessException.class)
                    .hasMessageContaining("一张参考图");
        }
    }

    @Test
    void expiredSelfHealCommitsPauseAndDecisionBeforeReturningHeld() throws Exception {
        var item = shot(f, 1, video(3));
        var runs = labelContext.getBean(ProductionRunMapper.class);
        var deadline = new Plan(LocalDateTime.now().minusMinutes(1), 0.9, 100, 200, List.of());
        runs.update(null, Wrappers.<ProductionRunEntity>update().eq("id", run)
                .set("schedule_json", mapper.writeValueAsString(deadline)));
        var request = new BoundedSelfHealService.Request(UUID.randomUUID().toString(), run, 1, item.getId(),
                item.getVersion(), "LIPSYNC_DRIFT", 200, 1100, new BoundedSelfHealService.Region(0.1, 0.6, 0.8, 0.2),
                100, List.of("A_CORE"));
        assertThatThrownBy(() -> labelContext.getBean(BoundedSelfHealService.class).repair(f.project(), request, actor))
                .isInstanceOf(RunEpochService.Held.class);
        var paused = runs.selectById(run);
        assertThat(paused.getStatus()).isEqualTo("PAUSED");
        var decision = labelContext.getBean(DecisionInboxMapper.class).selectById(paused.getHoldDecisionId());
        assertThat(decision.getCategory()).isEqualTo("SCHEDULE_DEADLINE_BREACH");
        assertThat(decision.getStatus()).isEqualTo("PENDING");
    }

    @Test
    void onlyHumansCanSignAndRetriesCannotDuplicateTheSignature() throws Exception {
        shot(f, 1, video(3));
        var ticket = delivery.freeze(f.project(), f.episode(), run, null);
        assertThatThrownBy(() -> delivery.sign(f.project(), f.episode(), null, null, actor.userId()))
                .isInstanceOf(SupervisionException.class).extracting("code").isEqualTo(400);
        var machine = new ExecutionPrincipal(actor.userId(), null, "mcp");
        assertThatThrownBy(() -> PrincipalScope.runWith(machine, null,
                () -> delivery.sign(f.project(), f.episode(), ticket, null, actor.userId())))
                .isInstanceOf(SupervisionException.class).extracting("code").isEqualTo(403);
        for (int i = 0; i < 2; i++) {
            assertThat(delivery.sign(f.project(), f.episode(), ticket, null, actor.userId())).isEqualTo(ticket);
        }
        assertThat(labelContext.getBean(DeliverySignoffMapper.class).selectCount(Wrappers.<DeliverySignoff>query()
                .eq("delivery_snapshot_id", ticket.deliverySnapshotId()))).isOne();
        assertThatThrownBy(() -> delivery.publish(f.project(), f.episode(), null, null, "old"))
                .extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
        assertThat(frozen.selectById(ticket.deliverySnapshotId()).getStatus()).isEqualTo("FROZEN");
    }

    @Test
    void packagingRejectsRoughCutAnotherMediaAndStaleMaster() throws Exception {
        String video = video(3);
        var item = shot(f, 1, video);
        var timeline = labelContext.getBean(AnimaticAndTimelineService.class);
        var clip = new VideoClip(item.getId(), "1", f.scene(), video, "VIDEO", 0, 2, 1, "STATIC", "CUT", null);
        var cut = timeline.upsertTimelineManifest(f.project(), new TimelineManifestUpsertRequest(f.episode(),
                null, "预览", 24, 320, 180, List.of(clip), List.of(), List.of(), List.of(), null), actor.userId());
        var rough = timeline.renderRoughCut(f.project(), new RoughCutRenderRequest(cut.id(), f.episode(), null), actor);
        var roughResult = RenderAwait.terminal(labelContext.getBean(LocalRenderJobs.class),
                f.project(), "ROUGH_CUT", rough.renderJobId());
        assertThat(roughResult.status()).isEqualTo("COMPLETED");
        assertThatThrownBy(() -> packageVideo(roughResult.outputMediaId())).isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("ARTIFACT_PURPOSE_MISMATCH");
        var ticket = sign();
        var master = render();
        assertThatThrownBy(() -> packageVideo(video)).extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
        packageVideo(master.masteredVideoMediaId());
        item.setDialogue("签后修改");
        storyboardItemMapper.updateById(item);
        assertThatThrownBy(() -> packageVideo(master.masteredVideoMediaId())).extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
        assertThat(frozen.selectById(ticket.deliverySnapshotId()).getStatus()).isEqualTo("INVALIDATED");
    }

    private void packageVideo(String media) {
        var request = new ReleasePackagerAndRetentionFlywheelService.BundlePackageRequest(
                f.episode(), "DOUYIN_9X16", media, "片名", "首集", 1.0, null);
        labelContext.getBean(ReleasePackagerAndRetentionFlywheelService.class)
                .packageReleaseBundle(f.project(), request, actor, true);
    }

    @Test
    void shotCastSelectsOneVoiceAndFamilyIgnoresReorderedCharacters() throws Exception {
        var shot = shot(f, 1, video(3));
        var ids = new ArrayList<Long>();
        for (String code : List.of("Kore", "Puck")) {
            var character = Asset.builder().name(code).projectId(f.project()).userId(actor.userId())
                    .ownerType(1).ownerId(actor.userId()).type("character").build();
            assetMapper.insert(character);
            var part = AssetItem.builder().assetId(character.getId()).name(code).itemType("front").build();
            labelContext.getBean(AssetItemMapper.class).insert(part);
            ids.add(part.getId());
            casts.insert(VoiceCastBindingEntity.builder().projectId(f.project()).characterAssetId(character.getId())
                    .voiceName(code).voiceCode(code).updatedBy(actor.userId()).build());
        }
        shot.setCharacterIds(mapper.writeValueAsString(List.of(ids.getLast())));
        storyboardItemMapper.updateById(shot);
        assertThat(compiler.voice(compiler.compile(f.project(), shot.getId(), false), "对白", null).voice()).isEqualTo("Puck");
        shot.setCharacterIds(mapper.writeValueAsString(ids));
        storyboardItemMapper.updateById(shot);
        var cast = compiler.compile(f.project(), shot.getId(), false);
        assertThatThrownBy(() -> compiler.voice(cast, "对白", null)).isInstanceOf(SupervisionException.class);
        assertThat(compiler.voice(cast, "对白", "Kore").voice()).isEqualTo("Kore");
        var family = compiler.family(shot.getId());
        shot.setCharacterIds(mapper.writeValueAsString(ids.reversed()));
        storyboardItemMapper.updateById(shot);
        assertThat(compiler.family(shot.getId())).isEqualTo(family);
    }

    @Test
    void longCandidateRetainsBothBoundaryFramesInActualWindowImages() throws Exception {
        channel();
        var shot = shot(f, 1, video(3));
        var source = Files.createTempFile(tempDir, "window-", ".mp4");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "color=blue:s=320x180:r=12:d=65",
                "-f", "lavfi", "-i", "sine=duration=65", "-c:v", "libx264", source.toString()), 60);
        var adjacent = Files.createTempFile(tempDir, "adjacent-", ".mp4");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "color=red:s=320x180:r=12:d=2",
                "-c:v", "libx264", adjacent.toString()), 30);
        critic.inspectCandidate(f.project(), shot.getId(), source, adjacent, adjacent,
                "LIPSYNC_DRIFT", 500, 1200, "{}", actor);
        assertThat(requestsSeen).hasSize(2);
        for (int i = 0; i < 2; i++) {
            var data = requestsSeen.get(i).at("/1/image_url/url").asText().split(",", 2)[1];
            var sheet = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(data)));
            assertThat(new Color(sheet.getRGB(160, i == 0 ? 90 : 630)).getRed()).isGreaterThan(220);
            assertThat(new Color(sheet.getRGB(480, 90)).getBlue()).isGreaterThan(220);
        }
    }

    private DeliverySnapshotService.Ticket sign() {
        var ticket = delivery.freeze(f.project(), f.episode(), run, null);
        assertThatThrownBy(() -> delivery.require(f.project(), f.episode(), ticket, null))
                .hasMessageContaining("签署");
        return delivery.sign(f.project(), f.episode(), ticket, null, actor.userId());
    }

    private PerformanceSoundscapeMasteringService.MasteredEpisodeJobView render() {
        return RenderAwait.publish(mastering, delivery, mastering.renderMasteredEpisode(f.project(),
                new PerformanceSoundscapeMasteringService.MasterRenderRequest(f.episode(), null, 320, 180, 12,
                        false, null, null), actor, true));
    }

    @Test
    void signedDialogueAndVideoCannotDriftAndLateMediaIsQuarantined() throws Exception {
        var item = shot(f, 1, video(3));
        var first = sign();
        item.setDialogue("改过的原文");
        storyboardItemMapper.updateById(item);
        assertThatThrownBy(this::render).isInstanceOf(DeliverySnapshotService.Stale.class);
        assertThat(frozen.selectById(first.deliverySnapshotId()).getStatus()).isEqualTo("INVALIDATED");
        var second = sign();
        RenderAwait.recognizeFixture(speech, captions, "改过的原文");
        var output = render();
        assertThat(output.masteredVideoMediaId()).isNotBlank();
        assertThat(frozen.selectById(second.deliverySnapshotId()).getStatus()).isEqualTo("DELIVERED");
        var late = video(4);
        var third = sign();
        var rendering = mastering.renderMasteredEpisode(f.project(),
                new PerformanceSoundscapeMasteringService.MasterRenderRequest(f.episode(), null, 320, 180, 24,
                        false, null, null), actor, true);
        // 等到本进程实际启动母带分段编码，再从另一连接更换输入。
        await().pollInterval(Duration.ofMillis(5)).atMost(Duration.ofSeconds(20)).until(() ->
                ProcessHandle.current().children().anyMatch(process -> process.info().commandLine()
                        .orElse("").contains("afv-p3a-master-")));
        item.setVideoUrl(MediaReference.of(late));
        storyboardItemMapper.updateById(item);
        var failed = RenderAwait.terminal(labelContext.getBean(LocalRenderJobs.class), f.project(), "MASTER", rendering.id());
        assertThat(failed.status()).isEqualTo("FAILED");
        assertThat(failed.errorCode()).isEqualTo("DELIVERY_SNAPSHOT_STALE");
        assertThat(frozen.selectById(third.deliverySnapshotId()).getStatus()).isEqualTo("INVALIDATED");
        assertThat(orphans.selectCount(Wrappers.<OrphanArtifact>query().eq("delivery_snapshot_id",
                third.deliverySnapshotId()))).isOne();
        assertThat(mastering.getLatestMasteredJob(f.project(), f.episode()).masteredVideoMediaId())
                .isEqualTo(output.masteredVideoMediaId());
    }
}
