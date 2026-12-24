package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.system.SystemConfig;
import com.stonewu.fusion.mapper.ai.ApiConfigMapper;
import com.stonewu.fusion.mapper.system.SystemConfigMapper;
import com.stonewu.fusion.security.TokenService;
import com.stonewu.fusion.service.ai.ApiConfigService;
import com.stonewu.fusion.service.ai.comfyui.ComfyUiInputResourceService;
import com.stonewu.fusion.service.ai.dashscope.DashScopeGenerationSupport;
import com.stonewu.fusion.service.ai.googleflow.GoogleFlowReverseApiClient;
import com.stonewu.fusion.service.generation.ReferenceImageTransportService;
import com.stonewu.fusion.service.system.SystemConfigService;
import com.stonewu.fusion.service.system.UserService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext
abstract class ConfigSecuritySupport {
    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.6")
            .withDatabaseName("ai_fusion_video").withUsername("afv").withPassword("afv-test");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4.5-alpine").withExposedPorts(6379);
    static final Path FILES = Path.of("target", "config-" + UUID.randomUUID()).toAbsolutePath();
    static final String API = "/api/ai/api-config";
    static final String SYSTEM = "/api/system/config";
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", MYSQL::getJdbcUrl);
        p.add("spring.datasource.username", MYSQL::getUsername);
        p.add("spring.datasource.password", MYSQL::getPassword);
        p.add("spring.data.redis.host", REDIS::getHost);
        p.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        p.add("spring.data.redis.password", () -> "");
        p.add("app.storage.local-base-path", FILES::toString);
        p.add("app.agent-workspace.local-base-path", () -> FILES.resolve("workspace").toString());
    }

    @Autowired TestRestTemplate http;
    @Autowired UserService users;
    @Autowired TokenService tokens;
    @Autowired ApiConfigMapper rows;
    @Autowired SystemConfigMapper settings;
    @Autowired ApiConfigService configs;
    @Autowired SystemConfigService system;
    final HttpHeaders headers = new HttpHeaders();

    JsonNode call(HttpMethod method, String url, Object body, HttpStatus expected) {
        var result = http.exchange(url, method, new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(result.getStatusCode()).as(url + " " + result.getBody().path("msg")).isEqualTo(expected);
        return expected == HttpStatus.OK ? result.getBody().path("data") : result.getBody().path("msg");
    }

    String mail() {
        return settings.selectOne(Wrappers.<SystemConfig>lambdaQuery()
                .eq(SystemConfig::getConfigKey, "mail_password")).getConfigValue();
    }

    void login() {
        var admin = users.initializeAdmin("wave-admin", UUID.randomUUID().toString(), "管理员");
        headers.setBearerAuth(tokens.createToken(admin.getId(), admin.getUsername(), null).getAccessToken());
    }
}

class ConfigSecurityIT extends ConfigSecuritySupport {
    @Autowired ReferenceImageTransportService references;
    @Autowired ComfyUiInputResourceService comfyInputs;
    @Autowired DashScopeGenerationSupport dashScope;
    @Autowired GoogleFlowReverseApiClient googleFlow;
    static final AtomicInteger HITS = new AtomicInteger();
    static final HttpServer SERVER = server();
    static final String ORIGIN = "http://127.0.0.1:" + SERVER.getAddress().getPort();

