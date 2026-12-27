package com.stonewu.fusion.ops;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OpsBoundaryTests {
    @Test
    void onlyFiveQueueTablesAndNoBusinessServicesOrWriteStatements() throws IOException {
        var tables = Pattern.compile("\\b(?:from|join)\\s+([^\\s]+)");
        for (String dir : List.of("src/main/java/com/stonewu/fusion/ops", "src/main/resources/mapper/ops")) {
            try (var files = Files.walk(Path.of(dir))) {
                var sources = files.filter(Files::isRegularFile).toList();
                assertThat(sources).isNotEmpty();
                for (var path : sources) {
                    String source = Files.readString(path).toLowerCase(Locale.ROOT);
                    assertThat(source).as(path.toString()).doesNotContain("afv_api_config", "afv_system_config",
                            "afv_orca_channel", "afv_external_approver_binding", "payload_json", "afv_storage_config", "afv_event_subscription", "sys_user", "verification_code",
                            "mcp_credential", "com.stonewu.fusion.service.", "com.stonewu.fusion.mapper.",
                            "com.stonewu.fusion.entity.", "com.stonewu.fusion.security.", "java.sql.",
                            "jdbctemplate", "@select(", "@insert(", "@update(", "@delete(");
                    if (path.toString().endsWith(".xml")) {
                        assertThat(source).doesNotContain("<update", "<insert", "<delete", "for update", "${");
                        var matches = tables.matcher(source);
                        int references = 0;
                        while (matches.find()) {
                            assertThat(matches.group(1)).isIn("afv_media_job", "afv_remote_generation_job",
                                    "afv_generation_submission", "afv_async_outbox", "afv_event_outbox");
                            references++;
                        }
                        assertThat(references).isPositive();
                    }
                }
            }
        }
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void dependencyAndQueryFailuresHideDiagnostics(CapturedOutput logs) {
        String secret = UUID.randomUUID().toString();
        var endpoint = mock(HealthEndpoint.class);
        var queries = mock(QueueService.class);
        var controller = new OpsController(endpoint, queries);
        when(endpoint.healthForPath("db")).thenThrow(new IllegalStateException(secret)).thenReturn(Health.up().build());
        when(endpoint.healthForPath("redis")).thenThrow(new IllegalStateException(secret));
        var failed = controller.summary();
        assertThat(failed.getStatusCode().value()).isEqualTo(503);
        assertThat(failed.getBody()).isEqualTo(new OpsController.Unavailable(new QueueSummary.Health("DOWN", "DOWN", "DOWN")));
        verifyNoInteractions(queries);
        when(queries.snapshot(any())).thenThrow(new IllegalStateException(secret));
        var timedOut = controller.summary();
        assertThat(timedOut.getStatusCode().value()).isEqualTo(503);
        assertThat(timedOut.getBody()).isEqualTo(new OpsController.Unavailable(new QueueSummary.Health("DOWN", "UP", "DOWN")));
        assertThat(logs.getAll()).doesNotContain(secret);
    }
}
