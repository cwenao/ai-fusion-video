package com.stonewu.fusion.ops;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

final class OpsAccessFilter extends OncePerRequestFilter {
    private final byte[] expected;
    private final List<IpAddressMatcher> networks;
    private final int limit;
    private long start = System.nanoTime();
    private int used;

    OpsAccessFilter(String token, String cidrs, int limit) {
        expected = valid(token) ? token.getBytes(StandardCharsets.UTF_8) : null;
        networks = Arrays.stream(cidrs.split(",")).map(String::strip).filter(s -> !s.isEmpty())
                .map(IpAddressMatcher::new).toList();
        this.limit = limit;
    }

    private static boolean valid(String token) {
        if (token == null || token.getBytes(StandardCharsets.UTF_8).length < 32
                || token.codePoints().anyMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c)
                || Character.isISOControl(c)) || token.codePoints().distinct().count() < 6) {
            return false;
        }
        String lower = token.toLowerCase(Locale.ROOT);
        if (Arrays.stream(lower.split("[-_./]")).anyMatch(part -> part.equals("dev") || part.equals("test"))) {
            return false;
        }
        String normalized = lower.replaceAll("[-_./]", "");
        return !normalized.contains("changeme") && !normalized.contains("replaceme")
                && List.of("test", "dev", "placeholder", "example", "yourtoken", "password", "default", "secret")
                .stream().noneMatch(normalized::startsWith);
    }

    boolean hasServiceToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        return expected != null && auth != null && auth.startsWith("Bearer ")
                && MessageDigest.isEqual(expected, auth.substring(7).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        response.setHeader("X-Content-Type-Options", "nosniff");
        String path = request.getRequestURI().substring(request.getContextPath().length());
        boolean summary = OpsSecurity.SUMMARY.equals(path);
        if (!summary && !OpsSecurity.HEALTH.equals(path)) {
            response.setStatus(403);
            return;
        }
        if (!"GET".equals(request.getMethod()) && !"HEAD".equals(request.getMethod())) {
            response.setHeader("Allow", "GET, HEAD");
            response.setStatus(405);
            return;
        }
        if (!summary || authorized(request, response)) {
            chain.doFilter(request, response);
        }
    }

    private boolean authorized(HttpServletRequest request, HttpServletResponse response) {
        if (expected == null) {
            response.setStatus(503);
            return false;
        }
        // framework 转发头过滤器会重写 remoteAddr，仅匹配容器底层连接的直接对端。
        ServletRequest peer = request;
        while (peer instanceof ServletRequestWrapper wrapper) {
            peer = wrapper.getRequest();
        }
        String address = peer.getRemoteAddr();
        if (networks.stream().noneMatch(network -> network.matches(address))) {
            response.setStatus(403);
            return false;
        }
        if (!hasServiceToken(request) || Collections.list(request.getHeaders("Authorization")).size() != 1) {
            response.setHeader("WWW-Authenticate", "Bearer realm=\"ops-readonly\"");
            response.setStatus(401);
            return false;
        }
        int retryAfter = reserve();
        if (retryAfter > 0) {
            response.setIntHeader("Retry-After", retryAfter);
            response.setStatus(429);
            return false;
        }
        return true;
    }

    // 单服务凭证共用一个固定窗口，内存占用与请求来源数量无关。
    private synchronized int reserve() {
        long now = System.nanoTime();
        long elapsed = TimeUnit.NANOSECONDS.toSeconds(now - start);
        if (elapsed >= 60) {
            start = now;
            used = 0;
            elapsed = 0;
        }
        if (used >= limit) {
            return (int) (60 - elapsed);
        }
        used++;
        return 0;
    }
}
