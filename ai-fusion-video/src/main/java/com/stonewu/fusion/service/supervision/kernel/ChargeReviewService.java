package com.stonewu.fusion.service.supervision.kernel;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.supervision.ChargeReconciliation;
import com.stonewu.fusion.entity.supervision.ChargeReservation;
import com.stonewu.fusion.entity.supervision.ProviderSpecPricing;
import com.stonewu.fusion.mapper.generation.AudioTaskMapper;
import com.stonewu.fusion.mapper.supervision.ChargeReconciliationMapper;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.audio.AudioTaskData;
import com.stonewu.fusion.service.generation.job.GenerationJobRepository;
import com.stonewu.fusion.service.generation.job.GenerationModelSnapshot;
import com.stonewu.fusion.service.generation.transport.GenerationHttpClients;
import com.stonewu.fusion.service.supervision.SupervisionApproval;
import com.stonewu.fusion.service.system.InteractiveAdmin;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.io.IOException;
import java.util.List;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class ChargeReviewService {
    private final ChargeLedgerService charges;
    private final ChargeReconciliationMapper audits;
    private final AuthoritativePricingService pricing;
    private final InteractiveAdmin admin;
    private final CanvasAccessPolicy access;
    private final CanvasActorResolver actors;
    private final ProviderBilling billing;
    private final GenerationModelSnapshot models;
    private final GenerationJobRepository jobs;
    private final AudioTaskMapper audio;
    private final CanvasJson json;

    public record Audit(long id, long actorId, LocalDateTime createdAt, String evidence, String note, String auditJson) {
    }

    private Audit snapshot(ChargeReconciliation row) {
        var data = json.read(row.getAuditJson(), JsonNode.class);
        return new Audit(row.getId(), row.getActorId(), row.getCreatedAt(), data.at("/audit/evidence").textValue(),
                data.at("/audit/note").textValue(), row.getAuditJson());
    }

    public record Detail(ChargeReservation order, ProviderSpecPricing price, List<Audit> audits) {
    }

    private ChargeReservation owned(long project, String key) {
        SupervisionApproval.requireManager(access.canManageProject(project, actors.current()));
        var row = charges.find(key);
        if (row == null || row.getProjectId() != project || !key.equals(row.getSubmissionKey())) {
            throw new BusinessException(404, "预占记录不存在");
        }
        return row;
    }

    public Detail detail(long project, String key) {
        var row = owned(project, key);
        return new Detail(row, row.getProviderCode() == null ? null
                : pricing.find(row.getProviderCode(), row.getModality(), row.getSpecKey()),
                audits.selectList(Wrappers.<ChargeReconciliation>lambdaQuery()
                        .eq(ChargeReconciliation::getProjectId, project)
                        .eq(ChargeReconciliation::getReservationId, row.getId())
                        .orderByDesc(ChargeReconciliation::getId)).stream().map(this::snapshot).toList());
    }

    public ChargeLedgerService.Bill verify(long project, String key) {
        GenerationHttpClients.requireNoTransaction();
        admin.require();
        var row = owned(project, key);
        ApiConfig api;
        AiModel model;
        if ("AUDIO".equals(row.getModality())) {
            var task = audio.selectById(key);
            if (task == null || !row.getProjectId().equals(task.getProjectId())) {
                throw unavailable();
            }
            api = models.requireApi(task.getApiConfigId());
            var route = json.read(task.getApiRouteJson(), AudioTaskData.Route.class);
            if (!route.equals(new AudioTaskData.Route(api.getPlatform(), api.getApiUrl(), api.getAppId()))
                    || !List.of("gemini", "openai_compatible", "openai", "minimax").contains(api.getPlatform())) {
                throw unavailable();
            }
            model = json.read(task.getModelSnapshotJson(), AiModel.class);
        } else {
            var job = jobs.get(key);
            if (!row.getProjectId().equals(job.projectId())) {
                throw unavailable();
            }
            var submission = jobs.submission(job.submissionId());
            api = models.forExecution(submission);
            model = submission.model();
        }
        if (model.getConfig() == null || !json.read(model.getConfig(), JsonNode.class).path("submissionBilling").asBoolean()) {
            throw unavailable();
        }
        try {
            var bill = billing.lookup(api, key);
            if (bill != null) {
                return bill;
            }
        } catch (IOException failure) {
            throw new BusinessException(502, "账单查询失败，请稍后重查");
        }
        throw new BusinessException(409, "暂未查到终态账单，请稍后重查");
    }

    private BusinessException unavailable() {
        return new BusinessException(409, "该订单无法在线查单，请核对供应商账单");
    }
}
