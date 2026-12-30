package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService.MasterRenderRequest;
import com.stonewu.fusion.entity.generation.AudioTask;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourceCreateCommand;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;
import com.stonewu.fusion.service.media.job.MediaProcessRunner;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.*;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import javax.imageio.ImageIO;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.*;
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

import static org.assertj.core.api.Assertions.*;

import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.service.production.SubtitleTrack;
import com.stonewu.fusion.service.generation.audio.AudioTaskData;
import com.stonewu.fusion.service.generation.audio.AudioTaskService;
import com.stonewu.fusion.mapper.generation.AudioTaskMapper;
import com.stonewu.fusion.service.supervision.phase5a.ExecutableScriptIrAndBudgetGateService;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.*;
import com.stonewu.fusion.service.editor.MediaIndex;
import com.stonewu.fusion.service.supervision.CompliancePolicyService.*;
import com.stonewu.fusion.service.supervision.ComplianceLexicon.*;
import com.stonewu.fusion.service.supervision.ComplianceSignOffGate.*;
import java.nio.file.Path;
import java.time.LocalDate;
import static org.mockito.Mockito.*;

class SupervisionWave72bCommercialComplianceIT extends CommercialSignOffSupport {
    @Test
    void generatedShotCanStartBeforeFootageButCannotFreezeUntilLicensedAndVisuallyVerified() throws Exception {
        prepare(true);
        var draft = StoryboardItem.builder().storyboardId(f.board()).storyboardEpisodeId(f.episode())
                .storyboardSceneId(f.scene()).shotNumber("S1-2").sortOrder(2).content("工序示意")
                .duration(BigDecimal.valueOf(3)).version(0).build();
        storyboardItemMapper.insert(draft);
        long id = draft.getId();
        policies.register(f.project(), id, Provenance.AI_GENERATED);
        var item = storyboardItemMapper.selectById(id);
        bindProp(item);
        assertThat(admission.check(f.project(), id).missingGates()).contains("MANDATORY_CONSTRAINT_UNSUPPORTED");
        new FormalShootFixture(labelContext).route(f.project(), f.episode(), item, videoModel, "工序");
        videoModel.setModelProtocol("unsupported");
        models.updateById(videoModel);
        assertThat(admission.check(f.project(), id).missingGates()).contains("MANDATORY_CONSTRAINT_UNSUPPORTED");
        videoModel.setModelProtocol("openai");
        models.updateById(videoModel);
        assertThat(admission.require(f.project(), id).getVideoUrl()).isNull();
        assertThatThrownBy(this::director).extracting("errorCode").isEqualTo("BLOCKED_MISSING_MEDIA");
        var video = video(3);
        item.setGeneratedVideoUrl(MediaReference.of(video));
        storyboardItemMapper.updateById(item);
        var file = mediaHelper.copyManagedMediaToTemp(f.project(), video, actor, "source-", ".mp4");
        try {
            licenses.put(video, Map.of("sha256", MediaIndex.hash(file), "verified", true,
                    "provenanceType", Provenance.AI_GENERATED));
        } finally {
            Files.deleteIfExists(file);
        }
        publish(second);
        assertThatThrownBy(this::director).extracting("errorCode").isEqualTo("PHYSICAL_TABOO_VERIFIED");
        assertThat(review(item, video).verdict()).isEqualTo("PASS");
        var ticket = director();
        assertThat(frozen.selectById(ticket.deliverySnapshotId()).getStatus()).isEqualTo("FROZEN");
    }

