package com.stonewu.fusion.common.security.ssrf;

import com.sun.net.httpserver.HttpServer;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;

class OutboundPolicyTests {
    @Test
    void noAllowlistCanOverrideHardBlocksOrAmbiguousNumericHosts() {
        var policy = new OutboundPolicy("0.0.0.0/0,::/0,allowed.test", host ->
                List.of(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("169.254.169.254")));
        for (String host : List.of("169.254.169.254", "169.254.170.2", "169.254.0.1", "100.100.100.200",
                "[fd00:ec2::254]", "metadata.google.internal.", "metadata.goog", "[fe80::1]", "0.1.2.3",
                "0", "[::]", "224.1.2.3", "[ff02::1]", "240.0.0.1", "255.255.255.255", "192.0.0.9",
                "198.19.0.1", "[::ffff:169.254.169.254]", "[::ffff:a9fe:a9fe]", "[::169.254.169.254]",
                "[64:ff9b::169.254.169.254]", "2852039166", "0251.0376.0251.0376", "0xa9fea9fe",
                "169.254.43518", "127.1", "allowed.test")) {
            assertThatThrownBy(() -> policy.resolve("https://" + host)).as(host).isInstanceOf(OutboundPolicy.Denied.class);
        }
    }

    @Test
    void deploymentExceptionsRequireExactHostPortOrSubnet() throws Exception {
        var restricted = new OutboundPolicy("", host -> List.of(InetAddress.getByName("8.8.8.8")));
        for (String host : List.of("10.0.0.1", "172.31.0.1", "192.168.0.1", "100.64.0.1", "127.0.0.1",
                "[::1]", "[fc00::1]", "localhost.", "sub.localhost", "host.docker.internal", "gateway.docker.internal")) {
            assertThatThrownBy(() -> restricted.resolve("http://" + host)).as(host).isInstanceOf(OutboundPolicy.Denied.class);
        }
        for (String url : List.of("file:///tmp", "ftp://x", "jar:http://x", "data:x", "http://x:65536", "http://x:",
                "http://x:0", "http://user@x", "http:///abc", "http://x#foo", "https://x\\evil")) {
            assertThatThrownBy(() -> restricted.resolve(url)).isInstanceOf(OutboundPolicy.Denied.class);
        }
        var policy = new OutboundPolicy("ollama:11434,comfyui,100.64.0.0/10,fd00:42::/48", host ->
                List.of(InetAddress.getByName("172.17.0.2")));
        policy.resolve("HTTP://OLLAMA:11434");
        policy.resolve("https://comfyui:8188");
        policy.resolve("http://100.127.255.255");
        policy.resolve("http://[fd00:42::1]");
        assertThatThrownBy(() -> policy.resolve("http://ollama:8188")).isInstanceOf(OutboundPolicy.Denied.class);
        assertThatThrownBy(() -> policy.resolve("http://[fd00:43::1]")).isInstanceOf(OutboundPolicy.Denied.class);
        assertThatThrownBy(() -> policy.resolve("http://other.ollama:11434")).isInstanceOf(OutboundPolicy.Denied.class);
        assertThatThrownBy(() -> new OutboundPolicy("10.0.0.0/33")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void connectsOnlyToValidatedAnswersAndNeverFollowsRedirects() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var hits = new AtomicInteger();
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            exchange.getResponseHeaders().add("Location", "http://169.254.169.254/");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            var lookups = new AtomicInteger();
            var policy = new OutboundPolicy("local.test:" + port, host ->
                    List.of(InetAddress.getByName(lookups.incrementAndGet() == 1 ? "127.0.0.1" : "169.254.169.254")));
            var client = OutboundHttp.guard(new OkHttpClient.Builder(), policy).build();
            var request = new Request.Builder().url("http://local.test:" + port).build();
            try (var response = client.newCall(request).execute()) {
                assertThat(response.code()).isEqualTo(302);
            }
            assertThat(lookups).hasValue(1);
            assertThatThrownBy(() -> client.newCall(request).execute()).isInstanceOf(OutboundPolicy.Denied.class);
            assertThat(hits).hasValue(1);
        } finally {
            server.stop(0);
        }
    }
}
