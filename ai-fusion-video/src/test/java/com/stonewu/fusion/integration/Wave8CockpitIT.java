package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourceCreateCommand;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.HealthReviewBoundary.Track;
import com.stonewu.fusion.service.supervision.kernel.EpisodeBudgets;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

import static org.assertj.core.api.Assertions.*;

class Wave8CockpitIT extends CommercialSignOffSupport {
    @Autowired HealthReviewBoundary health;
    @Autowired SeasonCockpit cockpit;
    @Autowired CockpitExceptions stream;
    @Autowired SeasonAudit audit;
    @Autowired DirectorAuditLog calls;
    @Autowired EpisodeBudgets budgets;
    @Autowired ResourceCommandService commands;
    @Autowired StoryboardMutationGateway gateway;
    @Autowired TransactionTemplate tx;

    @ParameterizedTest
    @ValueSource(strings = {"CREATE", "PROJECT", "SCRIPT"})
    void contentCommandsEscalateAndRecordSource(String source) {
        login(owner);
        var context = ResourceCommandContext.user(actor, null);
        var receipt = commands.execute(new ResourceCreateCommand(UUID.randomUUID().toString(), CanvasValueType.PROJECT,
                null, mapper.createObjectNode().put("name", source.equals("CREATE") ? "藥 食同源" : "灯下")), context);
        long id = receipt.result().required("id").longValue();
        if (!source.equals("CREATE")) {
            var target = receipt.changes().stream().filter(c -> c.resourceType().name().equals(source)).findFirst().orElseThrow();
            commands.patch(new ResourcePatchCommand(UUID.randomUUID().toString(), target.resourceType(),
                    target.resourceId(), target.version(), mapper.createObjectNode()
                    .put(source.equals("SCRIPT") ? "storySynopsis" : "description", "治_療疾 病")), context);
        }
        var result = health.status(id);
        assertThat(result.complianceTrack()).isEqualTo(Track.ENTERPRISE_COMPLIANCE);
        assertThat(result.escalation().source()).isEqualTo(source.equals("CREATE") ? "PROJECT" : source);
        assertThat(result.escalation().matchedTerms()).isNotEmpty();
        assertThatThrownBy(() -> health.switchTrack(id, Track.SOLO_CREATOR)).extracting("code").isEqualTo(409);
    }

    @Test
    void noHealthRequiresOnlyShowrunnerAndAgentCannotForgeOfficer() throws Exception {
        login(owner);
        shot(f, 1, video(3));
        assertThat(health.status(f.project()).requiredGates()).containsExactly("SHOWRUNNER");
        assertThat(health.switchTrack(f.project(), Track.ENTERPRISE_COMPLIANCE).autoEscalated()).isFalse();
        assertThat(health.switchTrack(f.project(), Track.SOLO_CREATOR).complianceTrack()).isEqualTo(Track.SOLO_CREATOR);
        assertThat(director().snapshotDigest()).hasSize(64);
        var agent = new ExecutionPrincipal(owner.getId(), null, "agent");
        assertThatThrownBy(() -> PrincipalScope.runWith(agent, null, () -> health.decide(f.project(),
                new HealthReviewBoundary.Decision(HealthReviewBoundary.Ruling.CLEAR, 0, "forged"))))
                .extracting("code").isEqualTo(403);
    }

    @Test
    void httpEnforcesTheAuthenticatedRoleAndReturnsTheDowngradeConflict() throws Exception {
        login(owner);
        var row = emptyShot(f);
        tx.executeWithoutResult(status -> gateway.revise(f.project(), row.getId(), row.getVersion(),
                Map.of("dialogue", "藥 食同源"), owner.getId()));
        String base = "/api/supervision/projects/" + f.project() + "/cockpit/";
        var pulse = rawRequest(jwt(owner), "GET", base + "pulse", Map.of());
        assertThat(pulse.statusCode()).isEqualTo(200);
        var status = mapper.readTree(pulse.body()).at("/data/compliance");
        assertThat(status.path("autoEscalated").asBoolean()).isTrue();
        var denied = rawPost(jwt(owner), base + "compliance/biofood-cso", Map.of("decision", "CLEAR",
                "targetVersion", status.path("targetVersion").intValue(),
                "dependencyDigest", status.path("dependencyDigest").asText(), "roleCode", "BIOFOOD_CSO"));
        assertThat(denied.statusCode()).isEqualTo(403);
        var downgrade = rawRequest(jwt(owner), "PUT", base + "compliance", Map.of("track", "SOLO_CREATOR"));
        assertThat(downgrade.statusCode()).isEqualTo(409);
        assertThat(downgrade.body()).contains("COMPLIANCE_DOWNGRADE_FORBIDDEN");
    }

