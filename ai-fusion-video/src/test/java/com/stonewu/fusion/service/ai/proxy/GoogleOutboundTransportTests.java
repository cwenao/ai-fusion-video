package com.stonewu.fusion.service.ai.proxy;

import com.google.api.client.http.ByteArrayContent;
import com.google.api.client.http.GenericUrl;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GoogleOutboundTransportTests {
    @Test
    void googleSdkUsesOnlyCheckedDnsAndRejectsLaterBlockedAnswersAndRedirects() throws Exception {
        var hits = new AtomicInteger();
        var body = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (exchange.getRequestURI().getPath().equals("/redirect")) {
                exchange.getResponseHeaders().add("Location", "/never");
                exchange.sendResponseHeaders(307, -1);
            } else {
                exchange.sendResponseHeaders(200, 2);
                exchange.getResponseBody().write("ok".getBytes(StandardCharsets.UTF_8));
            }
            exchange.close();
        });
        server.start();
        try {
            String endpoint = "oauth.invalid:" + server.getAddress().getPort();
            var lookups = new AtomicInteger();
            var policy = new OutboundPolicy(endpoint, host -> List.of(InetAddress.getByName(
                    lookups.incrementAndGet() == 1 ? "127.0.0.1" : "169.254.169.254")));
            var config = ApiConfig.builder().outboundPolicy(policy).build();
            var transport = AiProxySupport.googleHttpTransportFactory(config).create().createRequestFactory();
            var url = new GenericUrl("http://" + endpoint + "/token");
            var post = transport.buildPostRequest(url, ByteArrayContent.fromString("text/plain", "payload"));
            assertThat(post.execute().parseAsString()).isEqualTo("ok");
            assertThat(body.get()).isEqualTo("payload");
            assertThat(lookups).hasValue(1);
            assertThatThrownBy(() -> transport.buildGetRequest(url).execute()).isInstanceOf(OutboundPolicy.Denied.class);
            assertThat(hits).hasValue(1);

            lookups.set(0);
            var redirect = transport.buildGetRequest(new GenericUrl("http://" + endpoint + "/redirect"));
            assertThat(redirect.getFollowRedirects()).isTrue();
            assertThatThrownBy(redirect::execute).isInstanceOf(IOException.class).hasMessageContaining("重定向");
            assertThat(lookups).hasValue(1);
            assertThat(hits).hasValue(2);
        } finally {
            server.stop(0);
        }
    }
}
