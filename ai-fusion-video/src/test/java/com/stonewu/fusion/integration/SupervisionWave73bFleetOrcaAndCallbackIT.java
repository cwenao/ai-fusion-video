package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.entity.supervision.director.ExternalDelivery;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.mapper.supervision.director.ExternalDeliveryMapper;
import com.stonewu.fusion.mapper.supervision.director.ReshootFreezeMapper;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.EpisodeScheduleCircuitBreakerService.Plan;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.net.*;
import java.net.http.*;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;

@TestPropertySource(properties = "app.supervision.orca.poll-ms=3600000")
class SupervisionWave73bFleetOrcaAndCallbackIT extends SupervisionWave72Support {
    @Autowired DecisionInboxMapper decisions;
    @Autowired ProviderCallbackDedupeMapper receipts;
    @Autowired ExternalDeliveryMapper deliveries;
    @Autowired ChargeLedgerService charges;
    @Autowired ChargeReservationMapper orders;
    @Autowired GlobalBudgetPolicyMapper global;
    @Autowired ProjectBudgetMapper pools;
    @Autowired OrcaApprovalBridge bridge;
    @Autowired ReshootFreezeMapper freezes;
    @Autowired SelfHealCandidateMapper candidates;
    @Autowired RunEpochService epochs;
    @Autowired ReshootPlanService plans;

    String base() {
        return "/api/supervision/projects/" + f.project();
    }

    JsonNode get(String url) throws Exception {
        var response = rawRequest(jwt(owner), "GET", url, Map.of());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return mapper.readTree(response.body()).required("data");
    }

