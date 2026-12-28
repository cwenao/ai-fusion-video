package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.MediaPrecheckEntity;
import com.stonewu.fusion.mapper.supervision.MediaPrecheckMapper;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.BlindLabelCalibrationService;
import org.springframework.context.ApplicationContext;
import java.util.Map;
import java.util.List;
import com.stonewu.fusion.service.supervision.RecheckEvidence;
import com.stonewu.fusion.service.supervision.ShotExecutionCompiler;
import com.stonewu.fusion.service.supervision.phase2a.OpenAiCompatibleVisionProvider;

/** 旧签收场景的历史实测报告与独立标注。通过正式校准服务录入，未直接写开关。 */
class BlindLabelFixture {
    static final Map<String, String> STRATA = Map.of("dialect", "普通话", "art_style", "写实",
            "multi_character_frame", "否", "occlusion", "无");
    static final String JSON = "{\"dialect\":\"普通话\",\"art_style\":\"写实\",\"multi_character_frame\":\"否\",\"occlusion\":\"无\"}";

    static VlmCriticReportEntity report(ApplicationContext context, long project, long shot, String media, boolean pass) {
        var evidence = context.getBean(ApprovalDependencyDigestService.class).evaluationInput(project, "shot", shot);
        String measured = context.getBean(CanvasJson.class).write(Map.of("evaluatedVersion", evidence.targetVersion(),
                "evaluatedInputDigest", evidence.dependencyDigest(), "compiledDigest",
                context.getBean(ShotExecutionCompiler.class).compile(project, shot, false).compiledDigest()));
        context.getBean(RecheckEvidence.class).append(project, "shot", shot, media, -1, "VISUAL", "VIDEO",
                "L3_DEEP_WINDOWED", null, new RecheckEvidence.Grade(List.of(), false), pass, measured);
        return VlmCriticReportEntity.builder().projectId(project).targetKind("shot").targetId(shot)
                .evalVersion(context.getBean(OpenAiCompatibleVisionProvider.class).evaluationVersion())
                .assetFamilyKey(context.getBean(CanvasJson.class).hash(shot))
                .signalMetricsJson(measured).mediaResourceId(media).providerMode("REMOTE_VISION").overallScore(pass ? 98 : 35)
                .verdict(pass ? "PASS" : "SELF_HEAL_REQUIRED").defectFramesJson("[]")
                .evidenceGrade("REAL_VLM_AUDIO").missingMandatoryChecksJson("[]").strataJson(JSON).build();
    }

    // 为历史绿灯夹具补上独立音画检测记录，保留原本的本地预检及其降级等级。
    static void measuredPrecheck(ApplicationContext context, long project, long shot, String media) {
        var checks = context.getBean(MediaPrecheckMapper.class);
        var checked = checks.selectOne(Wrappers.<MediaPrecheckEntity>lambdaQuery()
                .eq(MediaPrecheckEntity::getProjectId, project).eq(MediaPrecheckEntity::getTargetId, shot)
                .eq(MediaPrecheckEntity::getMediaResourceId, media).orderByDesc(MediaPrecheckEntity::getId).last("LIMIT 1"));
        if (!"HEURISTIC_DEGRADED".equals(checked.getEvidenceGrade()) || checked.getPassed() != 1) {
            throw new AssertionError("前置技术预检应有明确的辅助证据等级");
        }
        checks.insert(MediaPrecheckEntity.builder().projectId(project).targetKind("shot").targetId(shot)
                .mediaResourceId(media).passed(1).status("PASSED").hasVideo(1).hasAudio(1)
                .evidenceGrade("REAL_VLM_AUDIO").missingMandatoryChecksJson("[]")
                .summaryJson("{\"source\":\"独立检测历史夹具\"}").build());
    }

    static void calibrate(ApplicationContext context, long project, long shot, String media, CanvasActor actor) {
        var labels = context.getBean(BlindLabelCalibrationService.class);
        var reports = context.getBean(VlmCriticReportMapper.class);
        for (int i = 0; i < 20; i++) {
            boolean pass = i >= 10;
            var row = report(context, project, shot, media, pass);
            // 独立历史族，正负各三族留出，最后一份仍指向待验镜头。
            int family = i;
            do {
                row.setAssetFamilyKey(context.getBean(CanvasJson.class).hash("历史素材族-" + family));
                family += 20;
            } while (BlindLabelCalibrationService.holdout(row.getAssetFamilyKey()) != (i % 10 < 3));
            reports.insert(row);
            labels.record(project, new BlindLabelCalibrationService.Label(row.getId(), pass, STRATA), actor);
        }
    }
}
