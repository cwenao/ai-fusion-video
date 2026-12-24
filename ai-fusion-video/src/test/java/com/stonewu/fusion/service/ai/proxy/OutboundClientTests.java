package com.stonewu.fusion.service.ai.proxy;

import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;

class OutboundClientTests {
    @Test
    void springClientsConnectToApprovedDnsAndStopAtFirstRedirect() throws Exception {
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
            String endpoint = "gateway.test:" + server.getAddress().getPort();
            var config = ApiConfig.builder().outboundPolicy(new OutboundPolicy(endpoint,
                    host -> List.of(InetAddress.getByName("127.0.0.1")))).build();
            String url = "http://" + endpoint;
            var rest = AiProxySupport.restClientBuilder(config, 2000, 2000).build();
            assertThat(rest.get().uri(url).retrieve().toBodilessEntity().getStatusCode()).isEqualTo(HttpStatus.FOUND);
            var web = AiProxySupport.webClientBuilder(config, "guard-test", Duration.ofSeconds(3)).build();
            assertThat(web.get().uri(url).retrieve().toBodilessEntity().block(Duration.ofSeconds(5))
                    .getStatusCode()).isEqualTo(HttpStatus.FOUND);
            assertThat(hits).hasValue(2);
        } finally {
            server.stop(0);
        }
    }
}
