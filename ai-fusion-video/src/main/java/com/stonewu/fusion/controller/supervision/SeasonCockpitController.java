package com.stonewu.fusion.controller.supervision;

import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.dto.supervision.phase5b.Phase5b;
import com.stonewu.fusion.entity.supervision.phase5b.RedShotZeroCostPreviewEntity;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.phase5b.AttentionTriageAndCanvasRedlineService;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import com.stonewu.fusion.service.supervision.season.DecisionCommands;
import com.stonewu.fusion.substrate.v1.DeliveryEvidenceV1;
import com.stonewu.fusion.substrate.v1.SignOffV1.MachineSigning;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/api/supervision/projects/{projectId}/cockpit")
@RequiredArgsConstructor
public class SeasonCockpitController {
    private final HealthReviewBoundary compliance;
    private final SeasonCockpit cockpit;
    private final CockpitExceptions exceptions;
    private final SeasonAudit audit;
    private final DecisionCommands commands;
    private final AttentionTriageAndCanvasRedlineService repairs;
    private final CritiqueRulePromotionService rules;
    private final OrcaApprovalBridge bridge;
    private final CanvasAccessPolicy access;
    private final CanvasActorResolver actors;

    @Value("${fusion.evidence-export.kid:}")
    private String kid;
    @Value("${fusion.evidence-export.key:}")
    private String key;

    private long manager(long project) {
        SupervisionApproval.requireManager(PrincipalScope.current() == null);
        var actor = actors.current();
        access.requireProjectManager(project, actor);
        return actor.userId();
    }

    public record TrackChange(HealthReviewBoundary.Track track) {
    }

    @GetMapping("/compliance")
    public CommonResult<HealthReviewBoundary.Status> compliance(@PathVariable long projectId) {
        return CommonResult.success(compliance.status(projectId));
    }

    @PutMapping("/compliance")
    public CommonResult<HealthReviewBoundary.Status> track(@PathVariable long projectId, @RequestBody TrackChange input) {
        return CommonResult.success(compliance.switchTrack(projectId, input.track()));
    }

    @PostMapping("/compliance/biofood-cso")
    public CommonResult<HealthReviewBoundary.Status> decide(@PathVariable long projectId,
                                                            @RequestBody HealthReviewBoundary.Decision input) {
        return CommonResult.success(compliance.decide(projectId, input));
    }

    @GetMapping("/pulse")
    public CommonResult<SeasonCockpit.Pulse> pulse(@PathVariable long projectId) {
        return CommonResult.success(cockpit.pulse(projectId));
    }

    @GetMapping("/exceptions")
    public CommonResult<List<CockpitExceptions.Finding>> exceptions(@PathVariable long projectId,
            @RequestParam(required = false) Long episodeId, @RequestParam(required = false) String severity,
            @RequestParam(required = false) DeliveryQuality category, @RequestParam(required = false) String status) {
        return CommonResult.success(exceptions.list(projectId, episodeId, severity, category, status));
    }

    @GetMapping("/cast-wall")
    public CommonResult<List<CockpitExceptions.Cast>> wall(@PathVariable long projectId) {
        return CommonResult.success(exceptions.wall(projectId));
    }

    @PostMapping("/repairs/preview")
    public CommonResult<Phase5b.Triage> preview(@PathVariable long projectId, @RequestBody Phase5b.Build request) {
        return CommonResult.success(repairs.buildAttentionTriage(projectId, request, actors.current()));
    }

    @PostMapping("/repairs/redline")
    public CommonResult<RedShotZeroCostPreviewEntity> redline(@PathVariable long projectId,
                                                              @RequestBody Phase5b.Redline request) {
        return CommonResult.success(repairs.compileCanvasRedlineToPrescription(projectId, request, actors.current()));
    }

    @PostMapping("/repairs/submit")
    public CommonResult<Phase5b.Triage> submit(@PathVariable long projectId, @RequestBody Phase5b.Decide request) {
        manager(projectId);
        if (request.decision() != Phase5b.Decision.AUTHORIZE_PAID_L15) {
            throw SupervisionException.invalid("请确认本次画框返修授权");
        }
        return CommonResult.success(repairs.decideAttentionTriage(projectId, request, actors.current(), true));
    }

    @PostMapping("/rules/dry-run")
    public CommonResult<CritiqueRulePromotionService.View> dryRun(@PathVariable long projectId,
                                                                 @RequestBody CritiqueRulePromotionService.Draft draft) {
        return CommonResult.success(rules.draft(projectId, draft, manager(projectId)));
    }

    @PostMapping("/rules/promote")
    public CommonResult<CritiqueRulePromotionService.View> promote(@PathVariable long projectId,
            @RequestBody CritiqueRulePromotionService.Promotion input) {
        return CommonResult.success(rules.promote(projectId, input, manager(projectId)));
    }

    @PostMapping("/decisions")
    public CommonResult<List<Map<String, Object>>> batch(@PathVariable long projectId,
                                                         @RequestBody DecisionCommands.Batch batch) {
        long actor = manager(projectId);
        if (!"APPROVE_AND_LOCK".equals(batch.action()) && !"freezeDelivery".equals(batch.action())) {
            throw SupervisionException.invalid("请选择批量签署或冻结交付");
        }
        compliance.requireApproval(projectId, actor);
        return CommonResult.success(commands.submit(projectId, batch));
    }

    @PostMapping("/episodes/{episodeId}/events")
    public CommonResult<Boolean> record(@PathVariable long projectId, @PathVariable long episodeId,
                                        @RequestBody SeasonAudit.Event event) {
        audit.record(projectId, episodeId, event);
        return CommonResult.success(true);
    }

    @GetMapping("/audit")
    public CommonResult<SeasonAudit.Export> audit(@PathVariable long projectId) {
        return CommonResult.success(audit.export(projectId));
    }

    public record EvidenceRequest(String callback, DeliverySnapshotService.Ticket ticket) {
    }

    @PostMapping("/orca/evidence/v1")
    public CommonResult<DeliveryEvidenceV1.Export> evidence(@PathVariable long projectId,
                                                           @RequestBody EvidenceRequest input) {
        manager(projectId);
        long now = Instant.now().getEpochSecond();
        MachineSigning signer;
        try {
            signer = new MachineSigning(kid, Base64.getDecoder().decode(key), UUID.randomUUID().toString(), now, now + 300);
        } catch (IllegalArgumentException invalid) {
            throw new SupervisionException(503, "EVIDENCE_SIGNER_UNAVAILABLE", "请检查导出签署配置", Map.of());
        }
        return CommonResult.success(bridge.exportEvidenceV1(projectId, input.callback(), input.ticket(), signer));
    }
}
