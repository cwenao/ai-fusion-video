package com.stonewu.fusion.service.supervision.phase2a;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import com.stonewu.fusion.service.supervision.ModalityCheckPlan;
import com.stonewu.fusion.service.supervision.ShotExecutionCompiler.Constraint;

/**
 * 模块 2A-2：多模态视觉连续性评审提供方 SPI。
 */
public interface MultimodalVisionProvider {

    boolean isAvailable();

    String mode();

    VisionEvaluation evaluate(VisionEvaluationInput input);

    record SampledFrame(
            int index,
            double timestampSec,
            BufferedImage image) {
    }

    record DefectFrame(
            int frameIndex,
            double timestampSec,
            String code,
            String detail) {
    }

    record SlotRepairSuggestion(
            String slotName,
            String dimension,
            String instruction) {
    }

    record VisionEvaluationInput(
            Long projectId,
            String targetKind,
            Long targetId,
            boolean isVideo,
            double durationSec,
            Integer width,
            Integer height,
            Path contactSheetFile,
            List<SampledFrame> frames,
            List<BufferedImage> referenceAnchorImages,
            VideoPromptCompilerService.PromptShotSpecView promptSpec,
            List<String> aestheticAvoidanceRules,
            Path audio,
            List<Path> samples,
            List<Constraint> taboos,
            ModalityCheckPlan plan,
            double offset) {
        public VisionEvaluationInput(Long projectId, String targetKind, Long targetId, boolean isVideo,
                                     double durationSec, Integer width, Integer height, Path contactSheetFile,
                                     List<SampledFrame> frames, List<BufferedImage> referenceAnchorImages,
                                     VideoPromptCompilerService.PromptShotSpecView promptSpec, List<String> rules, Path audio) {
            this(projectId, targetKind, targetId, isVideo, durationSec, width, height, contactSheetFile,
                    frames, referenceAnchorImages, promptSpec, rules, audio, List.of(), List.of(),
                    ModalityCheckPlan.plan(isVideo, audio != null, null), 0);
        }

        public VisionEvaluationInput(Long projectId, String targetKind, Long targetId, boolean isVideo,
                                     double durationSec, Integer width, Integer height, Path contactSheetFile,
                                     List<SampledFrame> frames, List<BufferedImage> referenceAnchorImages,
                                     VideoPromptCompilerService.PromptShotSpecView promptSpec, List<String> rules) {
            this(projectId, targetKind, targetId, isVideo, durationSec, width, height, contactSheetFile,
                    frames, referenceAnchorImages, promptSpec, rules, null);
        }
    }

    record VisionEvaluation(
            String providerMode,
            int overallScore,
            int characterConsistencyScore,
            int sceneLightingScore,
            int framingCameraScore,
            int actionCompletionScore,
            int motionAnatomyScore,
            List<DefectFrame> defectFrames,
            List<String> violatedDimensions,
            List<SlotRepairSuggestion> slotRepairSuggestions,
            Map<String, Object> signalMetrics,
            String summary) {
    }
}
