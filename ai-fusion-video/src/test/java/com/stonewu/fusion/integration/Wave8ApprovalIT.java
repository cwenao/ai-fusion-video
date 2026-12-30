package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class Wave8ApprovalIT extends SupervisionWave72Support {
    @Autowired DecisionInboxService inbox;

    @Test
    void siteFreezesOnlyPresentedEvidenceAndRequiresSeparateHumanSignature() throws Exception {
        shot(f, 1, video(3));
        var root = "/api/supervision/projects/" + f.project() + "/";
        String auth = jwt(owner);
        var request = restPost(auth, root + "delivery/" + f.episode() + "/freeze", Map.of()).required("data");
        String url = root + "decisions/" + request.required("id").asLong() + "/decide";
        var proof = request.required("evidence");
        int version = proof.required("targetVersion").asInt();
        String digest = proof.required("dependencyDigest").asText();
        var missing = rawPost(auth, url, Map.of("action", "freezeDelivery", "expectedVersion", 0));
        assertThat(missing.statusCode()).isEqualTo(409);
        assertThat(missing.body()).contains("APPROVAL_EVIDENCE_STALE", "currentDigest");
        var wrong = rawPost(auth, url, Map.of("action", "freezeDelivery", "expectedVersion", 0,
                "targetVersion", version, "dependencyDigest", "wrong"));
        assertThat(wrong.statusCode()).isEqualTo(409);
        assertThat(wrong.body()).contains("APPROVAL_EVIDENCE_STALE", "expectedDigest", "currentDigest");
        var result = restPost(auth, url, Map.of("action", "freezeDelivery", "expectedVersion", 0,
                "targetVersion", version, "dependencyDigest", digest)).at("/data/evidence");
        assertThat(result.required("snapshotDigest").asText()).isEqualTo(digest);
        var row = frozen.selectById(result.required("deliverySnapshotId").asLong());
        assertThat(row.getStatus()).isEqualTo("FROZEN");
        var sign = root + "delivery/" + f.episode() + "/sign";
        var forged = rawPost(auth, sign, Map.of("deliverySnapshotId", row.getId(),
                "snapshotDigest", digest, "roleCode", "SHOWRUNNER"));
        assertThat(forged.statusCode()).isEqualTo(403);
        var machine = new ExecutionPrincipal(actor.userId(), null, "mcp");
        var ticket = delivery.inspect(f.project(), f.episode(), row.getId());
        assertThatThrownBy(() -> PrincipalScope.runWith(machine, null, () -> delivery.sign(f.project(), f.episode(),
                new DeliverySnapshotService.Ticket(ticket.getId(), ticket.getSnapshotDigest()), null, actor.userId())))
                .isInstanceOf(SupervisionException.class).extracting("code").isEqualTo(403);
        assertThat(restPost(auth, sign, Map.of("deliverySnapshotId", row.getId(), "snapshotDigest", digest))
                .at("/data/snapshotDigest").asText()).isEqualTo(digest);
    }

    @Test
    void agentCannotForgeHumanOrResolveFreeze() throws Exception {
        shot(f, 1, video(3));
        var request = inbox.requestFreeze(f.project(), f.episode(), run, actor.userId());
        var evidence = request.evidence();
        var command = new DecisionInboxService.DecideRequest("freezeDelivery", null, null, null, null,
                null, 0, null, null, (Integer) evidence.get("targetVersion"), (String) evidence.get("dependencyDigest"));
        var machine = new ExecutionPrincipal(actor.userId(), null, "mcp");
        assertThatThrownBy(() -> PrincipalScope.runWith(machine, null,
                () -> inbox.decide(f.project(), request.id(), command, actor.userId())))
                .isInstanceOf(SupervisionException.class).extracting("code").isEqualTo(403);
        var forged = call("decision_submit", Map.of("action", "freezeDelivery", "episodeId", String.valueOf(f.episode()),
                "decisionType", "MILESTONE_LOCK", "category", "EPISODE_CUT", "title", "交付",
                "requesterRole", "SHOWRUNNER", "requestId", UUID.randomUUID().toString()));
        assertThat(forged.toString()).contains("HUMAN_APPROVAL_REQUIRED");
    }
}
