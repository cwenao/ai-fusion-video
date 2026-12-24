package com.stonewu.fusion.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.storage.StorageConfig;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.storage.StorageConfigMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventSubscriptionMapper;
import com.stonewu.fusion.service.storage.ObjectStorageConfigResolver;
import com.stonewu.fusion.service.storage.S3ClientFactory;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase2b.WebhookUrlValidator;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.junit.jupiter.Container;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.OK;

@TestPropertySource(properties = {"afv.security.outbound.allowlist=127.0.0.1,localhost",
        "app.supervision.phase2b.outbox.poll-ms=3600000"})
abstract class StorageEventSupport extends ConfigSecuritySupport {
    static final String STORE = "/api/storage/config/";
    static final String ACCESS = "甲".repeat(52) + "ab";
    static final String SECRET = "乙".repeat(52) + "cd";
    static final String HMAC = "丙".repeat(51) + "ef";
    static final List<String> INVALID = List.of("enc:v1:x", " enc:v1:x", "\tENC:x", "EnC:v1:x ",
            "\nENC:x", "\u3000EnC:x", "\u00a0\tenc:x", "\uFEFFEnC:x", "enc:****");

    @Container static final TestObjectStorage S3 = new TestObjectStorage();
    @Autowired StorageConfigMapper stores;
    @Autowired EventSubscriptionMapper subscriptions;
    @Autowired ProjectMapper projects;
    @Autowired CredentialCipher cipher;
    @Autowired ObjectStorageConfigResolver resolver;
    @Autowired S3ClientFactory clients;
    @Autowired ReactiveEventOutboxService events;

    void verify(boolean encrypted) throws IOException {
        login();
        var receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var origin = "http://127.0.0.1:" + receiver.getAddress().getPort();
        var hits = new AtomicInteger();
        var signature = new AtomicReference<String>();
        var payload = new AtomicReference<String>();
        receiver.createContext("/", exchange -> {
            try (exchange) {
                String path = exchange.getRequestURI().getPath();
                if (path.equals("/forbidden")) {
                    hits.incrementAndGet();
                }
                if (path.startsWith("/redirect")) {
                    exchange.getResponseHeaders().set("Location", origin + "/forbidden");
                    exchange.sendResponseHeaders(302, -1);
                } else if (path.equals("/hook")) {
                    signature.set(exchange.getRequestHeaders().getFirst(ReactiveEventOutboxService.HEADER_SIGNATURE));
                    payload.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                    byte[] body = HMAC.getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                } else {
                    exchange.sendResponseHeaders(200, -1);
                }
            }
        });
        receiver.start();
        try {
            storage(encrypted, origin);
            webhook(encrypted, origin, signature, payload);
            assertThat(hits).hasValue(0);
        } finally {
            receiver.stop(0);
        }
    }

