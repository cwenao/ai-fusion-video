package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.service.supervision.phase4b.ReleasePackagerAndRetentionFlywheelService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.*;
import javax.imageio.ImageIO;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.entity.supervision.phase4a.*;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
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

abstract class CommercialSignOffSupport extends SupervisionWave72Support {
    @Autowired CompliancePolicyService policies;
    @Autowired ComplianceSignOffGate gate;
    @Autowired FormalAdmissionService admission;
    @Autowired ComplianceVideo complianceVideo;
    @Autowired ComplianceAuditLogMapper logs;
    @Autowired ComplianceDecisionMapper decisions;
    @MockitoBean SubtitleOcrVerifier ocr;
    User cso;
    AiModel videoModel;
    String propAnchor;
    boolean hardware;
    final Map<String, Object> licenses = new TreeMap<>();
    final List<StoryboardItem> items = new ArrayList<>();
    final Map<String, Object> page = new TreeMap<>();
    final String first = "a".repeat(40);
    final String second = "b".repeat(40);

    void login(User user) {
        var details = new SecurityUserDetails(user, List.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    String ingest(Path file, MediaKind kind, Provenance type) throws Exception {
        String name = file.getFileName().toString();
        String id = mediaHelper.ingestGuide(f.project(), file, name,
                kind == MediaKind.IMAGE ? "image/png" : "video/mp4", "license", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, kind).id();
        licenses.put(id, Map.of("sha256", MediaIndex.hash(file), "verified", true, "provenanceType", type));
        return id;
    }

    void prepare(boolean electronics) throws Exception {
        hardware = electronics;
        login(owner);
        cso = user();
        projectMemberMapper.insert(ProjectMember.builder().projectId(f.project()).userId(cso.getId()).role(4).build());
        when(ocr.read(any(), anyLong(), any())).thenReturn(new SubtitleOcrVerifier.Reading("", 0));
        channel();
        videoModel = AiModel.builder().name("测试视频路由").code("local-video-" + f.project())
                .modelType(3).status(1).apiConfigId(vision.getApiConfigId()).modelProtocol("openai").config("{}").build();
        models.insert(videoModel);
        var fixture = new FormalShootFixture(labelContext);
        fixture.permit(f.project(), videoModel);
        fixture.profile(f.project(), videoModel.getCode(), null);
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
        propAnchor = ingest(png, MediaKind.IMAGE, Provenance.LIVE_ACTION);
        anchors.insert(VisualAnchorMatrixEntity.builder().projectId(f.project()).targetKind("PROP").targetId(1L)
                .propDetailMediaId(propAnchor).gatePassed(1).completenessScore(100).build());
        int seconds = hardware ? 3 : 26;
        for (int i = 0; i < (hardware ? 1 : 2); i++) {
            var type = hardware ? Provenance.HYBRID : i == 0 ? Provenance.LIVE_ACTION : Provenance.AI_GENERATED;
            var file = Files.createTempFile(tempDir, "clip-", ".mp4");
            mediaHelper.runFfmpeg(List.of("-loop", "1", "-framerate", "12", "-i", png.toString(),
                    "-f", "lavfi", "-i", "sine=frequency=440", "-t", String.valueOf(seconds), "-vf",
                    "drawbox=x=235:y=50:w=20:h=50:color=" + (i == 0 ? "gray" : "blue") + ":t=fill,drawbox=x=15:y=20:w=55:h=20:color=white:t=fill:enable='lt(mod(t,1),0.5)'",
                    "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", file.toString()), 60);
            String id = ingest(file, MediaKind.VIDEO, type);
            var item = shot(f, i + 1, id);
            item.setDuration(BigDecimal.valueOf(seconds));
            item.setContent(hardware ? "精密装配" : "酸枣仁女贞叶膏，墨褐厚实蒸膏");
            storyboardItemMapper.updateById(item);
            policies.register(f.project(), item.getId(), type);
            item = storyboardItemMapper.selectById(item.getId());
            items.add(item);
            bindProp(item);
            if (type != Provenance.LIVE_ACTION) {
                fixture.route(f.project(), f.episode(), item, videoModel, "装配");
            }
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

    void bindProp(StoryboardItem shot) throws Exception {
        var slots = List.of(Map.of("targetKind", "PROP", "slotKind", "PROP_DETAIL", "targetId", 1, "mediaId", propAnchor));
        packs.insert(ShotReferencePackEntity.builder().projectId(f.project()).shotId(shot.getId()).readinessPassed(1)
                .selectedSlotBindingsJson(mapper.writeValueAsString(slots)).build());
    }

    void publish(String revision) {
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

    Ticket director() {
        login(owner);
        var ticket = delivery.freeze(f.project(), f.episode(), run, null);
        return delivery.sign(f.project(), f.episode(), ticket, null, owner.getId());
    }

    Request request(Ticket ticket, Decision action) {
        var v = gate.view(f.project(), ticket.deliverySnapshotId());
        return new Request(v.snapshotDigest(), v.complianceRulePackSha(), v.artifactDigest(), v.roleCode(), v.domainCode(), action);
    }

    void decide(Ticket ticket, Decision action) {
        login(cso);
        var result = new Result<>(gate.sign(f.project(), ticket.deliverySnapshotId(), request(ticket, action)));
        assertThat(result.legalDisclaimer()).isEqualTo("内部双签不替代法定广告审查");
        assertThat(result.autoPublishEnabled()).isFalse();
        login(owner);
    }

    void packageVideo(String media) {
        var request = new ReleasePackagerAndRetentionFlywheelService.BundlePackageRequest(
                f.episode(), "DOUYIN_9X16", media, "片名", "首集", 1.0, null);
        labelContext.getBean(ReleasePackagerAndRetentionFlywheelService.class)
                .packageReleaseBundle(f.project(), request, actor, true);
    }

    PerformanceSoundscapeMasteringService.MasteredEpisodeJobView render() {
        return RenderAwait.publish(mastering, delivery, mastering.renderMasteredEpisode(f.project(),
                new PerformanceSoundscapeMasteringService.MasterRenderRequest(f.episode(), null, 320, 180, 12,
                        false, null, null), actor, true));
    }


}
