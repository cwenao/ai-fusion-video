package com.stonewu.fusion.service.supervision.phase2a;

import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 基于真实像素信号（帧间色度直方图/亮度突变跳切、首尾帧运动幅值/静止死帧、暗场黑帧、
 * 清晰度梯度、分辨率长宽比、参考图色彩一致性与 8 维提示词完整度交叉核验）的确定性本地视觉分析器。
 */
@Component
public class LocalDeterministicVisionAnalyzer implements MultimodalVisionProvider {

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public String mode() {
        return "LOCAL_DETERMINISTIC";
    }

    @Override
    public VisionEvaluation evaluate(VisionEvaluationInput input) {
        List<SampledFrame> frames = input.frames() == null ? List.of() : input.frames();
        List<DefectFrame> defects = new ArrayList<>();
        List<SlotRepairSuggestion> repairs = new ArrayList<>();
        Map<String, Object> metrics = new LinkedHashMap<>();

        int frameCount = frames.size();
        metrics.put("sampledFrameCount", frameCount);
        metrics.put("width", input.width());
        metrics.put("height", input.height());
        metrics.put("durationSec", round2(input.durationSec()));

        if (frameCount == 0) {
            defects.add(new DefectFrame(0, 0.0, "NO_READABLE_FRAMES", "未能提取到有效视觉帧"));
            repairs.add(new SlotRepairSuggestion("initialFrameState", "motionAnatomyIntegrity",
                    "检查媒体源是否损坏并重新生成带有效画面流的素材"));
            return new VisionEvaluation(
                    mode(), 20, 20, 20, 20, 20, 20,
                    defects,
                    List.of("characterConsistency", "sceneLightingContinuity", "framingCameraAdherence",
                            "actionBeatCompletion", "motionAnatomyIntegrity"),
                    repairs,
                    metrics,
                    "未提取到有效视觉帧，无法通过连续性预审");
        }

        double[] lumaMeans = new double[frameCount];
        double[] sharpnessScores = new double[frameCount];
        double[][] histograms = new double[frameCount][48];
        int darkFrames = 0;

        for (int i = 0; i < frameCount; i++) {
            SampledFrame sf = frames.get(i);
            FrameStats stats = computeFrameStats(sf.image());
            lumaMeans[i] = stats.meanLuma;
            sharpnessScores[i] = stats.edgeGradient;
            histograms[i] = stats.rgbHistogram;
            if (stats.meanLuma < 14.0) {
                darkFrames++;
                defects.add(new DefectFrame(sf.index(), sf.timestampSec(), "DARK_OR_BLACK_FRAME",
                        "帧平均亮度过低（" + round2(stats.meanLuma) + "/255），疑似黑屏或曝光崩坏"));
            }
        }

        double maxLumaJump = 0.0;
        double maxHistJump = 0.0;
        int jumpFrameIdx = -1;
        double totalMotionDelta = 0.0;
        for (int i = 1; i < frameCount; i++) {
            double lumaJump = Math.abs(lumaMeans[i] - lumaMeans[i - 1]);
            double histJump = histogramDistance(histograms[i], histograms[i - 1]);
            double pixelDelta = framePixelDiff(frames.get(i - 1).image(), frames.get(i).image());
            totalMotionDelta += pixelDelta;
            if (lumaJump > maxLumaJump) {
                maxLumaJump = lumaJump;
            }
            if (histJump > maxHistJump) {
                maxHistJump = histJump;
                jumpFrameIdx = i;
            }
        }
        double firstLastDiff = frameCount >= 2
                ? framePixelDiff(frames.getFirst().image(), frames.getLast().image())
                : 0.0;
        double avgMotionDelta = frameCount >= 2 ? totalMotionDelta / (frameCount - 1) : 0.0;
        double avgSharpness = average(sharpnessScores);

        double refColorSimilarity = 1.0;
        if (input.referenceAnchorImages() != null && !input.referenceAnchorImages().isEmpty()) {
            double bestSim = 0.0;
            for (BufferedImage refImg : input.referenceAnchorImages()) {
                double[] refHist = computeFrameStats(refImg).rgbHistogram;
                double dist = histogramDistance(histograms[0], refHist);
                double sim = Math.max(0.0, 1.0 - dist);
                if (sim > bestSim) {
                    bestSim = sim;
                }
            }
            refColorSimilarity = bestSim;
        }

        metrics.put("darkFrameCount", darkFrames);
        metrics.put("maxLumaJump", round2(maxLumaJump));
        metrics.put("maxHistogramJump", round3(maxHistJump));
        metrics.put("firstLastMotionDelta", round2(firstLastDiff));
        metrics.put("avgInterFrameMotionDelta", round2(avgMotionDelta));
        metrics.put("avgEdgeGradient", round2(avgSharpness));
        metrics.put("referenceColorSimilarity", round3(refColorSimilarity));

        int charScore = 88;
        int sceneLightScore = 90;
        int framingScore = 88;
        int actionScore = 88;
        int motionScore = 90;

        // 1. 黑屏/暗场扣分
        if (darkFrames > 0) {
            int penalty = Math.min(55, darkFrames * 22);
            sceneLightScore -= penalty;
            charScore -= Math.min(45, darkFrames * 18);
            motionScore -= Math.min(40, darkFrames * 15);
            repairs.add(new SlotRepairSuggestion("sceneLightingAnchor", "sceneLightingContinuity",
                    "明确补足主光源方向、补光强度与色温描述，避免黑屏或严重欠曝"));
        }

        // 2. 帧间亮度/色度突变跳切检测（使用分通道 CDF Wasserstein 距离，避免相邻 bin 边界抖动误报）
        if (maxLumaJump > 65.0 || maxHistJump > 0.32) {
            int penalty = (int) Math.min(40, Math.round(maxLumaJump * 0.35 + maxHistJump * 45));
            sceneLightScore -= penalty;
            charScore -= Math.min(25, penalty / 2);
            if (jumpFrameIdx >= 0) {
                SampledFrame jf = frames.get(jumpFrameIdx);
                defects.add(new DefectFrame(jf.index(), jf.timestampSec(), "LIGHTING_OR_SCENE_JUMP_CUT",
                        "相邻帧色度直方图差异 " + round3(maxHistJump) + "、亮度突变 " + round2(maxLumaJump)
                                + "，疑似场次光影跳切或背景漂移"));
            }
            repairs.add(new SlotRepairSuggestion("sceneLightingAnchor", "sceneLightingContinuity",
                    "锁定 SceneRig 主光源方位与背景陈设，禁止单镜内出现突兀光影跳变"));
        }

        // 3. 视频首尾帧静止死帧检测
        if (input.isVideo() && frameCount >= 2 && firstLastDiff < 0.8 && avgMotionDelta < 0.8) {
            actionScore -= 38;
            motionScore -= 32;
            SampledFrame last = frames.getLast();
            defects.add(new DefectFrame(last.index(), last.timestampSec(), "STATIC_FROZEN_VIDEO",
                    "首尾帧平均像素变化仅 " + round2(firstLastDiff) + "，疑似静止死帧未完成指定动作"));
            repairs.add(new SlotRepairSuggestion("atomicActionArc", "actionBeatCompletion",
                    "在 atomicActionArc 中强化可观测的起承转合动作位移与明确结束帧姿态变化"));
        }

        // 4. 分辨率与长宽比核验
        if (input.width() != null && input.height() != null) {
            if (input.width() < 320 || input.height() < 180) {
                framingScore -= 28;
                motionScore -= 20;
                defects.add(new DefectFrame(0, 0.0, "LOW_RESOLUTION_FRAME",
                        "画面分辨率过低：" + input.width() + "x" + input.height()));
                repairs.add(new SlotRepairSuggestion("framingAndAxis", "framingCameraAdherence",
                        "使用标准高清画幅（如 1280x720 或 1920x1080）并明确景别构图"));
            }
        }

        // 5. 参考锚点色彩/外观一致性核验
        if (input.referenceAnchorImages() != null && !input.referenceAnchorImages().isEmpty() && refColorSimilarity < 0.35) {
            charScore -= 26;
            defects.add(new DefectFrame(0, frames.getFirst().timestampSec(), "CHARACTER_ANCHOR_DRIFT",
                    "首帧与参考定妆/基准图色彩分布相似度仅 " + round3(refColorSimilarity) + "，疑似角色服装或色调漂移"));
            repairs.add(new SlotRepairSuggestion("subjectVariantAnchors", "characterConsistency",
                    "在 subjectVariantAnchors 显式固化当前场次角色变体的服装颜色、伤损特征并置顶定妆参考图"));
        }

        // 6. 与 8 维提示词完整度交叉校验
        if (input.promptSpec() != null) {
            metrics.put("promptCompletenessScore", input.promptSpec().completenessScore());
            if (!input.promptSpec().gatePassed()) {
                int deficit = Math.max(5, (85 - input.promptSpec().completenessScore()) / 2);
                framingScore -= Math.min(20, deficit);
                actionScore -= Math.min(20, deficit);
                repairs.add(new SlotRepairSuggestion("endFrameHandoffState", "framingCameraAdherence",
                        "先补齐 8 维视频提示词完整度至 ≥85 分再重跑视频，避免运镜与动作落幅失控"));
            }
        }

        charScore = clampScore(charScore);
        sceneLightScore = clampScore(sceneLightScore);
        framingScore = clampScore(framingScore);
        actionScore = clampScore(actionScore);
        motionScore = clampScore(motionScore);

        int overall = (int) Math.round(
                charScore * 0.24
                        + sceneLightScore * 0.20
                        + framingScore * 0.18
                        + actionScore * 0.20
                        + motionScore * 0.18);

        List<String> violated = new ArrayList<>();
        if (charScore < 70) {
            violated.add("characterConsistency");
        }
        if (sceneLightScore < 70) {
            violated.add("sceneLightingContinuity");
        }
        if (framingScore < 70) {
            violated.add("framingCameraAdherence");
        }
        if (actionScore < 70) {
            violated.add("actionBeatCompletion");
        }
        if (motionScore < 70) {
            violated.add("motionAnatomyIntegrity");
        }

        String summary = violated.isEmpty() && overall >= 80
                ? "本地视觉信号连续性预审通过（综合分 " + overall + "），无黑屏、无静止死帧与剧烈光影跳变。"
                : "本地视觉信号连续性预审检出 " + defects.size() + " 项异常（综合分 " + overall
                + "，未达标维度：" + String.join(", ", violated) + "）。";

        return new VisionEvaluation(
                mode(),
                overall,
                charScore,
                sceneLightScore,
                framingScore,
                actionScore,
                motionScore,
                defects,
                violated,
                repairs,
                metrics,
                summary);
    }

