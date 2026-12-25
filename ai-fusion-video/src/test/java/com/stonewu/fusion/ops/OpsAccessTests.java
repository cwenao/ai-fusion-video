package com.stonewu.fusion.ops;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.ForwardedHeaderFilter;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class OpsAccessTests {
    private static final String TOKEN = UUID.randomUUID().toString();
    private final OpsAccessFilter gate = new OpsAccessFilter(TOKEN, "127.0.0.0/8,100.64.0.0/10", 1);

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "short", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
            "changeme0123456789abcdef0123456789abcdef", "dev-0123456789abcdef0123456789abcdef",
            "test_0123456789abcdef0123456789abcdef", "please-change-me-0123456789abcdef0123456789",
            "my-test-service-token-0123456789abcdef0123456789", " 0123456789abcdef0123456789abcdef",
            "0123456789abcdef0123456789abcdef "})
    void failsClosedEvenIfClientKnowsBadConfiguration(String configured) throws Exception {
        var filter = new OpsAccessFilter(configured, "127.0.0.0/8", 60);
        assertThat(call(filter, request("GET", "Bearer " + configured)).getStatus()).isEqualTo(503);
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE", "OPTIONS"})
    void rejectsMutations(String method) throws Exception {
        var response = call(gate, request(method, "Bearer " + TOKEN));
        assertThat(response.getStatus()).isEqualTo(405);
        assertThat(response.getHeader("Allow")).isEqualTo("GET, HEAD");
    }

    @Test
    void rejectsCookiesQueryTokensAndDuplicateAuthorization() throws Exception {
        var request = request("GET", null);
        request.addHeader("Cookie", "JSESSIONID=" + TOKEN);
        request.addParameter("access_token", TOKEN);
        assertThat(call(gate, request).getStatus()).isEqualTo(401);
        request.addHeader("Authorization", "Bearer " + TOKEN);
        request.addHeader("Authorization", "Bearer other");
        assertThat(call(gate, request).getStatus()).isEqualTo(401);
    }

    @Test
    void checksUnderlyingPeerEvenWithFrameworkForwardingAndLimitsAcrossPeers() throws Exception {
        var request = request("GET", "Bearer " + TOKEN);
        request.setRemoteAddr("203.0.113.17");
        request.addHeader("X-Forwarded-For", "127.0.0.1");
        request.addHeader("Forwarded", "for=100.64.0.1");
        var response = new MockHttpServletResponse();
        new ForwardedHeaderFilter().doFilter(request, response,
                (wrapped, output) -> gate.doFilter(wrapped, output, new MockFilterChain()));
        assertThat(response.getStatus()).isEqualTo(403);
        var allowed = request("HEAD", "Bearer " + TOKEN);
        allowed.setRemoteAddr("100.64.0.5");
        assertThat(call(gate, allowed).getStatus()).isEqualTo(200);
        var limited = call(gate, request("GET", "Bearer " + TOKEN));
        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat(Integer.parseInt(limited.getHeader("Retry-After"))).isBetween(1, 60);
    }

    private MockHttpServletRequest request(String method, String header) {
        var request = new MockHttpServletRequest(method, OpsSecurity.SUMMARY);
        if (header != null) {
            request.addHeader("Authorization", header);
        }
        return request;
    }

    private MockHttpServletResponse call(OpsAccessFilter filter, MockHttpServletRequest request) throws Exception {
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeader("Pragma")).isEqualTo("no-cache");
        assertThat(response.getContentAsString()).isEmpty();
        return response;
    }
}
