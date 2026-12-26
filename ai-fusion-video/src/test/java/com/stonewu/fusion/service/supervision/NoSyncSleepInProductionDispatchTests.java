package com.stonewu.fusion.service.supervision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NoSyncSleepInProductionDispatchTests {
    @Test
    void workersMustYieldInsteadOfOccupyingAThreadBetweenAttempts() throws IOException {
        var sleep = Pattern.compile("Thread\\s*\\.\\s*sleep\\s*[(]");
        try (var files = Files.walk(Path.of("src/main/java"))) {
            for (var file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                assertThat(sleep.matcher(Files.readString(file)).find()).as(file.toString()).isFalse();
            }
        }
    }
}