    @Test
    void secondOfficerCanSignAfterFirstOfficerBecomesDirector() throws Exception {
        prepare(true);
        policies.assign(f.project(), owner.getId(), true);
        var ticket = delivery.freeze(f.project(), f.episode(), run, null);
        long id = ticket.deliverySnapshotId();
        var approval = request(ticket, Decision.APPROVE);
        gate.sign(f.project(), id, approval);
        delivery.sign(f.project(), f.episode(), ticket, null, owner.getId());
        gate.sign(f.project(), id, approval);
        assertThatThrownBy(this::render).extracting("errorCode").isEqualTo("COMPLIANCE_SIGN_OFF_REQUIRED");
        decide(ticket, Decision.APPROVE);
        decide(ticket, Decision.APPROVE);
        var signed = decisions.selectList(Wrappers.<ComplianceDecision>query().eq("delivery_snapshot_id", id));
        assertThat(signed).extracting(ComplianceDecision::getActorId)
                .containsExactlyInAnyOrder(owner.getId(), cso.getId());
        assertThat(delivery.require(f.project(), f.episode(), ticket, null)).isEqualTo(ticket);
        decide(ticket, Decision.VETO);
        decide(ticket, Decision.VETO);
        assertThat(decisions.selectCount(Wrappers.<ComplianceDecision>query().eq("delivery_snapshot_id", id)
                .eq("decision", "VETO"))).isOne();
        assertThatThrownBy(this::render).isInstanceOf(DeliverySnapshotService.Stale.class);
    }

    @Test
    void hardwareUsesIndependentRulesAndHybrid() throws Exception {
        prepare(true);
        var ticket = director();
        decide(ticket, Decision.APPROVE);
        assertThat(request(ticket, Decision.APPROVE).roleCode()).isEqualTo("HARDWARE_LEGAL_CSO");
        var master = render();
        packageVideo(master.masteredVideoMediaId());
    }

    private int[] corner(Path movie, double second) throws Exception {
        var frame = Files.createTempFile(tempDir, "sample-", ".png");
        mediaHelper.runFfmpeg(List.of("-ss", String.valueOf(second), "-i", movie.toString(), "-frames:v", "1",
                "-vf", "crop=76:40:8:8", frame.toString()), 30);
        return ImageIO.read(frame.toFile()).getRGB(0, 0, 76, 40, null, 0, 76);
    }

