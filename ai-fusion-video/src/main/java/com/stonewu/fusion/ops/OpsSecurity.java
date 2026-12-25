package com.stonewu.fusion.ops;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

@Configuration(proxyBeanMethods = false)
public class OpsSecurity {
    static final String HEALTH = "/actuator/health";
    static final String SUMMARY = "/api/ops/queue-summary";
    private static final RequestMatcher ROUTES = new OrRequestMatcher(
            PathPatternRequestMatcher.withDefaults().matcher("/api/ops/**"),
            PathPatternRequestMatcher.withDefaults().matcher("/actuator/**"));

    public static boolean matches(HttpServletRequest request) {
        return ROUTES.matches(request);
    }

    @Bean
    @Order(0)
    SecurityFilterChain observability(HttpSecurity http,
            @Value("${afv.ops.readonly-token:}") String token,
            @Value("${afv.ops.allowed-cidrs}") String cidrs,
            @Value("${afv.ops.rate-limit-per-minute}") int limit) throws Exception {
        var gate = new OpsAccessFilter(token, cidrs, limit);
        // 业务及 MCP 路径收到该服务凭证时直接拒绝，避免将它交给其他凭证存储。
        return http.securityMatcher(request -> matches(request) || gate.hasServiceToken(request))
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(gate, AuthorizationFilter.class)
                .authorizeHttpRequests(auth -> auth.requestMatchers(HEALTH, SUMMARY).permitAll()
                        .anyRequest().denyAll())
                .build();
    }
}
