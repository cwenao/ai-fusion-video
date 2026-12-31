package com.stonewu.fusion.service.supervision;

import java.util.List;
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

    private static String normalize(String text) {
        return text.replaceAll("[\\p{P}\\p{Z}\\s]+", "").toLowerCase(Locale.ROOT);
    }

    public static DeliveryQuality dialogue(String expected, Optional<String> speech, SubtitleOcrVerifier.Reading ocr) {
        String target = normalize(expected);
        if (ocr.confidence() == 0 && ocr.text().isBlank() && speech.isPresent()
                || ocr.confidence() >= 0.85 && !target.equals(normalize(ocr.text()))) {
            return HARD_RED_SUBTITLE_DEFECT;
        }
        if (speech.isPresent() && !target.equals(normalize(speech.get()))) {
            return HARD_RED_IDENTITY_OR_VOICE_MISMATCH;
        }
        if (speech.isEmpty() || !(ocr.confidence() >= 0.85)) {
            return QC_UNVERIFIED_DEGRADED;
        }
        return PASS;
    }
}
