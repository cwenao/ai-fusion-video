package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.ComplianceRulePack;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.phase4a.ShotReferencePackEntity;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.ShotReferencePackMapper;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.service.ai.model.AiModelMetadataResolver;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.ComplianceLexicon.AuditMode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
@RequiredArgsConstructor
public class CommercialAdmission {
    private final ComplianceLexicon lexicon;
    private final ShotExecutionCompiler compiler;
    private final ShotReferencePackMapper packs;
    private final VlmCriticReportMapper reports;
    private final RecheckEvidence history;
    private final MediaResourceMapper media;
    private final CanvasJson json;
    private final ShotTierRoutingPlanMapper routes;
    private final LayeredModelDefaultPolicyService policy;
    private final AiModelMetadataResolver metadata;

    public boolean commercial(long project) {
        var profile = lexicon.profile(project);
        return profile != null && ProductionProfile.COMMERCIAL_SHORT.name().equals(profile.getProductionProfile());
    }

    public List<String> beforeShoot(long project, StoryboardItem shot) {
        return evaluate(project, shot, false, AuditMode.RECORD);
    }

    public List<String> beforeFreeze(long project, StoryboardItem shot) {
        return beforeFreeze(project, shot, AuditMode.RECORD);
    }

    List<String> beforeFreeze(long project, StoryboardItem shot, AuditMode mode) {
        return evaluate(project, shot, true, mode);
    }

    private List<String> evaluate(long project, StoryboardItem shot, boolean delivery, AuditMode mode) {
        var missing = new LinkedHashSet<String>();
        var pack = lexicon.active(project);
        var type = shot.getProvenanceType();
        boolean generated = "AI_GENERATED".equals(type) || "HYBRID".equals(type);
        if (!generated && !"LIVE_ACTION".equals(type)) {
            missing.add("PROVENANCE_REQUIRED");
        }
        var source = Phase2aManagedMediaHelper.shotVideoReference(shot);
        var id = MediaReference.managed(source) ? MediaReference.id(source) : source;
        if (delivery || "LIVE_ACTION".equals(type)) {
            var file = id == null ? null : media.selectById(id);
            if (file == null || !Objects.equals(file.getProjectId(), project) || !"READY".equals(file.getState())
                    || !"VIDEO".equals(file.getMediaKind()) || type == null || !licensed(pack, id, file.getContentHash(), type)) {
                missing.add("MEDIA_LICENSE_VERIFIED");
            }
        }
        if (!lexicon.scan(project, pack, "ADMISSION", "SHOT", shot.getId(),
                Arrays.asList(shot.getContent(), shot.getDialogue(), shot.getVideoPrompt()), mode).isEmpty()) {
            missing.add("COMPLIANCE_LEXICON_PASS");
        }
        var bindings = packs.selectOne(Wrappers.<ShotReferencePackEntity>query().eq("project_id", project)
                .eq("shot_id", shot.getId()).eq("readiness_passed", 1));
        if (bindings == null || bindings.getSelectedSlotBindingsJson() == null) {
            missing.add("PROP_ANCHOR_LOCKED");
            return List.copyOf(missing);
        }
        ShotExecutionCompiler.Compilation compiled;
        try {
            compiled = compiler.compile(project, shot.getId(), true);
        } catch (SupervisionException invalid) {
            missing.add("PROP_ANCHOR_LOCKED");
            return List.copyOf(missing);
        }
        boolean prop = false;
        for (var slot : json.read(bindings.getSelectedSlotBindingsJson(), JsonNode.class)) {
            if ("PROP".equals(slot.path("targetKind").asText())
                    && Set.of("PROP", "PROP_DETAIL").contains(slot.path("slotKind").asText("PROP"))
                    && compiled.images().contains(slot.path("mediaId").asText())) {
                prop = true;
            }
        }
        if (!prop) {
            missing.add("PROP_ANCHOR_LOCKED");
        }
        for (String image : compiled.images()) {
            if (!licensed(pack, image, media.selectById(image).getContentHash(), "LIVE_ACTION")) {
                missing.add("MEDIA_LICENSE_VERIFIED");
                break;
            }
        }
        if (!compiled.physicalTabooRegistered()) {
            missing.add("PHYSICAL_TABOO_REGISTERED");
        }
        if (generated && !supportsTaboos(project, shot.getId())) {
            missing.add("MANDATORY_CONSTRAINT_UNSUPPORTED");
        }
        if (!delivery) {
            return List.copyOf(missing);
        }
        var report = reports.selectOne(Wrappers.<VlmCriticReportEntity>query().eq("project_id", project)
                .eq("target_kind", TargetKinds.SHOT).eq("target_id", shot.getId()).orderByDesc("id").last("LIMIT 1"));
        if (!verified(report, compiled, id)) {
            missing.add("PHYSICAL_TABOO_VERIFIED");
        }
        return List.copyOf(missing);
    }

    // 只读已选渠道。付费派发仍由 PaidDispatchService 在锁内核对报价、版本和实际发往的协议。
    private boolean supportsTaboos(long project, long shot) {
        var route = routes.selectOne(Wrappers.<ShotTierRoutingPlanEntity>query()
                .eq("project_id", project).eq("shot_id", shot));
        if (route == null || !ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT.name().equals(route.getPurpose())
                || "STATIC_25D_MOTION".equals(route.getSelectedGenerationMode())
                || route.getStatus() == null || !Set.of("ROUTED", "ROUTED_FALLBACK", "FIRST_PASS_APPROVED").contains(route.getStatus())) {
            return false;
        }
        return policy.video(project, route.getSelectedModelCode())
                .map(model -> ShotExecutionCompiler.transport(metadata.resolve(model).modelProtocol()))
                .filter(protocol -> protocol != ShotExecutionCompiler.Transport.UNSUPPORTED).isPresent();
    }

    private boolean licensed(ComplianceRulePack pack, String id, String hash, String source) {
        var license = json.read(pack.getPageContextJson(), JsonNode.class).path("mediaLicenses").path(id);
        return license.path("verified").isBoolean() && license.path("verified").booleanValue()
                && source.equals(license.path("provenanceType").textValue())
                && hash != null && hash.equals(license.path("sha256").textValue());
    }

    private boolean verified(VlmCriticReportEntity report, ShotExecutionCompiler.Compilation compiled, String id) {
        if (report == null || !Objects.equals(id, report.getMediaResourceId()) || !"PASS".equals(report.getVerdict())
                || !"REAL_VLM_AUDIO".equals(report.getEvidenceGrade()) || !"REMOTE_VISION".equals(report.getProviderMode())
                || compiled.constraints().isEmpty() || !history.current(report)) {
            return false;
        }
        var data = json.read(report.getSignalMetricsJson(), JsonNode.class);
        if (!compiled.compiledDigest().equals(data.path("compiledDigest").asText())) {
            return false;
        }
        for (var constraint : compiled.constraints()) {
            boolean found = false;
            for (var check : data.path("tabooChecks")) {
                if (constraint.code().equals(check.path("code").asText()) && constraint.label().equals(check.path("label").asText())) {
                    if (!"PASS".equals(check.path("verdict").asText()) || !check.path("evidenceTimestampSec").isNumber()) {
                        return false;
                    }
                    found = true;
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }
}
