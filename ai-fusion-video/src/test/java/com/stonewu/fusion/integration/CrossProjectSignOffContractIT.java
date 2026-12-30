package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.supervision.director.DirectorAudit;
import com.stonewu.fusion.entity.supervision.director.ExternalCallback;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.mapper.supervision.director.DirectorAuditMapper;
import com.stonewu.fusion.mapper.supervision.director.ExternalCallbackMapper;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.ComplianceSignOffGate.Decision;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService.Ticket;
import com.stonewu.fusion.service.supervision.OrcaApprovalBridge;
import com.stonewu.fusion.service.supervision.phase2b.WebhookUrlValidator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import com.stonewu.fusion.entity.system.SystemConfig;
import com.stonewu.fusion.mapper.system.SystemConfigMapper;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.kernel.AuthoritativePricingService.Quote;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.ProviderCallbacks;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;

@TestPropertySource(properties = "app.supervision.orca.poll-ms=3600000")
class CrossProjectSignOffContractIT extends CommercialSignOffSupport {
    @Autowired ChargeLedgerService charges;
    @Autowired BudgetObservabilityService budgets;
    @Autowired SystemConfigMapper settings;
    @Autowired DecisionInboxMapper inbox;
    @Autowired OrcaApprovalBridge bridge;
    @Autowired ExternalCallbackMapper callbacks;
    @Autowired DirectorAuditMapper audit;
    @Autowired DeliverySignoffMapper signatures;
    @Autowired ProviderCallbackDedupeMapper receipts;
    private final String secret = UUID.randomUUID().toString();

    private String base() {
        return "/api/supervision/projects/" + f.project();
    }

    private Ticket submit() throws Exception {
        flyway.validate();
        prepare(true);
        server.createContext("/review", exchange -> {
            try (exchange) {
                var bytes = exchange.getRequestBody().readAllBytes();
                var card = mapper.readTree(bytes);
                assertThat(card.required("dependencyDigest").asText()).matches("[0-9a-f]{64}");
                exchange.sendResponseHeaders(204, -1);
            }
        });
        var jwt = admin();
        var path = base() + "/external-approvals/";
        assertThat(rawRequest(jwt, "PUT", path + "channel", Map.of("enabled", true, "secretKey", secret,
                "targetUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/review")).statusCode()).isEqualTo(200);
        for (var role : List.of("MANAGER", "COMPLIANCE")) {
            var bind = Map.of("enabled", true, "externalId", role, "roleCode", role,
                    "userId", role.equals("MANAGER") ? owner.getId() : cso.getId());
            assertThat(rawRequest(jwt, "PUT", path + "bindings", bind).statusCode()).isEqualTo(200);
        }
        return delivery.freeze(f.project(), f.episode(), run, null);
    }

    private DecisionInboxEntity pending(Ticket ticket, String category) {
        var row = inbox.selectOne(Wrappers.<DecisionInboxEntity>lambdaQuery()
                .eq(DecisionInboxEntity::getProjectId, f.project()).eq(DecisionInboxEntity::getCategory, category)
                .eq(DecisionInboxEntity::getTargetId, ticket.deliverySnapshotId()));
        assertThat(row.getDependencyDigest()).isEqualTo(ticket.snapshotDigest());
        assertThat(row.getStatus()).isEqualTo("PENDING");
        return row;
    }

    private String body(DecisionInboxEntity row) throws Exception {
        boolean director = "DELIVERY_SNAPSHOT".equals(row.getCategory());
        return mapper.writeValueAsString(new OrcaApprovalBridge.Callback(UUID.randomUUID().toString(),
                Instant.now().getEpochSecond(), director ? "MANAGER" : "COMPLIANCE", row.getId(), row.getVersion(),
                row.getTargetVersion(), row.getDependencyDigest(), director ? "SIGN_DELIVERY" : "APPROVE_COMPLIANCE", null));
    }