    private static HttpServer server() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                HITS.incrementAndGet();
                var path = exchange.getRequestURI().getPath();
                String body = switch (path) {
                    case "/system_stats" -> "{\"system\":{\"comfyui_version\":\"0.30.1\"}}";
                    case "/features" -> "{}";
                    case "/api/tags" -> "{\"models\":[{\"name\":\"isolated\"}]}";
                    default -> "{\"error\":\"Job not found\"}";
                };
                int status = path.startsWith("/api/jobs/") ? 404 : 200;
                if (path.startsWith("/redirect")) {
                    exchange.getResponseHeaders().add("Location", "http://169.254.169.254/");
                    status = 302;
                } else if (!path.equals("/api/tags")
                        && !"Bearer fixture-private".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    status = 401;
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterAll
    static void stop() {
        SERVER.stop(0);
    }

    @DynamicPropertySource
    static void allowLocalProvider(DynamicPropertyRegistry p) {
        p.add("afv.security.outbound.allowlist", () -> "127.0.0.1:" + SERVER.getAddress().getPort());
    }

    @Test
    void realAdminRoundTripAndOutboundBoundaries() {
        login();
        for (String denied : new String[]{"http://127.0.0.1:1", "http://10.0.0.1", "http://169.254.169.254",
                "http://[::ffff:a9fe:a9fe]", "http://100.100.100.200", "file:///tmp"}) {
            call(HttpMethod.POST, API + "/create", Map.of("name", "bad", "platform", "ollama", "apiUrl", denied),
                    HttpStatus.BAD_REQUEST);
        }
        call(HttpMethod.POST, API + "/create", Map.of("name", "bad", "platform", "ollama", "apiUrl", ORIGIN,
                "proxyType", "http", "proxyHost", "169.254.169.254", "proxyPort", 80), HttpStatus.BAD_REQUEST);
        for (String platform : new String[]{"vertex_ai_api_key", "openai_compatible"}) {
            call(HttpMethod.POST, API + "/create", Map.of("name", "bad-key", "platform", platform,
                    "apiKey", " enc:v1:forged"), HttpStatus.BAD_REQUEST);
        }
        call(HttpMethod.PUT, SYSTEM, Map.of("mail_password", " enc:v1:forged"), HttpStatus.BAD_REQUEST);
        long id = call(HttpMethod.POST, API + "/create", Map.of("name", "provider", "platform", "openai_compatible",
                "apiKey", "fixture-private", "proxyType", "http", "proxyUsername", "proxy", "proxyPassword", "pwd-fixture",
                "proxyHost", "127.0.0.1", "proxyPort", SERVER.getAddress().getPort(), "appSecret", "json-fixture"),
                HttpStatus.OK).asLong();
        var stored = rows.selectById(id);
        assertThat(stored.getApiKey()).startsWith("enc:v1:").doesNotContain("fixture-private");
        assertThat(stored.getAppSecret()).startsWith("enc:v1:").doesNotContain("json-fixture");
        assertThat(stored.getProxyPassword()).startsWith("enc:v1:").doesNotContain("pwd-fixture");
        assertThat(configs.getById(id).getProxyPassword()).isEqualTo("pwd-fixture");
        for (String route : new String[]{"/get?id=" + id, "/page", "/list"}) {
            var result = call(HttpMethod.GET, API + route, null, HttpStatus.OK);
            assertThat(result.toString()).contains("****", "\"hasApiKey\":true", "\"hasAppSecret\":true",
                    "\"hasProxyPassword\":true").doesNotContain("fixture-private", "json-fixture", "pwd-fixture", "enc:");
        }
        call(HttpMethod.PUT, API + "/update", Map.of("id", id, "name", "rename", "apiKey", "  ",
                "proxyPassword", "****", "appSecret", ""), HttpStatus.OK);
        var retained = rows.selectById(id);
        assertThat(retained.getApiKey()).isEqualTo(stored.getApiKey());
        assertThat(retained.getAppSecret()).isEqualTo(stored.getAppSecret());
        assertThat(retained.getProxyPassword()).isEqualTo(stored.getProxyPassword());
        var proxy = Map.of("id", id, "name", "rename", "proxyType", "http",
                "proxyHost", "127.0.0.1", "proxyPort", SERVER.getAddress().getPort());
        call(HttpMethod.PUT, API + "/update", Map.of("id", id, "name", "rename", "proxyType", "none"), HttpStatus.OK);
        assertThat(rows.selectById(id).getProxyPassword()).isNull();
        var disabled = call(HttpMethod.GET, API + "/get?id=" + id, null, HttpStatus.OK);
        assertThat(disabled.required("hasProxyPassword").booleanValue()).isFalse();
        call(HttpMethod.PUT, API + "/update", proxy, HttpStatus.OK);
        assertThat(rows.selectById(id).getProxyType()).isEqualTo("http");
        assertThat(rows.selectById(id).getProxyPassword()).isNull();
        var auth = Map.of("id", id, "name", "rename", "proxyUsername", "user", "proxyPassword", "pwd-fixture");
        call(HttpMethod.PUT, API + "/update", auth, HttpStatus.OK);
        assertThat(rows.selectById(id).getProxyPassword()).startsWith("enc:v1:");
        call(HttpMethod.PUT, API + "/update", Map.of("id", id, "name", "rename", "proxyUsername", "  "), HttpStatus.OK);
        assertThat(rows.selectById(id).getProxyPassword()).isNull();
        call(HttpMethod.PUT, API + "/update", auth, HttpStatus.OK);
        call(HttpMethod.PUT, API + "/update", Map.of("id", id, "name", "bad", "platform", "vertex_ai_api_key",
                "apiKey", " enc:v1:forged"), HttpStatus.BAD_REQUEST);
        for (var limit : Map.of("apiKey", 350, "proxyPassword", 155, "appSecret", 49115).entrySet()) {
            String value = "密".repeat(limit.getValue() / 3 + 1);
            var message = call(HttpMethod.PUT, API + "/update", Map.of("id", id, "name", "bad", limit.getKey(), value),
                    HttpStatus.BAD_REQUEST);
            assertThat(message.asText()).contains(limit.getValue().toString());
            assertThat(rows.selectById(id).getName()).isEqualTo("rename");
        }
        call(HttpMethod.PUT, API + "/update", Map.of("id", id, "name", "clear", "clearProxyPassword", true,
                "clearAppSecret", true, "apiKey", "A".repeat(350)), HttpStatus.OK);
        assertThat(rows.selectById(id).getApiKey()).hasSize(512);
        assertThat(rows.selectById(id).getAppSecret()).isNull();
        assertThat(rows.selectById(id).getProxyPassword()).isNull();
        call(HttpMethod.PUT, API + "/update", Map.of("id", id, "name", "keyless", "clearApiKey", true), HttpStatus.OK);
        assertThat(rows.selectById(id).getApiKey()).isNull();
        assertThat(call(HttpMethod.GET, API + "/get?id=" + id, null, HttpStatus.OK).path("hasApiKey").asBoolean()).isFalse();

        var legacy = ApiConfig.builder().name("legacy").platform("comfyui").apiUrl(ORIGIN).apiKey("fixture-private").build();
        rows.insert(legacy);
        assertThat(call(HttpMethod.GET, API + "/get?id=" + legacy.getId(), null, HttpStatus.OK).toString())
                .contains("****").doesNotContain("fixture-private");
        call(HttpMethod.PUT, API + "/update", Map.of("id", legacy.getId(), "name", "legacy-edit", "apiKey", ""), HttpStatus.OK);
        assertThat(configs.getById(legacy.getId()).getApiKey()).isEqualTo("fixture-private");
        // 同一个白名单节点只可用作供应商，不能通过外部参考图发出请求。
        int beforeReferences = HITS.get();
        var provider = configs.getById(legacy.getId());
        String reference = ORIGIN + "/reference.png";
        assertThatThrownBy(() -> references.toDataUri(reference, null)).isInstanceOf(OutboundPolicy.Denied.class);
        assertThatThrownBy(() -> references.toDataUri(reference, provider)).isInstanceOf(OutboundPolicy.Denied.class);
        assertThatThrownBy(() -> comfyInputs.uploadImages(provider, "security", "referenceImages", List.of(reference)))
                .isInstanceOf(OutboundPolicy.Denied.class);
        assertThatThrownBy(() -> dashScope.download(reference)).isInstanceOf(OutboundPolicy.Denied.class);
        assertThatThrownBy(() -> googleFlow.prepare("test", "model", List.of(reference), provider))
                .isInstanceOf(OutboundPolicy.Denied.class);
        assertThat(HITS).hasValue(beforeReferences);
        var probe = API + "/test-comfyui-connectivity?id=" + legacy.getId();
        assertThat(call(HttpMethod.POST, probe, null, HttpStatus.OK).path("connected").asBoolean()).isTrue();
        assertThat(HITS.get()).isGreaterThan(beforeReferences);
        call(HttpMethod.PUT, API + "/update", Map.of("id", legacy.getId(), "name", "secured",
                "apiKey", "fixture-private"), HttpStatus.OK);
        assertThat(rows.selectById(legacy.getId()).getApiKey()).startsWith("enc:v1:");
        assertThat(call(HttpMethod.POST, probe, null, HttpStatus.OK).path("connected").asBoolean()).isTrue();
        long ollama = call(HttpMethod.POST, API + "/create", Map.of("name", "ollama", "platform", "ollama",
                "apiUrl", ORIGIN), HttpStatus.OK).asLong();
        assertThat(call(HttpMethod.GET, API + "/remote-models?id=" + ollama, null, HttpStatus.OK).toString())
                .contains("isolated");
        call(HttpMethod.PUT, API + "/update", Map.of("id", legacy.getId(), "name", "redirect",
                "apiUrl", ORIGIN + "/redirect"), HttpStatus.OK);
        int before = HITS.get();
        call(HttpMethod.POST, probe, null, HttpStatus.BAD_GATEWAY);
        assertThat(HITS).hasValue(before + 1);

        call(HttpMethod.PUT, SYSTEM, Map.of("mail_password", "mail-fixture", "custom_access_key", "test-only",
                "allow_register", "false"), HttpStatus.OK);
        String encrypted = mail();
        assertThat(encrypted).startsWith("enc:v1:").doesNotContain("mail-fixture");
        assertThat(system.getValue("mail_password")).isEqualTo("mail-fixture");
        for (String route : new String[]{"", "/mail_password", "/custom_access_key"}) {
            assertThat(call(HttpMethod.GET, SYSTEM + route, null, HttpStatus.OK).toString())
                    .contains("****", "\"hasSecret\":true").doesNotContain("mail-fixture", "test-only", "enc:");
        }
        call(HttpMethod.PUT, SYSTEM, Map.of("mail_password", "****"), HttpStatus.OK);
        assertThat(mail()).isEqualTo(encrypted);
        call(HttpMethod.PUT, SYSTEM, Map.of("mail_password", "a".repeat(49116)), HttpStatus.BAD_REQUEST);
        assertThat(mail()).isEqualTo(encrypted);
        call(HttpMethod.PUT, SYSTEM + "?clearSecrets=mail_password", Map.of("mail_password", "replace"),
                HttpStatus.BAD_REQUEST);
        assertThat(mail()).isEqualTo(encrypted);
        call(HttpMethod.PUT, SYSTEM + "?clearSecrets=mail_password", Map.of(), HttpStatus.OK);
        assertThat(mail()).isNull();
    }
}

@TestPropertySource(properties = {"afv.security.config-encryption.write-enabled=false",
        "afv.security.config-encryption.master-key=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdee",
        "afv.security.outbound.allowlist="})
class ConfigRollingIT extends ConfigSecuritySupport {
    @Test
    void mixedClusterKeepsExistingCiphertextAndMasksBothFormats() {
        login();
        var enabled = new CredentialCipher("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdee", true);
        call(HttpMethod.POST, API + "/create", Map.of("name", "local", "platform", "ollama",
                "apiUrl", "http://localhost:11434"), HttpStatus.BAD_REQUEST);
        for (String platform : new String[]{"Ollama", "ComfyUI", "GOOGLEFLOWREVERSEAPI"}) {
            call(HttpMethod.POST, API + "/create", Map.of("name", "local", "platform", platform,
                    "apiUrl", ""), HttpStatus.BAD_REQUEST);
        }
        long id = call(HttpMethod.POST, API + "/create", Map.of("name", "phase-one", "platform", "openai_compatible",
                "apiKey", "old-provider"), HttpStatus.OK).asLong();
        assertThat(rows.selectById(id).getApiKey()).isEqualTo("old-provider");
        String sealed = enabled.write("rolling-secret");
        rows.update(null, Wrappers.<ApiConfig>lambdaUpdate().eq(ApiConfig::getId, id).set(ApiConfig::getApiKey, sealed));
        assertThat(configs.getById(id).getApiKey()).isEqualTo("rolling-secret");
        call(HttpMethod.PUT, API + "/update", Map.of("id", id, "name", "rename", "apiKey", " "), HttpStatus.OK);
        assertThat(rows.selectById(id).getApiKey()).isEqualTo(sealed);
        assertThat(call(HttpMethod.GET, API + "/list", null, HttpStatus.OK).toString())
                .contains("****").doesNotContain("rolling-secret", "enc:");
        call(HttpMethod.PUT, SYSTEM, Map.of("mail_password", "old-mail"), HttpStatus.OK);
        assertThat(mail()).isEqualTo("old-mail");
        assertThat(call(HttpMethod.GET, SYSTEM, null, HttpStatus.OK).toString()).contains("****").doesNotContain("old-mail");
        settings.update(null, Wrappers.<SystemConfig>lambdaUpdate().eq(SystemConfig::getConfigKey, "mail_password")
                .set(SystemConfig::getConfigValue, sealed));
        assertThat(system.getValue("mail_password")).isEqualTo("rolling-secret");
        call(HttpMethod.PUT, SYSTEM, Map.of("mail_password", ""), HttpStatus.OK);
        assertThat(mail()).isEqualTo(sealed);
    }
}
