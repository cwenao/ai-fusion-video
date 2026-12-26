package com.stonewu.fusion.service.supervision;

import java.nio.file.Path;

public interface SubtitleOcrVerifier {
    record Reading(String text, double confidence) {
    }

    Reading read(Path video, long atMs, BoundedSelfHealService.Region region);
}
