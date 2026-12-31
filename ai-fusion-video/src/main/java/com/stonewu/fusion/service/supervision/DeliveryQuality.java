package com.stonewu.fusion.service.supervision;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;
import java.util.Locale;
import java.util.Optional;

public enum DeliveryQuality {
    HARD_RED_MISSING_SHOT,
    HARD_RED_BLACK_OR_SILENT,
    HARD_RED_SUBTITLE_DEFECT,
    HARD_RED_IDENTITY_OR_VOICE_MISMATCH,
    HARD_RED_COMPLIANCE_VIOLATION,
    SOFT_YELLOW_AESTHETIC,
    QC_UNVERIFIED_DEGRADED,
    PASS;

    public static DeliveryQuality classify(String code) {
        return switch (code) {
            case "MISSING_VIDEO_TRACK", "MISSING_SHOT", "HARD_RED_MISSING_SHOT" -> HARD_RED_MISSING_SHOT;
            case "BLACK_SCREEN_DETECTED", "MISSING_AUDIO_TRACK", "SILENCE_ANOMALY",
                    "HARD_RED_BLACK_OR_SILENT" -> HARD_RED_BLACK_OR_SILENT;
            case "SUBTITLE_OCR_MISMATCH", "SUBTITLE_ALIGNMENT_ERROR", "SUBTITLE_CLIPPED", "MISSING_SUBTITLE",
                    "HARD_RED_SUBTITLE_DEFECT" -> HARD_RED_SUBTITLE_DEFECT;
            case "FACE_MISMATCH", "VOICE_MISMATCH", "IDENTITY_BLEED", "ASR_MISMATCH", "characterConsistency",
                    "HARD_RED_IDENTITY_OR_VOICE_MISMATCH" -> HARD_RED_IDENTITY_OR_VOICE_MISMATCH;
            case "CSO_VETO", "HEALTH_VIOLATION", "COMPLIANCE_VIOLATION",
                    "HARD_RED_COMPLIANCE_VIOLATION" -> HARD_RED_COMPLIANCE_VIOLATION;
            case "sceneLightingContinuity", "framingCameraAdherence", "PACING_SUGGESTION",
                    "SOFT_YELLOW_AESTHETIC" -> SOFT_YELLOW_AESTHETIC;
            default -> QC_UNVERIFIED_DEGRADED;
        };
    }

    public static DeliveryQuality assess(List<String> findings) {
        if (findings.isEmpty()) {
            return PASS;
        }
        var grades = findings.stream().map(DeliveryQuality::classify).toList();
        return grades.stream().filter(DeliveryQuality::hard).findFirst().orElse(
                grades.contains(QC_UNVERIFIED_DEGRADED) ? QC_UNVERIFIED_DEGRADED : SOFT_YELLOW_AESTHETIC);
    }

    public boolean hard() {
        return name().startsWith("HARD_RED_");
    }

    static final double OCR_CONFIDENCE = 0.70;
    private static final Pattern DAY = Pattern.compile("前天|昨天|今天|明天|后天");

    static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[\\p{P}\\p{Z}\\s]+", "");
    }

    // 逐码点计算编辑距离，滚动保留一行，先排除长度差已超过预算的外部结果。
    private static boolean matches(String expected, String actual, double threshold) {
        if (actual.isEmpty() || expected.isEmpty()) {
            return false;
        }
        if (expected.equals(actual)) {
            return true;
        }
        int[] left = expected.codePoints().toArray();
        int[] right = actual.codePoints().toArray();
        int size = Math.max(left.length, right.length);
        if (left.length <= 3 || 1.0 - Math.abs(left.length - right.length) / (double) size < threshold) {
            return false;
        }
        int[] row = new int[right.length + 1];
        for (int j = 1; j < row.length; j++) {
            row[j] = j;
        }
        for (int i = 1; i <= left.length; i++) {
            int diagonal = row[0];
            row[0] = i;
            for (int j = 1; j <= right.length; j++) {
                int above = row[j];
                int substitute = diagonal + (left[i - 1] == right[j - 1] ? 0 : 1);
                row[j] = Math.min(substitute, 1 + Math.min(above, row[j - 1]));
                diagonal = above;
            }
        }
        return 1.0 - row[right.length] / (double) size >= threshold;
    }

    private static boolean subtitleMatches(String target, String observed) {
        if (!matches(target, observed, .85)) {
            return false;
        }
        // 完整前缀缺尾和明确换日属于实际字幕缺陷，长句整体高相似度不能覆盖。
        if (observed.length() < target.length() && target.startsWith(observed)) {
            return false;
        }
        return DAY.matcher(target).results().map(m -> m.group()).toList()
                .equals(DAY.matcher(observed).results().map(m -> m.group()).toList());
    }

    public static DeliveryQuality dialogue(String expected, Optional<String> speech, SubtitleOcrVerifier.Reading ocr) {
        if (speech.isEmpty() || !Double.isFinite(ocr.confidence()) || ocr.confidence() < 0) {
            return QC_UNVERIFIED_DEGRADED;
        }
        String target = normalize(expected);
        if (ocr.confidence() < OCR_CONFIDENCE || !subtitleMatches(target, normalize(ocr.text()))) {
            return HARD_RED_SUBTITLE_DEFECT;
        }
        if (!matches(target, normalize(speech.get()), .80)) {
            return HARD_RED_IDENTITY_OR_VOICE_MISMATCH;
        }
        return PASS;
    }
}
