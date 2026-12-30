package com.stonewu.fusion.integration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class SupervisionScopeMigrationIT {
    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.6");

    @Test
    void upgradePreservesLegacyReceiptsWithoutGrantingOwnership() throws Exception {
        var old = flyway().target("1.1.4.4.17").load();
        old.migrate();
        assertThat(old.info().current().getVersion().getVersion()).isEqualTo("1.1.4.4.17");
        sql("""
                INSERT INTO afv_target_lease (project_id, target_kind, target_id, lease_token, holder_id,
                                              acquired_at, expires_at) VALUES (1,'shot',1,UUID(),'worker',NOW(),NOW());
                INSERT INTO afv_idempotency_ledger (project_id, actor_id, operation_code, request_id,
                                                    request_fingerprint, receipt_json)
                VALUES (1,7,'generate','same',REPEAT('a',64),'{}');
                INSERT INTO afv_agent_workbench_session (project_id, stage_code, scope_target_key, holder_id,
                                                         curated_tool_names_json, gate_checklist_json)
                VALUES (1,'VIDEO_PROMPT','SHOT:1','worker','[]','[]');
                """);
        var current = flyway().load();
        var result = current.migrate();
        assertThat(result.migrations).extracting(migration -> migration.version)
                .containsExactly("1.1.4.4.18", "1.1.4.4.19", "1.1.4.4.20", "1.1.4.4.21",
                        "1.1.4.4.22", "1.1.4.4.23", "1.1.4.4.24", "1.1.4.4.25", "1.1.4.4.26", "1.1.4.4.27", "1.1.4.4.28", "1.1.4.4.29", "1.1.4.4.30", "1.1.4.4.31", "1.1.4.4.32", "1.1.4.4.33",
                        "1.1.4.4.34");
        assertThat(result.warnings).isEmpty();
        current.validate();
        assertThat(sql("""
                SELECT principal_key FROM afv_target_lease;
                SELECT principal_key, status, receipt_json, updated_at IS NOT NULL FROM afv_idempotency_ledger;
                SELECT principal_key FROM afv_agent_workbench_session;
                """)).isEqualTo("legacy:lease:1\nlegacy:actor:7\tACCEPTED\t{}\t1\nlegacy:session:1");
    }

    private String sql(String statement) throws Exception {
        var result = MYSQL.execInContainer("sh", "-c",
                "MYSQL_PWD=\"$MYSQL_PASSWORD\" mysql -u\"$MYSQL_USER\" -N -B \"$MYSQL_DATABASE\" -e \"$1\"",
                "mysql", statement);
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        return result.getStdout().strip();
    }

    private FluentConfiguration flyway() {
        return Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
    }
}
