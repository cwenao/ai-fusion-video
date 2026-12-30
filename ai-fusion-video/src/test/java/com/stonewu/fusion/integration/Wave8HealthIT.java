package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;
import com.stonewu.fusion.service.supervision.ComplianceSignOffGate.Decision;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService.MasterRenderRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class Wave8HealthIT extends CommercialSignOffSupport {
    @Autowired ResourceCommandService commands;
    @Autowired ProjectMapper projects;

    private void amend(long shot, String line) {
        var row = storyboardItemMapper.selectById(shot);
        if (row.getSceneAssetItemId() == null) {
            var scene = Asset.builder().projectId(f.project()).ownerType(1).ownerId(owner.getId())
                    .userId(owner.getId()).type("scene").name("山门").build();
            assetMapper.insert(scene);
            var location = AssetItem.builder().assetId(scene.getId()).name("山门外景").itemType("scene").build();
            labelContext.getBean(AssetItemMapper.class).insert(location);
            row.setSceneAssetItemId(location.getId());
            storyboardItemMapper.updateById(row);
        }
        commands.patch(new ResourcePatchCommand(UUID.randomUUID().toString(), CanvasValueType.SHOT, shot,
                row.getVersion(), mapper.createObjectNode().put("dialogue", line)), ResourceCommandContext.user(actor, null));
    }

    @Test
    void ordinaryDramaCannotClearItsNewObligationByEditingAgain() throws Exception {
        var item = shot(f, 1, video(3));
        amend(item.getId(), "灯下重逢");
        director();
        amend(item.getId(), "包治百病，降血糖");
        assertThat(projects.selectById(f.project()).getHealthReviewRequired()).isTrue();
        assertThatThrownBy(this::director).extracting("code", "errorCode").containsExactly(409, "DELIVERY_QC_BLOCKED");
        amend(item.getId(), "灯下重逢");
        assertThatThrownBy(this::director).extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
    }

    @Test
    void independentFoodOfficerStillHasVeto() throws Exception {
        prepare(false);
        amend(items.getFirst().getId(), "调理内分泌");
        var item = storyboardItemMapper.selectById(items.getFirst().getId());
        amend(item.getId(), "");
        var refreshed = storyboardItemMapper.selectById(item.getId());
        review(refreshed, refreshed.getVideoUrl().substring("media://".length()));
        var signed = director();
        assertThat(request(signed, Decision.APPROVE).roleCode()).isEqualTo("BIOFOOD_CSO");
        var request = new MasterRenderRequest(f.episode(), null, null, null, null, false, null, null);
        assertThatThrownBy(() -> mastering.renderMasteredEpisode(f.project(), request, actor, true))
                .extracting("errorCode").isEqualTo("COMPLIANCE_SIGN_OFF_REQUIRED");
        decide(signed, Decision.VETO);
        assertThatThrownBy(() -> delivery.publish(f.project(), f.episode(), signed, null, item.getVideoUrl()))
                .extracting("code", "errorCode").containsExactly(409, "DELIVERY_QC_BLOCKED");
    }
}
