package com.stonewu.fusion.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.generation.AsyncOutboxEntity;
import com.stonewu.fusion.entity.generation.GenerationSubmissionEntity;
import com.stonewu.fusion.entity.generation.RemoteGenerationJobEntity;
import com.stonewu.fusion.entity.media.MediaJobEntity;
import com.stonewu.fusion.mapper.generation.AsyncOutboxMapper;
import com.stonewu.fusion.mapper.generation.GenerationSubmissionMapper;
import com.stonewu.fusion.mapper.generation.RemoteGenerationJobMapper;
import com.stonewu.fusion.mapper.media.MediaJobMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.endpoint.web.WebEndpointsSupplier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class OpsObservabilityIT extends ConfigSecuritySupport {
    private static final String URL = "/api/ops/queue-summary";
    private static final String TOKEN = UUID.randomUUID().toString();
    private static final String AUTH = "Bearer " + TOKEN;

    @MockitoBean TaskScheduler scheduler;
    @Autowired ObjectMapper json;
    @Autowired SqlSessionTemplate session;
    @Autowired WebEndpointsSupplier endpoints;
    @Autowired McpProjectCredentials credentials;
    @Autowired GenerationSubmissionMapper submissions;
    @Autowired RemoteGenerationJobMapper remote;
    @Autowired MediaJobMapper media;
    @Autowired AsyncOutboxMapper outbox;
    @Autowired QueryCheck check;

    @DynamicPropertySource
    static void ops(DynamicPropertyRegistry registry) {
        registry.add("afv.ops.readonly-token", () -> TOKEN);
        registry.add("app.project-mcp.enabled", () -> true);
        registry.add("app.mysql.session-time-zone", () -> "+08:00");
    }

    @TestConfiguration
    static class QueryConfig {
        @Bean
        QueryCheck check() {
            return new QueryCheck();
        }
    }

    @Intercepts(@Signature(type = StatementHandler.class, method = "query",
            args = {Statement.class, ResultHandler.class}))
    static class QueryCheck implements Interceptor {
        final AtomicInteger validated = new AtomicInteger();

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            var handler = (StatementHandler) invocation.getTarget();
            String sql = handler.getBoundSql().getSql();
            if (sql.contains("AS timed_out") || sql.contains("AS stalled") || sql.contains("AS overdue")
                    || sql.contains("AS oldest_undelivered_age_seconds") || sql.contains("AS occurred_at")) {
                Statement statement = (Statement) invocation.getArgs()[0];
                assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
                assertThat(statement.getConnection().isReadOnly()).isTrue();
                assertThat(statement.getQueryTimeout()).isBetween(1, 5);
                validated.incrementAndGet();
            }
            return invocation.proceed();
        }
    }

    private ResponseEntity<String> request(HttpMethod method, String path, String auth) {
        var h = new HttpHeaders();
        if (auth != null) {
            h.set("Authorization", auth);
        }
        return http.exchange(path, method, new HttpEntity<>(h), String.class);
    }

    private void headers(ResponseEntity<String> response) {
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(response.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
    }

    @Test
    void onlyStatusIsPublicAndBusinessHealthIsStillProtected() throws Exception {
        assertThat(endpoints.getEndpoints()).extracting(e -> e.getEndpointId().toString()).containsExactly("health");
        var health = request(HttpMethod.GET, "/actuator/health", null);
        assertThat(health.getStatusCode().value()).isEqualTo(200);
        assertThat(json.readTree(health.getBody())).isEqualTo(json.readTree("{\"status\":\"UP\"}"));
        headers(health);
        assertThat(request(HttpMethod.HEAD, "/actuator/health", null).getStatusCode().value()).isEqualTo(200);
        assertThat(request(HttpMethod.POST, "/actuator/health", null).getStatusCode().value()).isEqualTo(405);
        for (String path : List.of("", "/env", "/beans", "/configprops", "/heapdump", "/threaddump",
                "/mappings", "/loggers", "/shutdown", "/metrics", "/flyway", "/liquibase", "/caches",
                "/conditions", "/scheduledtasks", "/health/db", "/health/redis", "/health/liveness")) {
            var denied = request(HttpMethod.GET, "/actuator" + path, null);
            assertThat(denied.getStatusCode().value()).as(path).isEqualTo(403);
            assertThat(denied.getBody()).isNullOrEmpty();
        }
        assertThat(request(HttpMethod.GET, "/api/health", null).getStatusCode().value()).isEqualTo(401);
    }

    @Test
    void rejectsRealBusinessAndMcpSessionsInBothDirections(CapturedOutput output) {
        login();
        var admin = users.getByUsername("wave-admin");
        system.setRegistrationEnabled(true);
        var user = users.register("ops-user", UUID.randomUUID().toString(), "用户");
        String userAuth = "Bearer " + tokens.createToken(user.getId(), user.getUsername(), null).getAccessToken();
        String adminAuth = headers.getFirst("Authorization");
        String mcp = credentials.issue("all", new CanvasActor(admin.getId(), null), "probe", McpProjectCredentials.READ, 3600).token();
        assertThat(request(HttpMethod.GET, "/api/auth/user-info", userAuth).getStatusCode().value()).isEqualTo(200);
        assertThat(request(HttpMethod.GET, SYSTEM, adminAuth).getStatusCode().value()).isEqualTo(200);
        for (String auth : new String[]{null, userAuth, adminAuth, "Bearer " + mcp, "Basic " + TOKEN,
                "Bearer wrong", "Bearer eyJhbGciOiJIUzI1NiJ9.eyJyb2xlIjoiYWRtaW4ifQ.invalid"}) {
            var denied = request(HttpMethod.GET, URL, auth);
            assertThat(denied.getStatusCode().value()).isEqualTo(401);
            assertThat(denied.getHeaders().getFirst("WWW-Authenticate")).isEqualTo("Bearer realm=\"ops-readonly\"");
            assertThat(denied.getBody()).isNullOrEmpty();
            headers(denied);
        }
        for (String path : List.of("/api/auth/user-info", "/api/system/user/page", SYSTEM, API, "/api/mcp",
                "/api/ops/unknown", "/actuator/env")) {
            assertThat(request(HttpMethod.GET, path, AUTH).getStatusCode().value()).as(path).isIn(401, 403);
        }
        for (var method : List.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE)) {
            var denied = request(method, URL, AUTH);
            assertThat(denied.getStatusCode().value()).isEqualTo(405);
            assertThat(denied.getBody()).isNullOrEmpty();
            headers(denied);
        }
        assertThat(request(HttpMethod.HEAD, URL, AUTH).getStatusCode().value()).isEqualTo(200);
        assertThat(output.getAll()).doesNotContain(TOKEN, TOKEN.substring(0, 12), TOKEN.substring(24));
    }

    private JsonNode snapshot() throws Exception {
        int before = check.validated.get();
        var response = request(HttpMethod.GET, URL, AUTH);
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
        headers(response);
        assertThat(response.getHeaders().getPragma()).isEqualTo("no-cache");
        assertThat(check.validated.get() - before).isEqualTo(6);
        var body = json.readTree(response.getBody());
        assertThat(body.size()).isEqualTo(6);
        assertThat(body.required("schema_version").asText()).isEqualTo("1.0");
        assertThat(body.required("service").asText()).isEqualTo("ai-fusion-video");
        assertThat(Instant.parse(body.required("checked_at").asText())).isBeforeOrEqualTo(Instant.now());
        assertThat(body.required("health")).isEqualTo(json.readTree("""
                {"status":"UP","database":"UP","redis":"UP"}
                """));
        assertThat(body.required("queues").size()).isEqualTo(5);
        assertThat(body.toString()).doesNotContain(":null", "NaN", "Infinity", TOKEN, "leak");
        return body;
    }

    @Test
    void utcLeaseDeadlinesStallsAndBoundedErrorsOnShanghaiSession() throws Exception {
        assertThat(session.<String>selectOne("opsSessionCheck.zone")).isEqualTo("+08:00");
        JsonNode empty = snapshot();
        assertThat(empty.required("recent_errors").isArray()).isTrue();
        assertThat(empty.required("recent_errors")).isEmpty();
        for (var queue : empty.required("queues")) {
            queue.fields().forEachRemaining(field -> {
                if (field.getKey().startsWith("by_")) {
                    assertThat(field.getValue().isObject()).isTrue();
                    assertThat(field.getValue()).isEmpty();
                } else {
                    assertThat(field.getValue().isIntegralNumber()).isTrue();
                    assertThat(field.getValue().asLong()).isEqualTo(field.getKey().equals("stalled_threshold_seconds")
                            ? 7200L : 0L);
                }
            });
        }
        var now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        var past = now.minusSeconds(15);
        var future = now.plusSeconds(15);
        submission(1, "QUEUED", past.minusHours(2));
        submission(2, "RUNNING", future.minusHours(2));
        submission(3, "SUCCEEDED", past.minusDays(1));
        submission(4, "CANCEL_REQUESTED", past.minusDays(1));
        job(1, "RUNNING", true, past, 1, now.minusSeconds(1));
        job(2, "RUNNING", true, future, 0, now);
        job(3, "FAILED", false, past, 4, now);
        job(4, "UNKNOWN_SUBMISSION", false, past, 1, now);
        job(5, "UNKNOWN_SUBMISSION", true, past, 1, now);
        item("a", "RUNNING", past, now.minusSeconds(3), "超时 Bearer leak");
        item("b", "RUNNING", future, now, " \t\n");
        item("c", "SUCCEEDED", past, now, null);
        event("PENDING", 3, now.minusSeconds(2).plusSeconds(8), "校验码：123456");
        event("PENDING", 2, past, null);
        event("DELIVERED", 4, past, null);
        JsonNode populated = snapshot();
        assertThat(populated.required("queues")).isEqualTo(json.readTree("""
                {"afv_media_job":{"total":3,"by_status":{"RUNNING":2,"SUCCEEDED":1},
                  "by_kind_status":{"MEDIA_PREVIEW":{"RUNNING":1},"SOURCE_IMPORT":{"RUNNING":1,"SUCCEEDED":1}},
                  "error_non_empty_count":1,"expired_lease_count":1,"timed_out_count":1},
                 "afv_remote_generation_job":{"total":5,"by_state":{"RUNNING":2,"FAILED":1,"UNKNOWN_SUBMISSION":2},
                  "permit_held_count":3,"timed_out_count":2,"expired_lease_count":1,
                  "consecutive_errors_active_count":2,"consecutive_errors_total_count":4},
                 "afv_generation_submission":{"total":4,
                  "by_state":{"QUEUED":1,"RUNNING":1,"SUCCEEDED":1,"CANCEL_REQUESTED":1},
                  "stalled_count":2,"stalled_threshold_seconds":7200},
                 "afv_event_outbox":{"pending_count":0,"dead_letter_count":0,"oldest_undelivered_age_seconds":0},
                 "afv_async_outbox":{"total":3,"by_state":{"PENDING":2,"DELIVERED":1},
                  "pending_count":2,"high_attempt_active_count":1,"overdue_pending_count":1}}
                """));
        var errors = populated.required("recent_errors");
        assertThat(errors.size()).isEqualTo(3);
        String[] sources = {"afv_remote_generation_job", "afv_async_outbox", "afv_media_job"};
        for (int i = 0; i < sources.length; i++) {
            var error = errors.get(i);
            assertThat(error.size()).isEqualTo(6);
            assertThat(error.required("source_table").asText()).isEqualTo(sources[i]);
            assertThat(error.required("job_id").isTextual()).isTrue();
            assertThat(error.required("state").asText()).isNotBlank();
            assertThat(error.required("error_code").asText()).isEqualTo(i == 0 ? "[已脱敏]" : "");
            assertThat(error.required("message").asText()).contains("[已脱敏]").doesNotContain("123456");
            assertThat(error.required("occurred_at").asText()).isEqualTo(now.minusSeconds(i + 1)
                    .toInstant(ZoneOffset.UTC).toString());
        }
        for (int i = 0; i < 24; i++) {
            item("extra" + i, "FAILED", past, now.minusMinutes(i + 1), "失败");
        }
        var top = snapshot().required("recent_errors");
        assertThat(top.size()).isEqualTo(20);
        assertThat(top.get(0)).isEqualTo(errors.get(0));
        assertThat(top.get(19).required("job_id").asText()).isEqualTo("extra16");
    }

    private void submission(long id, String state, LocalDateTime updated) {
        submissions.insert(GenerationSubmissionEntity.builder().id("s" + id).requestId("r" + id)
                .scopeKey("scope").requestHash("hash").kind("IMAGE").taskId(id).publicTaskId("t" + id)
                .actorUserId(1L).contextJson("{}").modelSnapshotJson("{}").apiConfigId(1L).apiConfigHash("hash")
                .state(state).createdAt(updated).updatedAt(updated).build());
    }

    private void job(int id, String state, boolean held, LocalDateTime due, int count, LocalDateTime updated) {
        remote.insert(RemoteGenerationJobEntity.builder().id("job" + id).submissionId("s1").itemIndex(id)
                .itemId((long) id).modelId(1L).actorUserId(1L).state(state).phase(held ? "POLLING" : "FINISHED")
                .inputJson("{}").permitHeld(held).leaseUntil(due).nextPollAt(due).deadlineAt(due)
                .consecutiveErrors(count).errorCode(id == 1 ? "sk-leak" : null)
                .errorMessage(id == 1 ? "请求失败 enc:v1:leak " + TOKEN : null)
                .createdAt(updated).updatedAt(updated).build());
    }

    private void item(String id, String state, LocalDateTime due, LocalDateTime updated, String error) {
        var item = new MediaJobEntity();
        item.setId(id);
        item.setKind(id.equals("a") ? "MEDIA_PREVIEW" : "SOURCE_IMPORT");
        item.setActorUserId(1L);
        item.setRequestId(id);
        item.setRequestHash("hash");
        item.setContextJson("{}");
        item.setInputJson("{}");
        item.setCheckpointJson("{}");
        item.setStatus(state);
        item.setErrorMsg(error);
        item.setLeaseUntil(due);
        item.setDeadlineAt(due);
        item.setNextRunAt(due);
        item.setCreatedAt(updated);
        item.setUpdatedAt(updated);
        media.insert(item);
    }

    private void event(String state, int attempts, LocalDateTime next, String error) {
        var event = new AsyncOutboxEntity();
        event.setEventKey("key" + attempts);
        event.setEventType("GENERATION_CHANGED");
        event.setAggregateId("s1");
        event.setPayloadJson("{}");
        event.setState(state);
        event.setAttempts(attempts);
        event.setNextAttemptAt(next);
        event.setLastError(error);
        event.setCreatedAt(next.minusDays(1));
        outbox.insert(event);
    }
}
