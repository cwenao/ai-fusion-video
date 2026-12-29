package com.stonewu.fusion.service.supervision;

import org.springframework.beans.factory.ObjectProvider;
import com.stonewu.fusion.repository.canvas.CanvasAccessRepository;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static com.stonewu.fusion.service.supervision.CompliancePolicyService.*;
import static com.stonewu.fusion.service.supervision.ComplianceLexicon.blocked;

@Service
@RequiredArgsConstructor
public class ComplianceSignOffGate {
    private final ChargeLedgerService charges;
    private final SnapshotApprovals approvals;
    private final CanvasAccessPolicy access;
    private final CanvasActorResolver actors;
    private final ProjectComplianceRoleMapper roles;
    private final ComplianceDecisionMapper decisions;
    private final DeliverySignoffMapper signatures;
    private final DeliverySnapshotMapper snapshots;
    private final CanvasJson json;
    private final CanvasAccessRepository members;
    private final ObjectProvider<DeliverySnapshotService> delivery;

    public enum Decision {
        APPROVE, VETO
    }

    public record Request(String snapshotDigest, String complianceRulePackSha, String artifactDigest,
                          String roleCode, String domainCode, Decision decision) {
    }

    public record View(long deliverySnapshotId, String snapshotDigest, String complianceRulePackSha,
                       String artifactDigest, String roleCode, String domainCode, String status,
                       JsonNode requiredSignoffs, String productionProfile, JsonNode pageContext) {
    }

    private DeliverySnapshot owned(long project, long id) {
        var row = snapshots.selectById(id);
        if (row == null || row.getProjectId() != project) {
            throw denied();
        }
        return row;
    }

    public View view(long project, long id) {
        human();
        access.requireProject(project, actors.current());
        return view(owned(project, id));
    }

    private View view(DeliverySnapshot row) {
        var policy = json.read(row.getShotTargetsJson(), JsonNode.class).path("policy");
        return new View(row.getId(), row.getSnapshotDigest(), row.getComplianceRulePackSha(),
                json.hash(json.read(row.getInputMediaDigestsJson(), JsonNode.class)),
                policy.path("roleCode").textValue(), policy.path("domainCode").textValue(), row.getStatus(),
                json.read(row.getRequiredSignoffsJson(), JsonNode.class), row.getProductionProfile(),
                row.getPublishPageContextJson() == null ? null : json.read(row.getPublishPageContextJson(), JsonNode.class));
    }

    private boolean authorized(long project, long user, View v) {
        return v.roleCode() != null && members.userEnabled(user)
                && members.project(project, new CanvasActor(user, null)).isPresent()
                && roles.exists(Wrappers.<ProjectComplianceRole>query()
                .eq("project_id", project).eq("user_id", user).eq("role_code", v.roleCode()).eq("domain_code", v.domainCode()));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = DeliverySnapshotService.Stale.class)
    public View sign(long project, long id, Request request) {
        charges.lockDispatch();
        human();
        return signAs(project, id, request, actors.current());
    }

    View signExternal(long project, long id, String digest, Decision decision, long user) {
        human();
        var row = owned(project, id);
        var v = view(row);
        return signAs(project, id, new Request(digest, v.complianceRulePackSha(), v.artifactDigest(),
                v.roleCode(), v.domainCode(), decision), new CanvasActor(user, null));
    }

    private View signAs(long project, long id, Request request, CanvasActor actor) {
        var row = owned(project, id);
        var v = view(row);
        if (!authorized(project, actor.userId(), v) || !v.roleCode().equals(request.roleCode())
                || !v.domainCode().equals(request.domainCode())) {
            throw denied();
        }
        access.requireProject(project, actor);
        if (request.decision() == null
                || !v.snapshotDigest().equals(request.snapshotDigest()) || !v.artifactDigest().equals(request.artifactDigest())
                || !v.complianceRulePackSha().equals(request.complianceRulePackSha())) {
            throw new DeliverySnapshotService.Stale();
        }
        var prior = decisions.selectOne(Wrappers.<ComplianceDecision>query().eq("delivery_snapshot_id", id)
                .eq("role_code", v.roleCode()).eq("actor_id", actor.userId()).eq("decision", request.decision().name()));
        boolean repeatedVeto = prior != null && request.decision() == Decision.VETO
                && "INVALIDATED".equals(row.getStatus()) && "COMPLIANCE_VETO".equals(row.getInvalidationReason());
        if (!repeatedVeto && !Set.of("FROZEN", "DELIVERED").contains(row.getStatus())) {
            throw new DeliverySnapshotService.Stale();
        }
        if (request.decision() == Decision.APPROVE) {
            charges.lockForRelease(project);
            delivery.getObject().validateApproval(row);
        }
        if (prior != null) {
            if (!v.snapshotDigest().equals(prior.getSnapshotDigest()) || !v.artifactDigest().equals(prior.getArtifactDigest())
                    || !v.complianceRulePackSha().equals(prior.getComplianceRulePackSha())
                    || !v.domainCode().equals(prior.getDomainCode())) {
                throw new DeliverySnapshotService.Stale();
            }
            return v;
        }
        if (request.decision() == Decision.APPROVE && signatures.exists(Wrappers.<DeliverySignoff>query()
                .eq("delivery_snapshot_id", id).eq("role_code", "SHOWRUNNER").eq("actor_id", actor.userId()))) {
            throw denied();
        }
        var record = new ComplianceDecision();
        record.setDeliverySnapshotId(id);
        record.setActorId(actor.userId());
        record.setDecision(request.decision().name());
        record.setRoleCode(v.roleCode());
        record.setDomainCode(v.domainCode());
        record.setSnapshotDigest(v.snapshotDigest());
        record.setComplianceRulePackSha(v.complianceRulePackSha());
        record.setArtifactDigest(v.artifactDigest());
        decisions.insert(record);
        approvals.close(row, request.decision() == Decision.VETO ? null : "COMPLIANCE_REVIEW",
                request.decision().name(), actor.userId());
        if (request.decision() == Decision.VETO) {
            row.setStatus("INVALIDATED");
            row.setInvalidationReason("COMPLIANCE_VETO");
            snapshots.updateById(row);
        }
        return view(row);
    }

    public void require(DeliverySnapshot row, long director) {
        var v = view(row);
        var signed = decisions.selectList(Wrappers.<ComplianceDecision>query().eq("delivery_snapshot_id", row.getId())
                .eq("role_code", v.roleCode()).eq("domain_code", v.domainCode())
                .eq("snapshot_digest", v.snapshotDigest()).eq("compliance_rule_pack_sha", v.complianceRulePackSha())
                .eq("artifact_digest", v.artifactDigest()).eq("decision", "APPROVE").ne("actor_id", director));
        if (signed.stream().noneMatch(signature -> authorized(row.getProjectId(), signature.getActorId(), v))
                || decisions.exists(Wrappers.<ComplianceDecision>query().eq("delivery_snapshot_id", row.getId())
                .eq("decision", "VETO"))) {
            throw blocked("COMPLIANCE_SIGN_OFF_REQUIRED");
        }
    }
}