    private record FrameStats(double meanLuma, double edgeGradient, double[] rgbHistogram) {
    }

    private FrameStats computeFrameStats(BufferedImage image) {
        int w = image.getWidth();
        int h = image.getHeight();
        int stepX = Math.max(1, w / 64);
        int stepY = Math.max(1, h / 36);
        double[] hist = new double[48];
        double lumaSum = 0.0;
        double gradSum = 0.0;
        int samples = 0;
        int gradSamples = 0;

        for (int y = 0; y < h; y += stepY) {
            double prevLuma = -1.0;
            for (int x = 0; x < w; x += stepX) {
                int rgb = image.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                double luma = 0.299 * r + 0.587 * g + 0.114 * b;
                lumaSum += luma;
                hist[r / 16] += 1.0;
                hist[16 + (g / 16)] += 1.0;
                hist[32 + (b / 16)] += 1.0;
                samples++;
                if (prevLuma >= 0.0) {
                    gradSum += Math.abs(luma - prevLuma);
                    gradSamples++;
                }
                prevLuma = luma;
            }
        }
        if (samples > 0) {
            for (int i = 0; i < hist.length; i++) {
                hist[i] /= (samples * 3.0);
            }
        }
        return new FrameStats(
                samples == 0 ? 0.0 : lumaSum / samples,
                gradSamples == 0 ? 0.0 : gradSum / gradSamples,
                hist);
    }

