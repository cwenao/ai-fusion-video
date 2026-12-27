package com.stonewu.fusion.service.supervision.phase2b;

import com.stonewu.fusion.common.security.ssrf.OutboundHttp;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.service.supervision.SupervisionException;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Webhook 出站安全与签名工具：
 * 1. SSRF 校验：默认拒绝云元数据地址（169.254.169.254 / 169.254.0.0/16）、未授权内网私网段与环回端口；
 * 2. 支持测试配置显式白名单（allowLoopback / allowedHosts），但云元数据地址永久禁止；
 * 3. HMAC-SHA256 载荷签名计算。
 */
@Component
public class WebhookUrlValidator {
    private final OutboundPolicy policy;

    public WebhookUrlValidator(
            @Value("${app.supervision.phase2b.webhook.allow-loopback:false}") boolean allowLoopback,
            @Value("${app.supervision.phase2b.webhook.allowed-hosts:}") String allowedHostsCsv,
            @Value("${afv.security.outbound.allowlist:}") String allowlist) {
        String allowed = Stream.of(allowlist, allowedHostsCsv, allowLoopback ? "127.0.0.0/8,::1/128" : "")
                .flatMap(value -> Arrays.stream(value.split(",")))
                .map(String::strip)
                .filter(value -> !value.isEmpty())
                .collect(Collectors.joining(","));
        policy = new OutboundPolicy(allowed);
    }

    public OkHttpClient client() {
        return OutboundHttp.guard(new OkHttpClient.Builder(), policy)
                .connectTimeout(Duration.ofSeconds(5))
                .readTimeout(Duration.ofSeconds(30))
                .writeTimeout(Duration.ofSeconds(30))
                .retryOnConnectionFailure(false)
                .build();
    }

    public URI validateAndNormalize(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw SupervisionException.invalid("Webhook 订阅地址不能为空");
        }
        String url = rawUrl.trim();
        try {
            policy.resolve(url);
            return URI.create(url);
        } catch (OutboundPolicy.Denied denied) {
            throw new SupervisionException(400, "SSRF_BLOCKED", "Webhook 地址不可用，请检查地址和出站白名单", Map.of());
        }
    }

    public static String signHmacSha256(String secretKey, String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secretKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return "sha256=" + HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA256 签名初始化失败", ex);
        }
    }
}
