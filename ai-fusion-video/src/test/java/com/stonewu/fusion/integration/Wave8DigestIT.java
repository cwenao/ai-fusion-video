package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.DecisionInboxService.*;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.*;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.*;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

class Wave8DigestIT extends SupervisionWave72Support {
    @Autowired DecisionInboxService inbox;

    // 一集改稿只使该集旧审批失效，第二集可签收，第三集冻结快照仍可交付。
    @Test
    void editOnlyInvalidatesItsOwnEpisode() throws Exception {
        var media = video(2);
        var first = shot(f, 1, media);
        var second = episode(2, media);
        var third = episode(3, media);
        var a = submit(f.episode());
        var b = submit(second);
        var frozen = delivery.freeze(f.project(), third, null, null);
        storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                .eq(StoryboardItem::getId, first.getId()).set(StoryboardItem::getVersion, 1)
                .set(StoryboardItem::getDialogue, "改写首集"));
        String auth = jwt(owner);
        var path = "/api/supervision/projects/" + f.project() + "/decisions/";
        var stale = rawPost(auth, path + a.id() + "/decide", approval(a));
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(stale.body()).contains("APPROVAL_EVIDENCE_STALE");
        assertThat(restPost(auth, path + b.id() + "/decide", approval(b)).at("/data/status").asText())
                .isEqualTo("APPROVED_LOCKED");
        assertThat(delivery.sign(f.project(), third, frozen, null, owner.getId())).isEqualTo(frozen);
        assertThat(delivery.require(f.project(), third, frozen, null)).isEqualTo(frozen);
    }

    private long episode(int n, String media) {
        var ep = StoryboardEpisode.builder().storyboardId(f.board()).episodeNumber(n).title("分集" + n).version(0).build();
        storyboardEpisodeMapper.insert(ep);
        var scene = StoryboardScene.builder().storyboardId(f.board()).episodeId(ep.getId())
                .sceneNumber("S" + n).sceneHeading("山门").version(0).build();
        storyboardSceneMapper.insert(scene);
        shot(new Fixture(f.project(), ep.getId(), scene.getId(), f.board()), n, media);
        return ep.getId();
    }

    private DecisionView submit(long episode) {
        return inbox.submit(f.project(), new SubmitDecisionRequest("MILESTONE_LOCK", "EPISODE_CUT", "送审", null,
                TargetKinds.STORYBOARD_EPISODE, episode, List.of(episode), Map.of(), "USER", null, false), owner.getId());
    }

    private Map<String, Object> approval(DecisionView d) {
        return Map.of("action", "APPROVE_AND_LOCK", "expectedVersion", 0, "targetVersion", d.evidence().get("targetVersion"),
                "dependencyDigest", d.evidence().get("dependencyDigest"));
    }
}