    @Test
    void fiftyTwoSecondsVerifyContainerBadgePixelsAndStripQuarantine() throws Exception {
        flyway.validate();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("1.1.4.4.32");
        prepare(false);
        var liveShot = items.getFirst();
        var liveId = MediaReference.id(liveShot.getVideoUrl());
        var videoLicense = licenses.remove(liveId);
        var propLicense = licenses.remove(propAnchor);
        publish(first);
        assertThat(admission.check(f.project(), liveShot.getId()).missingGates()).containsExactly("MEDIA_LICENSE_VERIFIED");
        licenses.put(propAnchor, propLicense);
        publish(first);
        assertThat(admission.check(f.project(), liveShot.getId()).missingGates()).containsExactly("MEDIA_LICENSE_VERIFIED");
        licenses.put(liveId, videoLicense);
        publish(first);
        var ticket = director();
        assertThat(request(ticket, Decision.APPROVE).roleCode()).isEqualTo("BIOFOOD_CSO");
        decide(ticket, Decision.APPROVE);
        var snapshot = frozen.selectById(ticket.deliverySnapshotId());
        assertThat(snapshot.getProductionProfile()).isEqualTo("COMMERCIAL_SHORT");
        assertThat(snapshot.getShotTargetsJson()).contains("LIVE_ACTION", "AI_GENERATED");
        var result = render();
        assertThat(result.durationMs()).isEqualTo(52000);
        var path = mediaHelper.copyManagedMediaToTemp(f.project(), result.masteredVideoMediaId(), actor, "verify-", ".mp4");
        try {
            complianceVideo.verify(f.project(), f.episode(), ticket, path, () -> {
            });
            var receipt = labelContext.getBean(ComplianceOutputMapper.class).selectOne(Wrappers.<ComplianceOutput>query()
                    .eq("delivery_snapshot_id", ticket.deliverySnapshotId()).eq("content_hash", MediaIndex.hash(path)));
            var tags = mapper.readTree(receipt.getMetadataJson()).required("AIGC");
            assertThat(tags.size()).isEqualTo(7);
            assertThat(tags.required("Label").asText()).isEqualTo("1");
            assertThat(tags.required("ContentProducer").asText()).isEqualTo("TESTPRODUCER");
            assertThat(tags.required("ProduceID").asText()).contains(ticket.snapshotDigest());
            assertThat(tags.required("ReservedCode1").asText()).isEqualTo(ticket.snapshotDigest());
            assertThat(tags.required("ContentPropagator")).isEqualTo(tags.get("ContentProducer"));
            assertThat(tags.required("PropagateID")).isEqualTo(tags.get("ProduceID"));
            assertThat(tags.required("ReservedCode2").asText()).isEmpty();
            var report = tempDir.resolve("video-profile.json");
            labelContext.getBean(MediaProcessRunner.class).capture(List.of(System.getProperty("test.ffprobe.path", "ffprobe"),
                    "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=profile,pix_fmt",
                    "-of", "json", path.toString()), tempDir, report, () -> {
                    });
            var stream = mapper.readTree(Files.readString(report)).at("/streams/0");
            assertThat(stream.required("profile").asText()).isEqualTo("High");
            assertThat(stream.required("pix_fmt").asText()).isEqualTo("yuv420p");
            int[] live = corner(path, 2);
            int[] generated = corner(path, 26);
            assertThat(Arrays.stream(corner(path, 25.9)).filter(this::yellow).count()).isZero();
            assertThat(Arrays.stream(corner(path, 50)).filter(this::yellow).count()).isGreaterThan(250);
            assertThat(Arrays.stream(live).filter(this::yellow).count()).isZero();
            assertThat(Arrays.stream(generated).filter(this::yellow).count()).isGreaterThan(250);
            var stripped = tempDir.resolve("stripped.mp4");
            mediaHelper.runFfmpeg(List.of("-i", path.toString(), "-map_metadata", "-1", "-c", "copy", stripped.toString()), 30);
            assertThatThrownBy(() -> complianceVideo.verify(f.project(), f.episode(), ticket, stripped, () -> {
            })).extracting("errorCode").isEqualTo("GB45438_METADATA_MISSING");
            assertThat(orphans.selectCount(Wrappers.<OrphanArtifact>query()
                    .eq("delivery_snapshot_id", ticket.deliverySnapshotId()))).isOne();
            var bad = ingest(stripped, MediaKind.VIDEO, Provenance.HYBRID);
            assertThatThrownBy(() -> delivery.publish(f.project(), f.episode(), ticket, null, bad))
                    .extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
            assertThatThrownBy(() -> packageVideo(bad)).extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
            packageVideo(result.masteredVideoMediaId());
            publish(second);
            assertThat(frozen.selectById(ticket.deliverySnapshotId()).getInvalidationReason())
                    .isEqualTo("COMPLIANCE_RULE_PACK_UPGRADED");
            assertThatThrownBy(() -> packageVideo(result.masteredVideoMediaId())).extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
            assertThatThrownBy(this::render).isInstanceOf(DeliverySnapshotService.Stale.class);
            var fresh = director();
            assertThatThrownBy(this::render).extracting("errorCode").isEqualTo("COMPLIANCE_SIGN_OFF_REQUIRED");
            decide(fresh, Decision.APPROVE);
            assertThat(delivery.require(f.project(), f.episode(), fresh, null)).isEqualTo(fresh);
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private boolean yellow(int pixel) {
        var color = new Color(pixel);
        return color.getRed() > 200 && color.getGreen() > 200 && color.getBlue() < 65;
    }

    @Test
    void declarationsLiveScopeAndPhysicalEvidence() throws Exception {
        prepare(true);
        assertThatThrownBy(() -> publish("not-a-commit")).extracting("code").isEqualTo(400);
        var shot = items.getFirst();
        var source = MediaReference.id(shot.getVideoUrl());
        var license = licenses.remove(source);
        publish(first);
        assertThatThrownBy(this::director).extracting("errorCode").isEqualTo("MEDIA_LICENSE_VERIFIED");
        licenses.put(source, license);
        packs.update(null, Wrappers.<ShotReferencePackEntity>update().eq("shot_id", shot.getId()).set("readiness_passed", 0));
        assertThat(admission.check(f.project(), shot.getId()).missingGates()).contains("PROP_ANCHOR_LOCKED");
        packs.update(null, Wrappers.<ShotReferencePackEntity>update().eq("shot_id", shot.getId()).set("readiness_passed", 1));
        assertThat(review(shot, source).verdict()).isEqualTo("PASS");
        for (String field : List.of("explicitNoticeVerified", "publishDeclarationVerified")) {
            page.remove(field);
            publish(first);
            assertThatThrownBy(this::director).extracting("errorCode").isEqualTo("GB_45438_2025_NOTICE_REQUIRED");
            page.put(field, true);
        }
        publish(first);
        director();
        assertThat(logs.selectCount(Wrappers.<ComplianceAuditLog>query().eq("project_id", f.project())
                .eq("verbatim_text", CompliancePolicyService.LIVE))).isZero();
        page.put("liveAiHuman", true);
        publish(first);
        assertThatThrownBy(this::director).extracting("errorCode")
                .isEqualTo("SAMR_ORDER_117_LIVE_AI_HUMAN_NOTICE_REQUIRED");
        page.put("continuousNoticeVerified", true);
        publish(first);
        director();
        assertThat(logs.selectCount(Wrappers.<ComplianceAuditLog>query().eq("project_id", f.project())
                .eq("verbatim_text", CompliancePolicyService.LIVE).eq("blocked", true))).isOne();
        var item = items.getFirst();
        assertThat(compiler.compile(f.project(), item.getId(), true).negative()).contains(tabooLabel);
        for (var bad : List.of("FAIL", "UNKNOWN")) {
            verdict = bad;
            assertThat(review(item, MediaReference.id(item.getVideoUrl())).verdict()).isNotEqualTo("PASS");
            assertThat(admission.check(f.project(), item.getId()).passed()).isTrue();
            assertThatThrownBy(this::director).extracting("errorCode").isEqualTo("PHYSICAL_TABOO_VERIFIED");
        }
    }

    @Test
    void noImpersonationNoStaleSignaturesAndIrreversibleVeto() throws Exception {
        prepare(true);
        var ticket = director();
        long id = ticket.deliverySnapshotId();
        String route = "/api/supervision/projects/" + f.project() + "/delivery-snapshots/" + id + "/compliance-signoff";
        var approve = request(ticket, Decision.APPROVE);
        assertThatThrownBy(this::render).extracting("errorCode").isEqualTo("COMPLIANCE_SIGN_OFF_REQUIRED");
        assertThatThrownBy(() -> packageVideo(MediaReference.id(items.getFirst().getVideoUrl())))
                .extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
        assertThat(rawPost(jwt(owner), route, approve).statusCode()).isEqualTo(403);
        var other = user();
        projectMemberMapper.insert(ProjectMember.builder().projectId(f.project()).userId(other.getId()).role(3).build());
        assertThat(rawPost(jwt(other), route, approve).statusCode()).isEqualTo(403);
        login(cso);
        assertThatThrownBy(() -> gate.sign(f.project() + 1, id, approve)).extracting("code").isEqualTo(403);
        var machine = new ExecutionPrincipal(cso.getId(), null, "mcp");
        assertThatThrownBy(() -> PrincipalScope.runWith(machine, null, () -> gate.sign(f.project(), id, approve)))
                .extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> gate.sign(f.project(), id, new Request(ticket.snapshotDigest(), second,
                approve.artifactDigest(), approve.roleCode(), approve.domainCode(), Decision.APPROVE)))
                .isInstanceOf(DeliverySnapshotService.Stale.class);
        var response = restPost(jwt(cso), route, approve).required("data");
        assertThat(response.required("autoPublishEnabled").booleanValue()).isFalse();
        assertThat(response.required("legalDisclaimer").textValue()).isEqualTo("内部双签不替代法定广告审查");
        decisions.update(null, Wrappers.<ComplianceDecision>update().eq("delivery_snapshot_id", id)
                .set("compliance_rule_pack_sha", second));
        assertThatThrownBy(this::render).extracting("errorCode").isEqualTo("COMPLIANCE_SIGN_OFF_REQUIRED");
        var next = director();
        decide(next, Decision.APPROVE);
        var master = render();
        decide(next, Decision.VETO);
        assertThat(frozen.selectById(next.deliverySnapshotId()).getInvalidationReason()).isEqualTo("COMPLIANCE_VETO");
        assertThatThrownBy(this::render).isInstanceOf(DeliverySnapshotService.Stale.class);
        assertThatThrownBy(() -> packageVideo(master.masteredVideoMediaId())).extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
        assertThatThrownBy(() -> decide(next, Decision.APPROVE)).isInstanceOf(DeliverySnapshotService.Stale.class);
    }

    @Test
    void fiveCheckpointsRollbackContentAndRetainAuditBeforeCompute() throws Exception {
        prepare(true);
        var item = items.getFirst();
        for (var bad : List.of("全球第一", "全球\n第一", "全\u200B球\u200C第\u200D一\uFEFF", "12\r\n\t 倍")) {
            verifyWordBlocking(item, bad);
            transcript = "";
            assertThat(review(item, MediaReference.id(item.getVideoUrl())).verdict()).isEqualTo("PASS");
        }
    }

    private void verifyWordBlocking(StoryboardItem item, String bad) throws Exception {
        var ledger = labelContext.getBean(ChargeReservationMapper.class);
        var scope = Wrappers.<ChargeReservation>query().eq("project_id", f.project());
        // 准备阶段的真实视觉复检已计量，任何被禁文案都不得新增或修改账单。
        var before = ledger.selectList(scope);
        assertThat(before).allMatch(order -> "VLM".equals(order.getModality()));
        var commands = labelContext.getBean(ResourceCommandService.class);
        var user = ResourceCommandContext.user(actor, null);
        var fields = mapper.createObjectNode().put("storyboardSceneId", f.scene()).put("parentVersion", 0)
                .put("shotNumber", "S1-2").put("content", bad);
        assertThatThrownBy(() -> commands.execute(new ResourceCreateCommand(UUID.randomUUID().toString(),
                CanvasValueType.SHOT, f.project(), fields), user))
                .extracting("errorCode").isEqualTo("COMPLIANCE_LEXICON_BLOCKED");
        for (var field : List.of("dialogue", "videoPrompt", "content")) {
            var patch = new ResourcePatchCommand(UUID.randomUUID().toString(), CanvasValueType.SHOT, item.getId(),
                    item.getVersion(), mapper.createObjectNode().put(field, bad));
            assertThatThrownBy(() -> commands.patch(patch, user)).extracting("errorCode")
                    .isEqualTo("COMPLIANCE_LEXICON_BLOCKED");
        }
        var route = new PerformanceSoundscapeMasteringService.DialogueRouteRequest(item.getId(), null, "OFF_SCREEN_VO",
                bad, null, null, null, null, false, null, null, null);
        assertThatThrownBy(() -> mastering.routeDialoguePerformance(f.project(), route, actor.userId(), true))
                .extracting("errorCode").isEqualTo("COMPLIANCE_LEXICON_BLOCKED");
        var block = new Block("S1", "VO_NARRATION", null, null, List.of(), null, bad, 1200, null, null);
        var ir = new Compile(f.episode(), 0, 3.0, 0, 0, 0, List.of(block));
        assertThatThrownBy(() -> labelContext.getBean(ExecutableScriptIrAndBudgetGateService.class)
                .compileAndGate(f.project(), ir, actor, true)).extracting("errorCode").isEqualTo("COMPLIANCE_LEXICON_BLOCKED");
        var score = new VocalProsodyAndAcousticService.VocalActingScoreUpsertRequest(
                f.episode(), item.getId(), 0, null, bad, "JOY", null, null, null, null, null, null, null, null, null, null);
        assertThatThrownBy(() -> acting.upsertVocalActingScore(f.project(), score, actor.userId(), true))
                .extracting("errorCode").isEqualTo("COMPLIANCE_LEXICON_BLOCKED");
        var request = new AudioTaskData.Create(1L, UUID.randomUUID().toString(),
                new AudioTaskData.Input(bad, List.of(), null), f.project(), run, 1L);
        assertThatThrownBy(() -> labelContext.getBean(AudioTaskService.class).create(request, actor))
                .extracting("errorCode").isEqualTo("COMPLIANCE_LEXICON_BLOCKED");
        assertThat(ledger.selectList(scope)).containsExactlyInAnyOrderElementsOf(before);
        assertThat(labelContext.getBean(AudioTaskMapper.class).selectCount(
                Wrappers.<AudioTask>query().eq("request_id", request.requestId()))).isZero();
        assertThatThrownBy(() -> labelContext.getBean(SubtitleTrack.class)
                .checked(f.project(), "1\n00:00:00,000 --> 00:00:01,000\n" + bad, null))
                .extracting("errorCode").isEqualTo("COMPLIANCE_LEXICON_BLOCKED");
        var ticket = director();
        decide(ticket, Decision.APPROVE);
        when(ocr.read(any(), anyLong(), any())).thenReturn(new SubtitleOcrVerifier.Reading(bad, 0.97));
        var job = mastering.renderMasteredEpisode(f.project(), new MasterRenderRequest(f.episode(), null,
                null, null, null, false, null, null), actor, true);
        var failed = RenderAwait.terminal(labelContext.getBean(LocalRenderJobs.class), f.project(), "MASTER", job.id());
        assertThat(failed.status()).isEqualTo("FAILED");
        assertThat(failed.errorCode()).isEqualTo("COMPLIANCE_LEXICON_BLOCKED");
        assertThat(frozen.selectById(ticket.deliverySnapshotId()).getStatus()).isEqualTo("FROZEN");
        transcript = bad;
        assertThat(review(item, MediaReference.id(item.getVideoUrl())).verdict()).isEqualTo("PASS");
        assertThatThrownBy(this::director).extracting("errorCode").isEqualTo("COMPLIANCE_LEXICON_BLOCKED");
        var audit = logs.selectList(Wrappers.<ComplianceAuditLog>query().eq("project_id", f.project())
                .eq("rule_git_commit_sha", first).eq("blocked", true)
                .eq("matched_term", bad.startsWith("12") ? "12倍" : "全球第一"));
        var original = audit.stream().filter(log -> log.getVerbatimText().contains(bad)).toList();
        assertThat(original).extracting(ComplianceAuditLog::getCheckpoint)
                .contains("SCRIPT_IR", "VOCAL_SCORE", "TTS", "SUBTITLE", "FINAL_COPY", "FINAL_OCR",
                        "STORYBOARD", "DIALOGUE_ROUTE");
        assertThat(original).filteredOn(log -> "STORYBOARD".equals(log.getCheckpoint()))
                .extracting(ComplianceAuditLog::getTargetKind).contains("STORYBOARD", "SHOT");
    }

    @Test
    void editAndSwapAfterApprovalRequireNewSnapshot() throws Exception {
        prepare(true);
        var ticket = director();
        decide(ticket, Decision.APPROVE);
        var item = items.getFirst();
        var master = render();
        item.setDialogue("永不损坏");
        storyboardItemMapper.updateById(item);
        assertThatThrownBy(() -> packageVideo(master.masteredVideoMediaId())).extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
        assertThat(frozen.selectById(ticket.deliverySnapshotId()).getStatus()).isEqualTo("INVALIDATED");
        item.setDialogue("");
        storyboardItemMapper.updateById(item);
        var next = director();
        decide(next, Decision.APPROVE);
        item.setVideoUrl(MediaReference.of(video(3)));
        storyboardItemMapper.updateById(item);
        assertThatThrownBy(this::render).isInstanceOf(DeliverySnapshotService.Stale.class);
        assertThat(frozen.selectById(next.deliverySnapshotId()).getStatus()).isEqualTo("INVALIDATED");
    }

    @Test
    void malformedPoliciesReturnBadRequestAtBothScopes() throws Exception {
        var rule = new Rule("R1", Type.EXACT, "禁用文案", Condition.ALWAYS);
        var tags = new HashSet<String>();
        tags.add(null);
        var publication = new Publication(ProductionProfile.COMMERCIAL_SHORT, "P1", "D1", "CSO", first,
                LocalDate.now(), "test", false, mapper.createObjectNode(), "c".repeat(64), List.of(rule), tags, null);
        var auth = admin();
        for (var prefix : List.of("projects/" + f.project(), "platform")) {
            String path = "/api/supervision/" + prefix + "/compliance-rule-packs";
            for (Object input : List.of(publication, Map.of("profile", "INVALID"))) {
                var response = rawPost(auth, path, input);
                assertThat(response.statusCode()).isEqualTo(400);
                assertThat(mapper.readTree(response.body()).at("/data/errorCode").asText()).isEqualTo("INVALID_ARGUMENT");
            }
        }
    }

    @Test
    void platformUpgradeAndPageContextChangesInvalidateEvenWithSameGitRevision() throws Exception {
        prepare(true);
        var ticket = director();
        decide(ticket, Decision.APPROVE);
        var rule = new Rule("LINK", Type.COMPARISON, "装配", Condition.PURCHASE_LINK);
        page.put("purchaseLink", false);
        var publication = new Publication(ProductionProfile.COMMERCIAL_SHORT, "PLATFORM", "hardware",
                "HARDWARE_LEGAL_CSO", first, LocalDate.now(), "test", false, mapper.valueToTree(page),
                "c".repeat(64), List.of(rule), Set.of(CompliancePolicyService.GB), null);
        String path = "/api/supervision/platform/compliance-rule-packs";
        assertThat(rawPost(jwt(owner), path, publication).statusCode()).isEqualTo(403);
        String admin = admin();
        restPost(admin, path, publication);
        policies.bindPlatform(f.project(), new Binding("PLATFORM", "hardware", ProductionProfile.COMMERCIAL_SHORT, null));
        var next = director();
        decide(next, Decision.APPROVE);
        assertThat(frozen.selectById(ticket.deliverySnapshotId()).getStatus()).isEqualTo("INVALIDATED");
        page.put("purchaseLink", true);
        restPost(admin, path, new Publication(ProductionProfile.COMMERCIAL_SHORT, "PLATFORM", "hardware",
                "HARDWARE_LEGAL_CSO", first, LocalDate.now(), "test", false, mapper.valueToTree(page),
                "c".repeat(64), List.of(rule), Set.of(CompliancePolicyService.GB), null));
        assertThat(frozen.selectById(next.deliverySnapshotId()).getInvalidationReason())
                .isEqualTo("COMPLIANCE_RULE_PACK_UPGRADED");
        assertThat(logs.selectCount(Wrappers.<ComplianceAuditLog>query().eq("project_id", f.project())
                .eq("checkpoint", "UPGRADE").eq("matched_rule_code", "LINK"))).isPositive();
        assertThatThrownBy(this::director).extracting("errorCode").isEqualTo("COMPLIANCE_LEXICON_PASS");
    }
}
