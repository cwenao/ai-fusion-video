package com.stonewu.fusion.service.supervision;

import java.nio.file.Path;
import java.util.Optional;

public interface AsrTranscriptVerifier {
    Optional<String> transcribe(Path media, long startMs, long durationMs);
}