    private void storage(boolean encrypted, String origin) {
        Map<String, Object> form = Map.of("name", "测试桶", "type", "S3", "provider", "minio",
                "endpoint", S3.endpoint(), "bucketName", "wave-test", "accessKey", ACCESS, "secretKey", SECRET,
                "customDomain", origin);
        var invalid = new HashMap<>(form);
        invalid.put("secretKey", SECRET + "x");
        call(POST, STORE + "create", invalid, BAD_REQUEST);
        invalid.put("secretKey", " EnC:forged");
        call(POST, STORE + "create", invalid, BAD_REQUEST);
        long id = call(POST, STORE + "create", form, OK).asLong();
        StorageConfig row = stores.selectById(id);
        stored(row.getAccessKey(), ACCESS, encrypted, 256);
        stored(row.getSecretKey(), SECRET, encrypted, 256);
        for (String field : List.of("accessKey", "secretKey")) {
            for (String bad : INVALID) {
                call(PUT, STORE + "update", Map.of("id", id, field, bad), BAD_REQUEST);
                call(POST, STORE + "test", Map.of("id", id, field, bad), BAD_REQUEST);
            }
            call(PUT, STORE + "update", Map.of("id", id, field, ACCESS + "x"), BAD_REQUEST);
        }
        call(PUT, STORE + "update", Map.of("id", id, "accessKey", "****", "secretKey", "    "), OK);
        call(PUT, STORE + "update", Map.of("id", id, "secretKey", "abcd****efgh"), OK);
        assertThat(stores.selectById(id).getAccessKey()).isEqualTo(row.getAccessKey());
        assertThat(stores.selectById(id).getSecretKey()).isEqualTo(row.getSecretKey());
        for (String url : List.of("get?id=" + id, "list", "overview")) {
            masked(call(GET, STORE + url, null, OK), ACCESS, SECRET);
        }
        for (String denied : List.of("http://169.254.169.254", "http://10.1.1.1")) {
            call(PUT, STORE + "update", Map.of("id", id, "endpoint", denied), BAD_REQUEST);
            call(POST, STORE + "test", Map.of("id", id, "endpoint", denied), BAD_REQUEST);
        }

        // 模拟升级前的明文行。用真实桶验证读取、签名、缓存轮换以及临时凭据的作用域。
        row.setAccessKey(TestObjectStorage.USER);
        row.setSecretKey(TestObjectStorage.PASSWORD);
        stores.updateById(row);
        var client = clients.getClient(resolver.resolve(stores.selectById(id)));
        client.createBucket(request -> request.bucket("wave-test"));
        probe(id, Map.of(), true);
        masked(call(GET, STORE + "get?id=" + id, null, OK), TestObjectStorage.USER, TestObjectStorage.PASSWORD);
        call(PUT, STORE + "update", Map.of("id", id, "name", "新名称"), OK);
        row = stores.selectById(id);
        stored(row.getAccessKey(), TestObjectStorage.USER, encrypted, 0);
        stored(row.getSecretKey(), TestObjectStorage.PASSWORD, encrypted, 0);
        if (!encrypted) {
            // 混部时启用写加密的节点已轮换过密钥，旧阶段节点仍能读取，编辑其他字段不能降级。
            row.setAccessKey(enabledCipher().write(TestObjectStorage.USER));
            row.setSecretKey(enabledCipher().write(TestObjectStorage.PASSWORD));
            stores.updateById(row);
            call(PUT, STORE + "update", Map.of("id", id, "name", "混合版本"), OK);
            assertThat(stores.selectById(id).getAccessKey()).isEqualTo(row.getAccessKey());
        }
        probe(id, Map.of("secretKey", "temporary-invalid"), false);
        probe(id, Map.of("customDomain", origin + "/redirect"), false);
        probe(id, Map.of(), true);
        assertThat(stores.selectById(id).getSecretKey()).isEqualTo(row.getSecretKey());
        assertThat(clients.getClient(resolver.resolve(row))).isNotSameAs(client);
        call(PUT, STORE + "update", Map.of("id", id, "accessKey", ACCESS, "clearAccessKey", true), BAD_REQUEST);
        call(PUT, STORE + "update", Map.of("id", id, "secretKey", SECRET, "clearSecretKey", true), BAD_REQUEST);
        call(PUT, STORE + "update", Map.of("id", id, "clearAccessKey", true), OK);
        assertThat(stores.selectById(id).getAccessKey()).isNull();
        assertThat(stores.selectById(id).getSecretKey()).isEqualTo(row.getSecretKey());
        call(PUT, STORE + "update", Map.of("id", id, "clearSecretKey", true), OK);
        assertThat(stores.selectById(id).getSecretKey()).isNull();
        call(PUT, STORE + "update", Map.of("id", id, "accessKey", ACCESS, "secretKey", SECRET), OK);
        call(PUT, STORE + "update", Map.of("id", id, "type", " LOCAL "), OK);
        assertThat(stores.selectById(id).getAccessKey()).isNull();
        assertThat(stores.selectById(id).getSecretKey()).isNull();
        assertThat(call(GET, STORE + "get?id=" + id, null, OK).path("hasSecretKey").booleanValue()).isFalse();
    }

    private void probe(long id, Map<String, Object> changes, boolean success) {
        var form = new HashMap<>(changes);
        form.put("id", id);
        JsonNode result = call(POST, STORE + "test", form, OK);
        assertThat(result.toString()).doesNotContain("enc:", TestObjectStorage.USER, TestObjectStorage.PASSWORD,
                "temporary-invalid");
        assertThat(result.path("success").asBoolean()).as(result.toString()).isEqualTo(success);
    }

