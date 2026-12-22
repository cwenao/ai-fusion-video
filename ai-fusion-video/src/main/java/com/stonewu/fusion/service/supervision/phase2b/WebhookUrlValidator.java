package com.stonewu.fusion.service.supervision.phase2b;

import com.stonewu.fusion.service.supervision.SupervisionException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Webhook 出站安全与签名工具：
 * 1. SSRF 校验：默认拒绝云元数据地址（169.254.169.254 / 169.254.0.0/16）、未授权内网私网段与环回端口；
 * 2. 支持测试配置显式白名单（allowLoopback / allowedHosts），但云元数据地址永久禁止；
 * 3. HMAC-SHA256 载荷签名计算。
 */
@Component
public class WebhookUrlValidator {
    private static final String CLOUD_METADATA_IP = "169.254.169.254";
    private final boolean allowLoopback;
    private final Set<String> allowedHosts;

    public WebhookUrlValidator(
            @Value("${app.supervision.phase2b.webhook.allow-loopback:false}") boolean allowLoopback,
            @Value("${app.supervision.phase2b.webhook.allowed-hosts:}") String allowedHostsCsv) {
        this.allowLoopback = allowLoopback;
        if (allowedHostsCsv == null || allowedHostsCsv.isBlank()) {
            this.allowedHosts = Set.of();
        } else {
            this.allowedHosts = Arrays.stream(allowedHostsCsv.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isBlank())
                    .map(s -> s.toLowerCase(Locale.ROOT))
                    .collect(Collectors.toUnmodifiableSet());
        }
    }

    public URI validateAndNormalize(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw SupervisionException.invalid("Webhook 订阅地址不能为空");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            throw SupervisionException.invalid("Webhook 订阅地址格式无效");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new SupervisionException(400, "SSRF_BLOCKED",
                    "Webhook 订阅仅支持 http 或 https 协议", Map.of("url", rawUrl));
        }
        if (uri.getUserInfo() != null && !uri.getUserInfo().isBlank()) {
            throw new SupervisionException(400, "SSRF_BLOCKED",
                    "Webhook 地址禁止携带嵌入式凭据", Map.of("url", rawUrl));
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new SupervisionException(400, "SSRF_BLOCKED",
                    "Webhook 地址缺少合法主机名", Map.of("url", rawUrl));
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        if (CLOUD_METADATA_IP.equals(normalizedHost) || "metadata.google.internal".equals(normalizedHost)) {
            throw new SupervisionException(400, "SSRF_BLOCKED",
                    "禁止向云元数据地址发送 Webhook 请求", Map.of("host", host));
        }

        boolean explicitlyAllowed = allowedHosts.contains(normalizedHost);
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException ex) {
            throw new SupervisionException(400, "SSRF_BLOCKED",
                    "无法解析 Webhook 目标主机地址: " + host, Map.of("host", host));
        }
        for (InetAddress addr : addresses) {
            checkAddressSafety(host, addr, explicitlyAllowed);
        }
        return uri;
    }

    private void checkAddressSafety(String host, InetAddress addr, boolean explicitlyAllowed) {
        byte[] raw = addr.getAddress();
        if (isCloudMetadataOrLinkLocal(addr, raw)) {
            throw new SupervisionException(400, "SSRF_BLOCKED",
                    "禁止访问链路本地或云元数据网段（169.254.0.0/16 / fe80::/10）",
                    Map.of("host", host, "ip", addr.getHostAddress()));
        }
        if (addr.isAnyLocalAddress() || addr.isMulticastAddress()) {
            throw new SupervisionException(400, "SSRF_BLOCKED",
                    "禁止访问未指定地址或多播地址",
                    Map.of("host", host, "ip", addr.getHostAddress()));
        }
        if (addr.isLoopbackAddress()) {
            if (!allowLoopback && !explicitlyAllowed) {
                throw new SupervisionException(400, "SSRF_BLOCKED",
                        "默认禁止向本机环回地址发送 Webhook 请求",
                        Map.of("host", host, "ip", addr.getHostAddress()));
            }
            return;
        }
        if (addr.isSiteLocalAddress() || isIpv6UniqueLocal(raw) || isCarrierGradeNat(raw)) {
            if (!explicitlyAllowed) {
                throw new SupervisionException(400, "SSRF_BLOCKED",
                        "默认禁止向未授权私网内网地址发送 Webhook 请求",
                        Map.of("host", host, "ip", addr.getHostAddress()));
            }
        }
    }

    private boolean isCloudMetadataOrLinkLocal(InetAddress addr, byte[] raw) {
        if (addr.isLinkLocalAddress()) {
            return true;
        }
        if (raw.length == 4) {
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            return b0 == 169 && b1 == 254;
        }
        return false;
    }

    private boolean isCarrierGradeNat(byte[] raw) {
        if (raw.length != 4) {
            return false;
        }
        int b0 = raw[0] & 0xFF;
        int b1 = raw[1] & 0xFF;
        return b0 == 100 && b1 >= 64 && b1 <= 127;
    }

    private boolean isIpv6UniqueLocal(byte[] raw) {
        if (raw.length != 16) {
            return false;
        }
        int first = raw[0] & 0xFE;
        return first == 0xFC;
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
