package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.generation.AudioTask;
import com.stonewu.fusion.service.supervision.phase4b.ReleasePackagerAndRetentionFlywheelService;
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
import org.springframework.beans.factory.annotation.Autowired;

import java.awt.Color;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.*;

import static org.assertj.core.api.Assertions.*;

import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.security.SecurityUserDetails;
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
import com.stonewu.fusion.service.supervision.DeliverySnapshotService.Ticket;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.nio.file.Path;
import java.time.LocalDate;
import java.awt.image.BufferedImage;
import static org.mockito.Mockito.*;

class SupervisionWave72bCommercialComplianceIT extends SupervisionWave72Support {
    @Autowired CompliancePolicyService policies;
    @Autowired ComplianceSignOffGate gate;
    @Autowired FormalAdmissionService admission;
    @Autowired ComplianceVideo complianceVideo;
    @Autowired ComplianceAuditLogMapper logs;
    @Autowired ComplianceDecisionMapper decisions;
    @MockitoBean SubtitleOcrVerifier ocr;
    private User cso;
    private boolean hardware;
    private final Map<String, Object> licenses = new TreeMap<>();
    private final List<StoryboardItem> items = new ArrayList<>();
    private final Map<String, Object> page = new TreeMap<>();
    private final String first = "a".repeat(40);
    private final String second = "b".repeat(40);