    private void webhook(boolean encrypted, String origin, AtomicReference<String> signature,
                         AtomicReference<String> payload) {
        var project = Project.builder().ownerType(1).ownerId(users.getByUsername("wave-admin").getId())
                .scope(2).name("密钥验收").status(1).version(0).build();
        projects.insert(project);
        long projectId = project.getId();
        String path = "/api/projects/" + projectId + "/supervision/phase2b/events/subscriptions";
        var form = new HashMap<>(Map.of("subscriberName", "listener", "targetUrl", origin + "/hook"));
        call(POST, path, form, BAD_REQUEST);
        form.put("secretKey", null);
        call(POST, path, form, BAD_REQUEST);
        for (String bad : List.of("", "    ", "****", HMAC + "x")) {
            form.put("secretKey", bad);
            call(POST, path, form, BAD_REQUEST);
        }
        for (String bad : INVALID) {
            form.put("secretKey", bad);
            call(POST, path, form, BAD_REQUEST);
        }
        form.put("secretKey", HMAC);
        form.put("targetUrl", "http://169.254.169.254");
        call(POST, path, form, BAD_REQUEST);
        form.put("targetUrl", origin + "/hook");
        var created = call(POST, path, form, OK);
        masked(created, HMAC);
        long id = created.path("id").asLong();
        var sub = subscriptions.selectById(id);
        stored(sub.getSecretKey(), HMAC, encrypted, 252);
        for (String bad : List.of(" EnC:x", HMAC + "x")) {
            form.put("secretKey", bad);
            call(POST, path, form, BAD_REQUEST);
        }
        for (String keep : List.of("****", " ", "")) {
            form.put("secretKey", keep);
            masked(call(POST, path, form, OK), HMAC);
        }
        assertThat(subscriptions.selectById(id).getSecretKey()).isEqualTo(sub.getSecretKey());
        deliver(projectId, HMAC, signature, payload);
        if (!encrypted) {
            sub.setSecretKey(enabledCipher().write(HMAC));
            subscriptions.updateById(sub);
            form.remove("secretKey");
            call(POST, path, form, OK);
            assertThat(subscriptions.selectById(id).getSecretKey()).isEqualTo(sub.getSecretKey());
            deliver(projectId, HMAC, signature, payload);
        }
        sub.setSecretKey("legacy-secret");
        subscriptions.updateById(sub);
        masked(call(GET, path, null, OK), "legacy-secret");
        deliver(projectId, "legacy-secret", signature, payload);
        form.remove("secretKey");
        call(POST, path, form, OK);
        stored(subscriptions.selectById(id).getSecretKey(), "legacy-secret", encrypted, 0);
        form.put("secretKey", " rotated-secret ");
        masked(call(POST, path, form, OK), "rotated-secret");
        stored(subscriptions.selectById(id).getSecretKey(), " rotated-secret ", encrypted, 0);
        deliver(projectId, " rotated-secret ", signature, payload);
        form.remove("secretKey");
        form.put("targetUrl", origin + "/redirect");
        call(POST, path, form, OK);
        events.publishEvent(projectId, null, Phase2bEventTypes.GENERATION_COMPLETED, "media", 1L, Map.of());
        assertThat(events.dispatchPendingBatch(projectId, "security", 1).retriedCount()).isOne();
    }

    private void deliver(long projectId, String secret, AtomicReference<String> signature, AtomicReference<String> payload) {
        events.publishEvent(projectId, null, Phase2bEventTypes.GENERATION_COMPLETED, "media", 1L, Map.of());
        assertThat(events.dispatchPendingBatch(projectId, "security", 1).deliveredCount()).isOne();
        assertThat(signature.get()).isEqualTo(WebhookUrlValidator.signHmacSha256(secret, payload.get()));
        assertThat(events.listDeliveryLogs(projectId, null, 10).toString()).doesNotContain("enc:", HMAC, secret);
    }

    private CredentialCipher enabledCipher() {
        return new CredentialCipher("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdee", true);
    }

    private void stored(String raw, String expected, boolean encrypted, int fullLength) {
        if (encrypted) {
            assertThat(raw).startsWith("enc:v1:").doesNotContain(expected);
            if (fullLength != 0) {
                assertThat(raw).hasSize(fullLength);
            }
        } else {
            assertThat(raw).isEqualTo(expected);
        }
        assertThat(cipher.read(raw)).isEqualTo(expected);
    }

    private void masked(JsonNode result, String... secrets) {
        assertThat(result.toString()).doesNotContain(secrets).doesNotContain("enc:")
                .contains("\"secretKey\":\"****\"", "\"hasSecretKey\":true");
        if (secrets.length == 2) {
            assertThat(result.toString()).contains("\"accessKey\":\"****\"", "\"hasAccessKey\":true");
        }
    }
}

class StorageEventSecurityIT extends StorageEventSupport {
    @Test
    void encryptsAllColumnsAndUsesPlainCredentialsOnlyAtRuntime() throws IOException {
        verify(true);
    }
}

@TestPropertySource(properties = {"afv.security.config-encryption.write-enabled=false",
        "afv.security.config-encryption.master-key=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdee"})
class StorageEventRollingIT extends StorageEventSupport {
    @Test
    void rollingUpgradeKeepsTheSameValidationMaskingAndRuntimeContract() throws IOException {
        verify(false);
    }
}
