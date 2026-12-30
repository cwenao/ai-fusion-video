package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.supervision.phase3a.NarrativeEpisodeContractEntity;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeEpisodeContractMapper;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.supervision.FormalAdmissionService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.Intent;
import java.util.Map;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class NarrativeAndApprovalBoundaryTest extends Wave71aSupport {
    @Test
    void evaluationAndFormalAdmissionNeverWriteAndAgentCannotApprove() throws Exception {
        var shot = emptyShot(f);
        var contracts = labelContext.getBean(NarrativeEpisodeContractMapper.class);
        var row = NarrativeEpisodeContractEntity.builder().projectId(f.project()).episodeId(f.episode())
                .episodeNumber(1).isFinale(1).version(5).gatePassed(1).build();
        contracts.insert(row);
        var read = issue(McpProjectCredentials.READ);
        var report = invoke(read, "narrative_gate_evaluate", Map.of("episodeNumber", 1));
        assertThat(report.at("/data/episodeGate/gatePassed").isBoolean()).isTrue();
        assertThat(report.at("/data/episodeGate/gatePassed").asBoolean()).isFalse();
        labelContext.getBean(FormalAdmissionService.class).missing(f.project(), shot);
        assertThat(contracts.selectById(row.getId()).getGatePassed()).isOne();
        var write = Map.of("episodeNumber", 1, "episodeId", Long.toString(f.episode()),
                "expectedVersion", 4, "requestId", "narrative");
        assertThat(invoke(read, "narrative_gate_commit", write).at("/error/code").asText()).isEqualTo("ACCESS_DENIED");
        assertThat(call("narrative_gate_commit", write).at("/error/code").asText()).isEqualTo("VERSION_CONFLICT");
        assertThat(call("table_read_approve_or_get", Map.of("action", "APPROVE", "requestId", "sign",
                "episodeId", Long.toString(f.episode()))).at("/error/code").asText()).isEqualTo("HUMAN_APPROVAL_REQUIRED");
        assertThat(call("governance_state_transition", Map.of("targetKind", "storyboardEpisode",
                "targetId", Long.toString(f.episode()), "expectedVersion", 0, "targetState", "LOCKED",
                "requestId", "lock")).at("/error/code").asText()).isEqualTo("HUMAN_APPROVAL_REQUIRED");
    }

    @Test
    void repairCannotBypassTierLeaseOrBudget() throws Exception {
        var shot = emptyShot(f);
        var fields = new HashMap<String, Object>(Map.of("requestId", "repair", "shotId", shot.getId().toString(),
                "expectedVersion", 0, "runId", Long.toString(run), "runEpoch", 1, "faultCode", "LIPSYNC_DRIFT",
                "timecodeStartMs", 0, "timecodeEndMs", 200, "modelTiers", List.of("S_HERO"),
                "region", Map.of("x", 0, "y", 0, "w", 1, "h", 1)));
        fields.put("holderId", "worker");
        fields.put("leaseToken", "expired");
        assertThat(call("self_heal", fields).at("/error/code").asText()).isEqualTo("LEASE_CONFLICT");
        fields.put("leaseToken", claim("shot", shot.getId()));
        var blocked = call("self_heal", fields);
        assertThat(blocked.at("/data/status").asText()).as(blocked.path("error").toString()).isEqualTo("TIER_BLOCKED");
        var charges = labelContext.getBean(ChargeLedgerService.class);
        charges.reserve(new Intent(f.project(), run, 1L, "full", "other", "VIDEO", 20000, owner.getId()), null);
        fields.put("requestId", "repair2");
        fields.put("modelTiers", List.of("A_CORE"));
        assertThat(call("self_heal", fields).at("/error/code").asText()).isEqualTo("BUDGET_EXCEEDED");
    }
}