    private HttpResponse<String> callback(String body, String key) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + base() + "/external-approvals/callback"))
                .header("Content-Type", "application/json");
        if (key != null) {
            request.header("X-Fusion-Signature", WebhookUrlValidator.signHmacSha256(key, f.project() + "." + body));
        }
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private String outcome(String input) throws Exception {
        var result = callback(input, secret);
        assertThat(result.statusCode()).as(result.body()).isEqualTo(200);
        return mapper.readTree(result.body()).at("/data/outcome").asText();
    }

    private long received() {
        return callbacks.selectCount(Wrappers.<ExternalCallback>lambdaQuery().eq(ExternalCallback::getProjectId, f.project()));
    }

    @Test
    void onlyDeliveredSameDigestRolesCanSignOnceEvenInARace() throws Exception {
        var ticket = submit();
        var director = pending(ticket, "DELIVERY_SNAPSHOT");
        // 模拟已更新过待办版本的再投递，关闭时不能回写成 1。
        director.setVersion(4);
        inbox.updateById(director);
        var officer = pending(ticket, "COMPLIANCE_REVIEW");
        var input = body(director);
        assertThat(callback(input, secret).statusCode()).isEqualTo(403);
        bridge.dispatch();
        assertThat(callback(input, null).statusCode()).isEqualTo(403);
        assertThat(callback(input, UUID.randomUUID().toString()).statusCode()).isEqualTo(403);
        assertThat(callback(input.replace("MANAGER", "COMPLIANCE"), secret).statusCode()).isEqualTo(403);
        assertThat(callback(input.replace("SIGN_DELIVERY", "GRANT_OVERRIDE"), secret).statusCode()).isEqualTo(403);
        var stamp = mapper.readTree(input).required("timestamp").asText();
        assertThat(callback(input.replace(stamp, "1"), secret).statusCode()).isEqualTo(403);
        assertThat(callback(input.replace(stamp, "\"abc\""), secret).statusCode()).isEqualTo(403);
        assertThat(callback(input.replace(ticket.snapshotDigest(), "a".repeat(64)), secret).statusCode()).isEqualTo(409);
        var route = base() + "/delivery-snapshots/" + ticket.deliverySnapshotId() + "/compliance-signoff";
        var approval = request(ticket, Decision.APPROVE);
        assertThat(approval.artifactDigest()).matches("[0-9a-f]{64}");
        assertThat(rawPost(jwt(owner), route, approval).statusCode()).isEqualTo(403);
        ObjectNode tampered = mapper.valueToTree(approval);
        tampered.put("artifactDigest", "b".repeat(64));
        assertThat(rawPost(jwt(cso), route, tampered).statusCode()).isEqualTo(409);
        assertThat(received()).isZero();
        assertThat(inbox.selectById(director.getId()).getVersion()).isEqualTo(4);
        var scope = Wrappers.<DeliverySignoff>lambdaQuery().eq(DeliverySignoff::getDeliverySnapshotId, ticket.deliverySnapshotId());
        assertThat(signatures.selectCount(scope)).isZero();
        assertThat(decisions.selectCount(null)).isZero();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                start.await();
                return outcome(input);
            });
            var b = pool.submit(() -> {
                start.await();
                return outcome(input);
            });
            start.countDown();
            assertThat(List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("APPLIED", "REPLAY");
        }
        String secondNonce = body(director);
        assertThat(outcome(secondNonce)).isEqualTo("ALREADY_DECIDED");
        assertThat(outcome(secondNonce)).isEqualTo("REPLAY");
        var reused = (ObjectNode) mapper.readTree(body(officer));
        reused.put("callbackId", mapper.readTree(input).required("callbackId").asText());
        assertThat(callback(reused.toString(), secret).statusCode()).isEqualTo(403);
        var legal = body(officer);
        assertThat(outcome(legal)).isEqualTo("APPLIED");
        assertThat(outcome(legal)).isEqualTo("REPLAY");
        assertThat(received()).isEqualTo(3);
        assertThat(inbox.selectById(director.getId()).getVersion()).isEqualTo(5);
        assertThat(signatures.selectList(scope)).singleElement().satisfies(row -> {
            assertThat(row.getSnapshotDigest()).isEqualTo(ticket.snapshotDigest());
            assertThat(row.getActorId()).isEqualTo(owner.getId());
        });
        assertThat(decisions.selectList(null)).singleElement().satisfies(row -> {
            assertThat(row.getActorId()).isEqualTo(cso.getId());
            assertThat(row.getArtifactDigest()).isEqualTo(approval.artifactDigest());
        });
        assertThat(audit.selectList(Wrappers.<DirectorAudit>lambdaQuery().eq(DirectorAudit::getProjectId, f.project())
                .eq(DirectorAudit::getOperation, "ORCA_DECIDED"))).extracting(DirectorAudit::getSubjectId)
                .containsExactlyInAnyOrder(director.getId(), officer.getId());
        var master = render();
        var shot = items.getFirst();
        shot.setVideoUrl(MediaReference.of(video(3)));
        storyboardItemMapper.updateById(shot);
        assertThat(callback(input, secret).statusCode()).isEqualTo(409);
        assertThat(frozen.selectById(ticket.deliverySnapshotId()).getStatus()).isEqualTo("INVALIDATED");
        assertThatThrownBy(() -> packageVideo(master.masteredVideoMediaId())).extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
        assertThatThrownBy(this::render).isInstanceOf(DeliverySnapshotService.Stale.class);
        assertThat(rawPost(jwt(cso), route, approval).statusCode()).isEqualTo(409);
    }

    @Test
    void changedDraftAndRulePackInvalidatePendingAndSignedTickets() throws Exception {
        var ticket = submit();
        var input = body(pending(ticket, "DELIVERY_SNAPSHOT"));
        bridge.dispatch();
        var shot = items.getFirst();
        String old = shot.getContent();
        shot.setContent("镜头重排");
        storyboardItemMapper.updateById(shot);
        assertThat(callback(input, secret).statusCode()).isEqualTo(409);
        assertThat(received()).isZero();
        assertThat(frozen.selectById(ticket.deliverySnapshotId()).getStatus()).isEqualTo("INVALIDATED");
        shot.setContent(old);
        storyboardItemMapper.updateById(shot);
        var next = director();
        assertThat(next.snapshotDigest()).isNotEqualTo(ticket.snapshotDigest());
        decide(next, Decision.APPROVE);
        publish(second);
        var path = base() + "/delivery/" + f.episode() + "/sign";
        assertThat(rawPost(jwt(owner), path, next).statusCode()).isEqualTo(409);
        assertThat(frozen.selectById(next.deliverySnapshotId()).getStatus()).isEqualTo("INVALIDATED");
    }

    @Test
    void signedProviderRetryPostsOnceAndRejectsChangedInvoice() throws Exception {
        var key = UUID.randomUUID().toString();
        String provider = "api-73";
        settings.insert(SystemConfig.builder().configKey("provider_callback_" + provider + "_secret")
                .configValue(cipher.write(secret)).build());
        var quote = new Quote(provider, "sandbox/second", BigDecimal.TEN, BigDecimal.ONE, BigDecimal.TEN);
        charges.reserveAndBegin(new ChargeLedgerService.Intent(f.project(), run, 1L, key, "shot:1", "VIDEO",
                10, owner.getId(), quote), null);
        charges.accepted(key);
        String id = UUID.randomUUID().toString();
        var uri = URI.create("http://127.0.0.1:" + port + "/api/generation/callbacks/" + provider);
        String now = Long.toString(Instant.now().getEpochSecond());
        try (var client = HttpClient.newHttpClient()) {
            for (int units : List.of(9, 8)) {
                var notice = new ProviderCallbacks.Notice(id, key, new ChargeLedgerService.Bill("bill-" + key, units, "CHARGED"));
                String raw = mapper.writeValueAsString(notice);
                var req = HttpRequest.newBuilder(uri).header("Content-Type", "application/json")
                        .header("X-Fusion-Timestamp", now).header("X-Fusion-Signature",
                                WebhookUrlValidator.signHmacSha256(secret, provider + "." + now + "." + raw))
                        .POST(HttpRequest.BodyPublishers.ofString(raw)).build();
                if (units == 9) {
                    var a = client.sendAsync(req, HttpResponse.BodyHandlers.ofString());
                    var b = client.sendAsync(req, HttpResponse.BodyHandlers.ofString());
                    var responses = List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
                    assertThat(responses).extracting(HttpResponse::statusCode).containsOnly(200);
                    assertThat(List.of(mapper.readTree(responses.getFirst().body()).required("data").asText(),
                            mapper.readTree(responses.getLast().body()).required("data").asText()))
                            .containsExactlyInAnyOrder("true", "false");
                } else {
                    assertThat(client.send(req, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(409);
                }
            }
        }
        assertThat(receipts.selectCount(Wrappers.<ProviderCallbackDedupe>lambdaQuery()
                .eq(ProviderCallbackDedupe::getCallbackId, id))).isOne();
        assertThat(charges.find(key).getActualUnits()).isEqualTo(9);
        assertThat(budgets.snapshot(f.project()).consumedUnits()).isEqualTo(9);
    }

    @Test
    void invalidProviderHeadersNeverCreateReceipts() throws Exception {
        long before = receipts.selectCount(null);
        var uri = URI.create("http://127.0.0.1:" + port + "/api/generation/callbacks/api-1");
        try (var client = HttpClient.newHttpClient()) {
            for (var stamp : List.of("", "abc", "999999999999999999999", "1", Long.toString(Instant.now().getEpochSecond()))) {
                var req = HttpRequest.newBuilder(uri).header("Content-Type", "application/json")
                        .header("X-Fusion-Timestamp", stamp).header("X-Fusion-Signature", "sha256=" + "a".repeat(64))
                        .POST(HttpRequest.BodyPublishers.ofString("{}")).build();
                var response = client.send(req, HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).as(response.body()).isEqualTo(403);
                assertThat(response.body()).contains("供应商回调校验失败");
            }
            assertThat(client.send(HttpRequest.newBuilder(uri).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
        }
        assertThat(receipts.selectCount(null)).isEqualTo(before);
    }
}