    @Test
    void missingHeadersStopBeforePersistence() throws Exception {
        long before = receipts.selectCount(null);
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/generation/callbacks/api-1"))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{}")).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(403);
        assertThat(response.body()).contains("供应商回调校验失败");
        var empty = HttpRequest.newBuilder(request.uri()).POST(HttpRequest.BodyPublishers.noBody()).build();
        assertThat(HttpClient.newHttpClient().send(empty, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
        assertThat(receipts.selectCount(null)).isEqualTo(before);
        var missing = rawRequest(jwt(owner), "GET", "/api/production/v1/projects/" + f.project()
                + "/editor-objects/123/content", Map.of());
        assertThat(missing.statusCode()).as(missing.body()).isEqualTo(400);
    }

    private DecisionInboxEntity pending(long project, long shot, String category, String fault, int units) {
        var row = DecisionInboxEntity.builder().projectId(project).category(category).decisionType("MILESTONE_LOCK")
                .title(fault).summary("审阅 " + fault).status("PENDING").targetKind("shot").targetId(shot)
                .requestedBy(owner.getId()).requesterRole("SYSTEM").targetVersion(0).version(0)
                .dependencyDigest("f".repeat(64)).requestedBudgetUnits(units)
                .evidenceJson("{\"faultCode\":\"" + fault + "\",\"thumbnailUrl\":\"/api/media-content/test\","
                        + "\"evidenceGrade\":\"" + ("LOW".equals(fault) ? "HEURISTIC_DEGRADED" : "REAL") + "\"}")
                .createTime(LocalDateTime.now()).updateTime(LocalDateTime.now()).build();
        decisions.insert(row);
        return row;
    }

    @Test
    void fleetFiltersBeforeGroupingAndKeepsEvidenceAndSlack() throws Exception {
        var other = fixture(user(), 2);
        var peer = fixture(owner, 3);
        var clip = video(2);
        var shot = shot(f, 1, clip);
        long id = shot.getId();
        pending(other.project(), 1, "EPISODE_CUT", "PRIVATE", 9999);
        pending(peer.project(), 1, "EPISODE_CUT", "ROOT", 8);
        pending(f.project(), id, "EPISODE_CUT", "ROOT", 10);
        pending(f.project(), id, "EPISODE_CUT", "LOW", 0);
        pending(f.project(), id, "EPISODE_CUT", "FROZEN_UNKNOWN_CHARGE", 0);
        pending(f.project(), id, "EPISODE_CUT", "COMPLIANCE_VETO", 0);
        pending(f.project(), id, "EPISODE_CUT", "OTHER", 17);
        var plan = new Plan(LocalDateTime.now().plusDays(1), 0.95, 500, 500, List.of());
        epochs.control(f.project(), run, "schedule", new RunEpochService.Change(1, null, null, plan, null), owner.getId());
        var overview = get("/api/supervision/fleet/overview");
        assertThat(overview.toString()).doesNotContain("PRIVATE");
        assertThat(overview.path("globalBudget").isNull() || overview.path("globalBudget").isMissingNode()).isTrue();
        assertThat(overview.path("projects").size()).isEqualTo(2);
        var groups = overview.path("groups");
        assertThat(groups.at("/0/risk/tier").asInt(-1)).isZero();
        assertThat(groups.at("/1/risk/tier").asInt()).isOne();
        assertThat(groups.at("/2/risk/tier").asInt()).isEqualTo(2);
        assertThat(groups.at("/3/count").asInt()).isEqualTo(2);
        assertThat(groups.at("/3/risk/costImpact").asInt()).isEqualTo(18);
        assertThat(groups.at("/3/risk/slackSeconds").asLong()).isPositive();
        var bootstrap = get(base() + "/director/bootstrap");
        assertThat(bootstrap.at("/cards/0/items/0/summary").asText()).contains("COMPLIANCE_VETO");
        assertThat(bootstrap.at("/cards/2/items/0/evidenceGrade").asText()).isEqualTo("DEGRADED");
        assertThat(bootstrap.at("/cards/2/items/0/thumbnailUrl").asText()).endsWith("/test");
        assertThat(bootstrap.at("/cards/2/items/0/evidence/faultCode").asText()).isEqualTo("LOW");
        assertThat(bootstrap.at("/cards/3/items/0/title").asText()).isEqualTo("OTHER");
        for (int round : List.of(1, 2)) {
            var candidate = new SelfHealCandidate();
            candidate.setProjectId(f.project());
            candidate.setEpisodeId(f.episode());
            candidate.setShotId(id);
            candidate.setShotVersion(0);
            candidate.setRunId(run);
            candidate.setRunEpoch(1L);
            candidate.setRequestId(UUID.randomUUID().toString());
            candidate.setRequestDigest("a".repeat(64));
            candidate.setFaultCode("LOW");
            candidate.setTimecodeStartMs(0L);
            candidate.setTimecodeEndMs(200L);
            candidate.setRegionJson("[]");
            candidate.setDependenciesJson("[]");
            candidate.setAllowedJson("[\"COLOR\"]");
            candidate.setEvidenceGrade("HEURISTIC_DEGRADED");
            candidate.setStatus(round == 1 ? "RETRY_ALLOWED" : "LIMIT_REACHED");
            candidate.setComparisonJson("{\"checks\":{\"previous\":\"PASS\"}}");
            candidate.setAttempt(round);
            candidates.insert(candidate);
        }
        String path = base() + "/self-heal/candidates/shot:" + id + "/history";
        var attempts = get(path);
        assertThat(attempts.at("/0/comparison/checks/previous").asText()).isEqualTo("PASS");
        assertThat(attempts.at("/1/status").asText()).isEqualTo("LIMIT_REACHED");
        assertThat(rawRequest(jwt(user()), "GET", path, Map.of()).statusCode()).isEqualTo(403);
    }

    @Test
    void jointReservationCannotOversellAndRollsBackRejectedPools() throws Exception {
        var second = fixture(owner, 2);
        String path = "/api/supervision/fleet/budget";
        var limit = Map.of("maxUnits", global.consumed() + 21);
        assertThat(rawRequest(jwt(owner), "PUT", path, limit).statusCode()).isEqualTo(403);
        String auth = admin();
        assertThat(rawRequest(auth, "PUT", path, limit).statusCode()).isEqualTo(200);
        try (var workers = Executors.newFixedThreadPool(12)) {
            var barrier = new CyclicBarrier(12);
            var futures = new ArrayList<Future<String>>();
            for (int i = 0; i < 12; i++) {
                long project = i % 2 == 0 ? f.project() : second.project();
                futures.add(workers.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    String key = UUID.randomUUID().toString();
                    try {
                        return charges.reserve(new ChargeLedgerService.Intent(project, null, null, key,
                                "shot:" + key, "VIDEO", 7, owner.getId()), null).getStatus();
                    } catch (SupervisionException e) {
                        assertThat(e.getCode()).isEqualTo(409);
                        return e.getErrorCode();
                    }
                }));
            }
            var outcomes = new ArrayList<String>();
            for (var future : futures) {
                outcomes.add(future.get(20, TimeUnit.SECONDS));
            }
            assertThat(Collections.frequency(outcomes, "RESERVED")).isEqualTo(3);
            assertThat(Collections.frequency(outcomes, "GLOBAL_BUDGET_EXCEEDED")).isEqualTo(9);
            assertThat(global.consumed()).isEqualTo(limit.get("maxUnits"));
            assertThat(orders.selectCount(Wrappers.<ChargeReservation>lambdaQuery()
                    .in(ChargeReservation::getProjectId, f.project(), second.project()))).isEqualTo(3);
        } finally {
            global.deleteById(1L);
        }
        long before = global.consumed();
        assertThatThrownBy(() -> charges.reserve(new ChargeLedgerService.Intent(f.project(), null, null,
                UUID.randomUUID().toString(), "shot:1", "VIDEO", 20001, owner.getId()), null))
                .isInstanceOf(SupervisionException.class);
        assertThat(global.consumed()).isEqualTo(before);
    }

    @Test
    void impactReadOnlyStaleOverrideAndRealSamples() throws Exception {
        var videos = List.of(video(2), video(2));
        var shot = shot(f, 1, videos.getFirst());
        for (int i = 2; i <= 4; i++) {
            shot(f, i, videos.getFirst());
        }
        long before = freezes.selectCount(null);
        long poolsBefore = pools.selectCount(null);
        var source = new ReshootPlanService.Source("global", f.project(), run, 1);
        var impact = plans.preview(f.project(), source);
        assertThat(impact.representativeRequired()).isTrue();
        assertThat(freezes.selectCount(null)).isEqualTo(before);
        assertThat(pools.selectCount(null)).isEqualTo(poolsBefore);
        var item = impact.affectedShots().stream().filter(i -> i.shotId().equals(shot.getId())).findFirst().orElseThrow();
        var file = Files.createTempFile(tempDir, "sound-", ".m4a");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "sine=duration=2", "-c:a", "aac", file.toString()), 20);
        var audio = mediaHelper.ingestGuide(f.project(), file, "sound.m4a", "audio/mp4", "sound", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.AUDIO).id();
        var samples = videos.stream().map(v -> new RepresentativeTrialService.Sample(v, audio)).toList();
        for (var mode : RepresentativeTrialService.Mode.values()) {
            var request = new RepresentativeTrialService.Request(UUID.randomUUID().toString(), source, item.shotId(),
                    item.targetVersion(), item.dependencyDigest(), null, mode,
                    mode == RepresentativeTrialService.Mode.REAL_TRIAL ? samples : null);
            var result = restPost(jwt(owner), base() + "/tournaments/representative", request).path("data");
            assertThat(result.path("trialMode").asText()).isEqualTo(mode.name());
            assertThat(result.at("/candidates/0/audioUrl").asText()).startsWith("/api/media-content/");
            assertThat(result.at("/candidates/0/actualUnits").asInt(-1)).isZero();
        }
        assertThat(orders.selectCount(Wrappers.<ChargeReservation>lambdaQuery()
                .eq(ChargeReservation::getProjectId, f.project()))).isZero();
        var target = Map.of("targetKind", "shot", "targetId", shot.getId(), "targetVersion", item.targetVersion());
        var preview = restPost(jwt(owner), base() + "/overrides/preview", target).path("data");
        lock(f, "shot", shot.getId(), owner);
        var denied = rawPost(jwt(owner), base() + "/overrides/confirm", Map.of("target", target,
                "previewDigest", preview.path("previewDigest")));
        assertThat(denied.statusCode()).as(denied.body()).isEqualTo(409);
    }

    @Test
    void retryIsFencedAndEscalatesWithSseAndSingleSmallImage() throws Exception {
        var responses = new AtomicInteger(503);
        var payloads = new CopyOnWriteArrayList<JsonNode>();
        var keys = new CopyOnWriteArrayList<String>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/approval", exchange -> {
            try (exchange) {
                keys.add(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
                payloads.add(mapper.readTree(exchange.getRequestBody()));
                exchange.sendResponseHeaders(responses.get(), -1);
            }
        });
        server.start();
        var url = "http://127.0.0.1:" + server.getAddress().getPort() + "/approval";
        var secret = UUID.randomUUID().toString();
        var input = Map.of("targetUrl", url, "secretKey", secret, "enabled", true);
        var path = base() + "/external-approvals/channel";
        assertThat(rawRequest(jwt(owner), "PUT", path, input).statusCode()).isEqualTo(403);
        var auth = admin();
        assertThat(rawRequest(auth, "PUT", path, Map.of("targetUrl", "http://169.254.169.254/",
                "secretKey", secret, "enabled", true)).statusCode()).isEqualTo(400);
        assertThat(rawRequest(auth, "PUT", path, input).statusCode()).isEqualTo(200);
        assertThat(get(path).toString()).doesNotContain(secret, "enc:v1:").contains("secretConfigured");
        var shot = shot(f, 1, video(2));
        var item = pending(f.project(), shot.getId(), "EPISODE_CUT", "LOW", 9);
        pending(f.project(), shot.getId(), "LOCKED_OVERRIDE", "FORBIDDEN", 0);
        bridge.dispatch();
        assertThat(payloads).hasSize(1);
        var card = payloads.getFirst();
        assertThat(card.path("deepLink").asText()).contains("decisionId=" + item.getId(), "compareTarget=");
        assertThat(card.path("thumbnail").asText()).startsWith("data:image/jpeg;base64,").hasSizeLessThanOrEqualTo(81920);
        assertThat(card.path("costImpact").asInt()).isEqualTo(9);
        assertThat(card.path("evidenceGrade").asText()).isEqualTo("DEGRADED");
        var row = deliveries.selectOne(Wrappers.<ExternalDelivery>lambdaQuery().eq(ExternalDelivery::getDecisionId, item.getId()));
        assertThat(row.getStatus()).isEqualTo("FAILED");
        assertThat(row.getNextRetryAt()).isAfter(LocalDateTime.now());
        bridge.retry(row.getId());
        assertThat(payloads).hasSize(1);
        row.setNextRetryAt(LocalDateTime.now().minusSeconds(1));
        deliveries.updateById(row);
        responses.set(200);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> bridge.retry(row.getId()));
            var b = pool.submit(() -> bridge.retry(row.getId()));
            a.get(30, TimeUnit.SECONDS);
            b.get(30, TimeUnit.SECONDS);
        }
        assertThat(keys).containsExactly(row.getId().toString(), row.getId().toString());
        assertThat(deliveries.selectById(row.getId()).getStatus()).isEqualTo("DELIVERED");
        row.setStatus("SENDING");
        row.setSendingStartedAt(LocalDateTime.now().minusMinutes(6));
        deliveries.updateById(row);
        bridge.dispatch();
        assertThat(deliveries.selectById(row.getId()).getStatus()).isEqualTo("DELIVERED");
        row.setMaxAttempts(2);
        deliveries.updateById(row);
        responses.set(503);
        bridge.retry(row.getId());
        assertThat(deliveries.selectById(row.getId()).getStatus()).isEqualTo("ESCALATED");
        assertThat(countEvents(f.project(), "EXTERNAL_DELIVERY_ESCALATED")).isOne();
        assertThat(countEvents(f.project(), "EXTERNAL_DELIVERY_STATUS_CHANGED")).isPositive();
        assertThat(get(base() + "/director/decisions").toString()).contains("ESCALATED");
    }

    @Test
    void allL3KindsAndNeverOverride() throws Exception {
        var kinds = new CopyOnWriteArrayList<String>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/approval", exchange -> {
            try (exchange) {
                var body = mapper.readTree(exchange.getRequestBody());
                kinds.add(body.path("kind").asText());
                exchange.sendResponseHeaders(200, -1);
            }
        });
        server.start();
        var input = Map.of("targetUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/approval",
                "secretKey", UUID.randomUUID().toString(), "enabled", true);
        assertThat(rawRequest(admin(), "PUT", base() + "/external-approvals/channel", input).statusCode()).isEqualTo(200);
        for (String category : List.of("ANIMATIC_PRE_VIZ", "ASSET_LOOKDEV", "EPISODE_CUT", "BUDGET_EXCEEDED",
                "COMPLIANCE_REVIEW", "CSO_REVIEW", "DELIVERY_SNAPSHOT", "STOP_LOSS", "LOCKED_OVERRIDE")) {
            pending(f.project(), 1, category, category, 1);
        }
        var invalid = pending(f.project(), 1, "EPISODE_CUT", "secret", 1);
        invalid.setEvidenceJson("{\"overrideToken\":\"forbidden\"}");
        decisions.updateById(invalid);
        bridge.dispatch();
        assertThat(kinds).containsExactlyInAnyOrder("FORMAL_ADMISSION", "AESTHETIC_REVIEW", "MILESTONE_GATE",
                "BUDGET_OR_SCHEDULE_EXPANSION", "COMPLIANCE_REVIEW", "CSO_REVIEW", "DELIVERY_SNAPSHOT", "STOP_LOSS");
    }
}