    private double histogramDistance(double[] a, double[] b) {
        double totalDist = 0.0;
        for (int ch = 0; ch < 3; ch++) {
            int offset = ch * 16;
            double cdfA = 0.0;
            double cdfB = 0.0;
            double chDist = 0.0;
            for (int bin = 0; bin < 16; bin++) {
                cdfA += a[offset + bin] * 3.0;
                cdfB += b[offset + bin] * 3.0;
                chDist += Math.abs(cdfA - cdfB);
            }
            totalDist += chDist / 16.0;
        }
        return Math.min(1.0, totalDist / 3.0);
    }

    private double framePixelDiff(BufferedImage a, BufferedImage b) {
        int w = Math.min(a.getWidth(), b.getWidth());
        int h = Math.min(a.getHeight(), b.getHeight());
        int stepX = Math.max(1, w / 48);
        int stepY = Math.max(1, h / 27);
        double diffSum = 0.0;
        int count = 0;
        for (int y = 0; y < h; y += stepY) {
            for (int x = 0; x < w; x += stepX) {
                int rgbA = a.getRGB(x, y);
                int rgbB = b.getRGB(x, y);
                int dr = Math.abs(((rgbA >> 16) & 0xFF) - ((rgbB >> 16) & 0xFF));
                int dg = Math.abs(((rgbA >> 8) & 0xFF) - ((rgbB >> 8) & 0xFF));
                int db = Math.abs((rgbA & 0xFF) - (rgbB & 0xFF));
                diffSum += (dr + dg + db) / 3.0;
                count++;
            }
        }
        return count == 0 ? 0.0 : diffSum / count;
    }

    private double average(double[] values) {
        if (values.length == 0) {
            return 0.0;
        }
        double sum = 0.0;
        for (double v : values) {
            sum += v;
        }
        return sum / values.length;
    }

    private int clampScore(int value) {
        return Math.max(0, Math.min(100, value));
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private double round3(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }
}
