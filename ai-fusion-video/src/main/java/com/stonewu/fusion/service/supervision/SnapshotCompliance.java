package com.stonewu.fusion.service.supervision;

import com.fasterxml.jackson.core.type.TypeReference;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.mapper.supervision.MediaPrecheckMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.ComplianceLexicon.AuditMode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;

import static com.stonewu.fusion.service.supervision.ComplianceLexicon.blocked;
import static com.stonewu.fusion.service.supervision.CompliancePolicyService.*;

@Component
@RequiredArgsConstructor
public class SnapshotCompliance {
    private final ComplianceLexicon lexicon;
    private final CommercialAdmission admission;
    private final MediaPrecheckMapper checks;
    private final VlmCriticReportMapper reports;
    private final CanvasJson json;

    public void bind(DeliverySnapshot row, List<Map<String, Object>> targets) {
        bind(row, targets, AuditMode.RECORD, null);
    }

    void bind(DeliverySnapshot row, List<Map<String, Object>> targets, AuditMode mode,
              HealthReviewBoundary.Binding binding) {
        long project = row.getProjectId();
        var profile = lexicon.profile(project);
        var pack = lexicon.active(project);
        boolean ai = false;
        for (var target : targets) {
            var shot = (StoryboardItem) target.get("shot");
            var type = shot.getProvenanceType();
            if (type != null) {
                if (!Set.of("LIVE_ACTION", "AI_GENERATED", "HYBRID").contains(type)) {
                    throw blocked("PROVENANCE_REQUIRED");
                }
                ai |= !"LIVE_ACTION".equals(type);
            } else if (profile != null) {
                throw blocked("PROVENANCE_REQUIRED");
            }
        }
        if (pack == null) {
            if (ai) {
                throw blocked("GB45438_DECLARATION_REQUIRED");
            }
            return;
        }
        var page = json.read(pack.getPageContextJson(), JsonNode.class);
        var tags = json.read(pack.getPolicyTagsJson(), new TypeReference<List<String>>() {
        });
        if (ai) {
            verify(project, row, pack, mode, GB, tags.contains(GB)
                    && page.path("explicitNoticeVerified").booleanValue()
                    && page.path("publishDeclarationVerified").booleanValue()
                    && page.path("contentProducer").asText("").matches("[A-Za-z0-9._-]{1,64}"));
        }
        if (page.path("liveAiHuman").booleanValue()) {
            verify(project, row, pack, mode, LIVE, tags.contains(LIVE)
                    && page.path("continuousNoticeVerified").booleanValue());
        }
        var evidence = new TreeMap<Long, Object>();
        for (var target : targets) {
            var item = (StoryboardItem) target.get("shot");
            if (ProductionProfile.COMMERCIAL_SHORT.name().equals(profile.getProductionProfile())) {
                var missing = admission.beforeFreeze(project, item, mode);
                if (!missing.isEmpty()) {
                    throw blocked(missing.getFirst());
                }
            }
            var record = checks.selectOne(Wrappers.<MediaPrecheckEntity>query().eq("project_id", project)
                    .eq("target_kind", TargetKinds.SHOT).eq("target_id", item.getId()).eq("media_resource_id", target.get("mediaId"))
                    .orderByDesc("id").last("LIMIT 1"));
            var report = reports.selectOne(Wrappers.<VlmCriticReportEntity>query().eq("project_id", project)
                    .eq("target_kind", TargetKinds.SHOT).eq("target_id", item.getId()).eq("media_resource_id", target.get("mediaId"))
                    .orderByDesc("id").last("LIMIT 1"));
            var readings = new ArrayList<JsonNode>();
            if (record != null && record.getSubtitleAlignmentJson() != null) {
                readings.add(json.read(record.getSubtitleAlignmentJson(), JsonNode.class));
            }
            if (report != null && report.getSignalMetricsJson() != null) {
                readings.add(json.read(report.getSignalMetricsJson(), JsonNode.class));
            }
            evidence.put(item.getId(), readings);
        }
        var body = json.object(json.read(row.getShotTargetsJson(), JsonNode.class));
        if ("BIOFOOD_CSO".equals(pack.getRoleCode()) && binding != null) {
            body.set("health", json.object(binding));
        }
        body.set("evidence", json.object(evidence));
        body.set("policy", json.object(Map.of("roleCode", pack.getRoleCode(), "domainCode", pack.getDomainCode(),
                "packCode", pack.getPackCode(), "version", pack.getVersion(), "policyTags", tags,
                "badgeEnabled", profile.getBadgeEnabled(), "commercialAd", pack.getCommercialAd(),
                "approvalMaterialDigest", pack.getApprovalMaterialDigest(), "rulesDigest", json.hash(pack.getRulesJson()))));
        row.setShotTargetsJson(json.write(body));
        row.setProductionProfile(profile.getProductionProfile());
        row.setComplianceRulePackSha(pack.getRuleGitCommitSha());
        row.setPublishPageContextJson(pack.getPageContextJson());
        row.setRequiredSignoffsJson(json.write(List.of("SHOWRUNNER", pack.getRoleCode())));
        if (!lexicon.scan(project, pack, "FINAL_COPY", "EPISODE", row.getEpisodeId(), lexicon.copy(row), mode).isEmpty()) {
            throw blocked("COMPLIANCE_LEXICON_BLOCKED");
        }
    }

    private void verify(long project, DeliverySnapshot row, ComplianceRulePack pack,
                        AuditMode mode, String code, boolean passed) {
        if (mode == AuditMode.RECORD) {
            lexicon.policy(project, row.getEpisodeId(), pack, code, passed);
        }
        if (!passed) {
            throw blocked(code + "_NOTICE_REQUIRED");
        }
    }
}