    private void login(User user) {
        var details = new SecurityUserDetails(user, List.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    private String ingest(Path file, MediaKind kind, Provenance type) throws Exception {
        String name = file.getFileName().toString();
        String id = mediaHelper.ingestGuide(f.project(), file, name,
                kind == MediaKind.IMAGE ? "image/png" : "video/mp4", "license", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, kind).id();
        licenses.put(id, Map.of("sha256", MediaIndex.hash(file), "verified", true, "provenanceType", type));
        return id;
    }

    private void prepare(boolean electronics) throws Exception {
        hardware = electronics;
        login(owner);
        cso = user();
        projectMemberMapper.insert(ProjectMember.builder().projectId(f.project()).userId(cso.getId()).role(4).build());
        when(ocr.read(any(), anyLong(), any())).thenReturn(new SubtitleOcrVerifier.Reading("", 0));
        channel();
        tabooLabel = hardware ? "接口悬空" : "明火收膏";
        var taboo = new PhysicalTaboo();
        taboo.setCode("PROP");
        taboo.setLabel(tabooLabel);
        taboo.setProjectId(f.project());
        taboos.insert(taboo);
        var png = tempDir.resolve("anchor-" + f.project() + ".png");
        var image = new BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        g.setColor(new Color(66, 96, 126));
        g.fillRect(0, 0, 320, 180);
        g.setColor(Color.LIGHT_GRAY);
        g.fillRoundRect(113, 33, 94, 128, 18, 18);
        g.setColor(hardware ? Color.DARK_GRAY : new Color(49, 29, 17));
        g.fillRoundRect(118, 55, 84, 100, 14, 14);
        g.setColor(Color.WHITE);
        g.fillRect(121, 50, 3, 92);
        g.drawString(hardware ? "USB" : "200g", 143, 103);
        g.dispose();
        ImageIO.write(image, "png", png.toFile());
        String anchor = ingest(png, MediaKind.IMAGE, Provenance.LIVE_ACTION);
        anchors.insert(VisualAnchorMatrixEntity.builder().projectId(f.project()).targetKind("PROP").targetId(1L)
                .propDetailMediaId(anchor).gatePassed(1).completenessScore(100).build());
        int seconds = hardware ? 3 : 26;
        for (int i = 0; i < (hardware ? 1 : 2); i++) {
            var type = hardware ? Provenance.HYBRID : i == 0 ? Provenance.LIVE_ACTION : Provenance.AI_GENERATED;
            var file = Files.createTempFile(tempDir, "clip-", ".mp4");
            mediaHelper.runFfmpeg(List.of("-loop", "1", "-framerate", "12", "-i", png.toString(),
                    "-f", "lavfi", "-i", "sine=frequency=440", "-t", String.valueOf(seconds), "-vf",
                    "drawbox=x=235:y=50:w=20:h=50:color=" + (i == 0 ? "gray" : "blue") + ":t=fill",
                    "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", file.toString()), 60);
            String id = ingest(file, MediaKind.VIDEO, type);
            var item = shot(f, i + 1, id);
            item.setDuration(BigDecimal.valueOf(seconds));
            item.setContent(hardware ? "精密装配" : "酸枣仁女贞叶膏，墨褐厚实蒸膏");
            storyboardItemMapper.updateById(item);
            policies.register(f.project(), item.getId(), type);
            item = storyboardItemMapper.selectById(item.getId());
            items.add(item);
            var slots = List.of(Map.of("targetKind", "PROP", "slotKind", "PROP_DETAIL", "targetId", 1, "mediaId", anchor));
            packs.insert(ShotReferencePackEntity.builder().projectId(f.project()).shotId(item.getId()).readinessPassed(1)
                    .selectedSlotBindingsJson(mapper.writeValueAsString(slots)).build());
            assertThat(review(item, id).verdict()).isEqualTo("PASS");
        }
        page.put("mediaLicenses", licenses);
        page.put("purchaseLink", true);
        page.put("explicitNoticeVerified", true);
        page.put("publishDeclarationVerified", true);
        page.put("contentProducer", "TESTPRODUCER");
        publish(first);
        policies.assign(f.project(), cso.getId(), true);
        for (var item : items) {
            assertThat(admission.check(f.project(), item.getId()).missingGates()).isEmpty();
        }
    }

    private void publish(String revision) {
        login(owner);
        var terms = hardware ? List.of("全球第一", "永不损坏", "军工级")
                : List.of("拉丝挂壁", "明火收膏", "清透茶汤", "中药", "助眠安神", "无糖");
        var rules = new ArrayList<Rule>();
        for (var term : terms) {
            rules.add(new Rule("R" + rules.size(), Type.EXACT, term, Condition.AD_OR_LINK));
        }
        rules.add(new Rule("CLAIM", Type.REGEX, "[0-9]+倍", Condition.PURCHASE_LINK));
        policies.publish(f.project(), new Publication(ProductionProfile.COMMERCIAL_SHORT, hardware ? "DEVICES" : "FOOD",
                hardware ? "hardware" : "food", hardware ? "HARDWARE_LEGAL_CSO" : "BIOFOOD_CSO", revision,
                LocalDate.now(), "test", true, mapper.valueToTree(page), "c".repeat(64), rules,
                Set.of(CompliancePolicyService.GB, CompliancePolicyService.LIVE), null));
    }

    private Ticket director() {
        login(owner);
        var ticket = delivery.freeze(f.project(), f.episode(), run, null);
        return delivery.sign(f.project(), f.episode(), ticket, null, owner.getId());
    }

    private Request request(Ticket ticket, Decision action) {
        var v = gate.view(f.project(), ticket.deliverySnapshotId());
        return new Request(v.snapshotDigest(), v.complianceRulePackSha(), v.artifactDigest(), v.roleCode(), v.domainCode(), action);
    }

    private void decide(Ticket ticket, Decision action) {
        login(cso);
        var result = new Result<>(gate.sign(f.project(), ticket.deliverySnapshotId(), request(ticket, action)));
        assertThat(result.legalDisclaimer()).isEqualTo("内部双签不替代法定广告审查");
        assertThat(result.autoPublishEnabled()).isFalse();
        login(owner);
    }

    private void packageVideo(String media) {
        var request = new ReleasePackagerAndRetentionFlywheelService.BundlePackageRequest(
                f.episode(), "DOUYIN_9X16", media, "片名", "首集", 1.0, null);
        labelContext.getBean(ReleasePackagerAndRetentionFlywheelService.class)
                .packageReleaseBundle(f.project(), request, actor, true);
    }

    private PerformanceSoundscapeMasteringService.MasteredEpisodeJobView render() {
        return mastering.renderMasteredEpisode(f.project(),
                new PerformanceSoundscapeMasteringService.MasterRenderRequest(f.episode(), null, 320, 180, 12,
                        false, null, null), actor, true);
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
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("1.1.4.4.27");
        prepare(false);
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
            int[] live = corner(path, 2);
            int[] generated = corner(path, 26);
            assertThat(corner(path, 25.9)).containsExactly(live);
            assertThat(corner(path, 50)).containsExactly(generated);
            assertThat(Arrays.stream(live).filter(this::yellow).count()).isZero();
            assertThat(Arrays.stream(generated).filter(this::yellow).count()).isGreaterThan(250);
            var stripped = tempDir.resolve("stripped.mp4");
            mediaHelper.runFfmpeg(List.of("-i", path.toString(), "-map_metadata", "-1", "-c", "copy", stripped.toString()), 30);
            assertThatThrownBy(() -> complianceVideo.verify(f.project(), f.episode(), ticket, stripped, () -> {
            })).extracting("errorCode").isEqualTo("GB45438_METADATA_MISSING");
            assertThat(orphans.selectCount(Wrappers.<OrphanArtifact>query()
                    .eq("delivery_snapshot_id", ticket.deliverySnapshotId()))).isOne();
            var bad = ingest(stripped, MediaKind.VIDEO, Provenance.HYBRID);
            assertThat(delivery.publish(f.project(), f.episode(), ticket, null, bad)).isFalse();
            assertThatThrownBy(() -> packageVideo(bad)).isInstanceOf(DeliverySnapshotService.Stale.class);
            packageVideo(result.masteredVideoMediaId());
            publish(second);
            assertThat(frozen.selectById(ticket.deliverySnapshotId()).getInvalidationReason())
                    .isEqualTo("COMPLIANCE_RULE_PACK_UPGRADED");
            assertThatThrownBy(() -> packageVideo(result.masteredVideoMediaId())).isInstanceOf(DeliverySnapshotService.Stale.class);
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
        assertThat(admission.check(f.project(), shot.getId()).missingGates()).contains("MEDIA_LICENSE_VERIFIED");
        licenses.put(source, license);
        packs.update(null, Wrappers.<ShotReferencePackEntity>update().eq("shot_id", shot.getId()).set("readiness_passed", 0));
        assertThat(admission.check(f.project(), shot.getId()).missingGates()).contains("PROP_ANCHOR_REQUIRED");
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
            assertThat(admission.check(f.project(), item.getId()).missingGates()).contains("PHYSICAL_TABOO_VERIFIED");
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
                .extracting("errorCode").isEqualTo("COMPLIANCE_SIGN_OFF_REQUIRED");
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
        assertThatThrownBy(() -> packageVideo(master.masteredVideoMediaId())).isInstanceOf(DeliverySnapshotService.Stale.class);
        assertThatThrownBy(() -> decide(next, Decision.APPROVE)).isInstanceOf(DeliverySnapshotService.Stale.class);
    }

    @Test
    void fiveCheckpointsRollbackContentAndRetainAuditBeforeCompute() throws Exception {
        prepare(true);
        var item = items.getFirst();
        var bad = "全球第一";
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
        assertThat(labelContext.getBean(ChargeReservationMapper.class).selectCount(
                Wrappers.<ChargeReservation>query().eq("project_id", f.project()))).isZero();
        assertThat(labelContext.getBean(AudioTaskMapper.class).selectCount(
                Wrappers.<AudioTask>query().eq("request_id", request.requestId()))).isZero();
        assertThatThrownBy(() -> labelContext.getBean(SubtitleTrack.class)
                .checked(f.project(), "1\n00:00:00,000 --> 00:00:01,000\n" + bad, null))
                .extracting("errorCode").isEqualTo("COMPLIANCE_LEXICON_BLOCKED");
        var ticket = director();
        decide(ticket, Decision.APPROVE);
        when(ocr.read(any(), anyLong(), any())).thenReturn(new SubtitleOcrVerifier.Reading(bad, 0.97));
        assertThatThrownBy(this::render).extracting("errorCode").isEqualTo("COMPLIANCE_LEXICON_BLOCKED");
        assertThat(frozen.selectById(ticket.deliverySnapshotId()).getStatus()).isEqualTo("FROZEN");
        transcript = bad;
        assertThat(review(item, MediaReference.id(item.getVideoUrl())).verdict()).isEqualTo("PASS");
        assertThatThrownBy(this::director).extracting("errorCode").isEqualTo("COMPLIANCE_LEXICON_BLOCKED");
        var audit = logs.selectList(Wrappers.<ComplianceAuditLog>query().eq("project_id", f.project())
                .eq("rule_git_commit_sha", first).eq("blocked", true).eq("matched_term", bad));
        assertThat(audit).extracting(ComplianceAuditLog::getCheckpoint)
                .contains("SCRIPT_IR", "VOCAL_SCORE", "TTS", "SUBTITLE", "FINAL_COPY", "FINAL_OCR");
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
        assertThatThrownBy(() -> packageVideo(master.masteredVideoMediaId())).isInstanceOf(DeliverySnapshotService.Stale.class);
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