    @Test
    void directPromptAndIndirectContentAreCheckedBeforeFreeze() throws Exception {
        login(owner);
        var row = shot(f, 1, video(3));
        row.setVideoPrompt("功_效");
        storyboardItemMapper.updateById(row);
        assertThatThrownBy(this::director).extracting("code").isEqualTo(409);
        assertThat(projectMapper.selectById(f.project()).getHealthReviewRequired()).isTrue();
        assertThat(health.status(f.project()).escalation().source()).isEqualTo("RECHECK");
    }

    @Test
    void promptMutationLeavesEvidenceEvenAfterRemoval() {
        login(owner);
        var row = emptyShot(f);
        tx.executeWithoutResult(status -> gateway.revise(f.project(), row.getId(), row.getVersion(),
                Map.of("video_prompt", "醫，療宣稱"), owner.getId()));
        assertThat(health.status(f.project()).escalation().source()).isEqualTo("SHOT");
    }

    @Test
    void allTenEpisodesKeepEveryExceptionAndEveryCharacterSample() throws Exception {
        login(owner);
        var cast = Asset.builder().projectId(f.project()).ownerType(1).ownerId(owner.getId())
                .userId(owner.getId()).type("character").name("小林").build();
        assetMapper.insert(cast);
        var item = AssetItem.builder().assetId(cast.getId()).name("雨衣").itemType("character").build();
        labelContext.getBean(AssetItemMapper.class).insert(item);
        var limits = new TreeMap<Integer, Integer>();
        for (int i = 1; i <= 10; i++) {
            limits.put(i, 5);
            var target = f;
            if (i > 1) {
                var ep = StoryboardEpisode.builder().storyboardId(f.board()).episodeNumber(i).title("山路").version(0).build();
                storyboardEpisodeMapper.insert(ep);
                var scene = StoryboardScene.builder().storyboardId(f.board()).episodeId(ep.getId())
                        .sceneNumber("S" + i).sceneHeading("山门").version(0).build();
                storyboardSceneMapper.insert(scene);
                target = new Fixture(f.project(), ep.getId(), scene.getId(), f.board());
            }
            for (int j = 1; j <= 4; j++) {
                var row = shot(target, j, UUID.randomUUID().toString());
                row.setCharacterIds("[" + item.getId() + "]");
                storyboardItemMapper.updateById(row);
            }
        }
        budgets.allocate(f.project(), limits);
        var pulse = cockpit.pulse(f.project());
        assertThat(pulse.episodes()).hasSize(10);
        assertThat(pulse.billing().conserved()).isTrue();
        assertThat(pulse.billing().remaining()).isEqualTo(50);
        assertThat(stream.list(f.project(), null, "HARD_RED", DeliveryQuality.HARD_RED_MISSING_SHOT, "OPEN")).hasSize(40);
        assertThat(stream.list(f.project(), f.episode(), "HARD_RED", null, null)).hasSize(4);
        assertThat(stream.wall(f.project()).getFirst().samples()).hasSize(40);
        for (int i = 0; i < 81; i++) {
            calls.externalCall(f.project(), owner.getId());
        }
        var result = audit.export(f.project());
        assertThat(result.externalMcpCalls()).isEqualTo(81);
        assertThat(result.mcpWithinLimit()).isFalse();
        assertThat(result.episodes()).hasSize(10);
        assertThat(result.allTenReviewed()).isFalse();
    }
}
