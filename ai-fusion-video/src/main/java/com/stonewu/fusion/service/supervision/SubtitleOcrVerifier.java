package com.stonewu.fusion.service.supervision;

import java.nio.file.Path;

public interface SubtitleOcrVerifier {
    record Reading(String text, double confidence) {
    }

    enum Verdict {
        PASS, FAIL, DEGRADED_BLOCKED
    }

    Verdict verifyBurned(Path video, long atMs, BoundedSelfHealService.Region region, String expected);

    Reading read(Path video, long atMs, BoundedSelfHealService.Region region);
}
