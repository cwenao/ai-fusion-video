package com.stonewu.fusion.controller.supervision;

import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 提取 HTTP 请求头中的租约持有者与受控覆写授权令牌，并限定在当前请求线程生命周期内生效。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class SupervisionRequestFilter extends OncePerRequestFilter {
    public static final String HEADER_HOLDER_ID = "X-Fusion-Holder-Id";
    public static final String HEADER_DISPATCH_ID = "X-Fusion-Dispatch-Id";
    public static final String HEADER_OVERRIDE_TOKEN = "X-Fusion-Override-Token";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String holderId = trimToNull(request.getHeader(HEADER_HOLDER_ID));
        String dispatchId = trimToNull(request.getHeader(HEADER_DISPATCH_ID));
        String grantHeader = "X-Fusion-Override-Grant-Id";
        if (request.getHeader(grantHeader) != null && request.getHeader(HEADER_OVERRIDE_TOKEN) != null) {
            response.sendError(400, "请只提供一个覆写授权编号");
            return;
        }
        String header = grantHeader;
        if (request.getHeader(grantHeader) == null) {
            header = HEADER_OVERRIDE_TOKEN;
        }
        String grantId = trimToNull(request.getHeader(header));
        if (grantId != null && (Collections.list(request.getHeaders(header)).size() != 1
                || grantId.contains(","))) {
            response.sendError(400, "请只提供一个覆写授权编号");
            return;
        }
        String proof = trimToNull(request.getHeader("X-Fusion-Lease-Token"));
        List<String> tokens = proof == null ? List.of() : Arrays.stream(proof.split(",")).map(String::trim).toList();
        if (holderId == null && dispatchId == null && grantId == null && tokens.isEmpty()) {
            filterChain.doFilter(request, response);
            return;
        }
        SupervisionRequestContext.Scope scope = new SupervisionRequestContext.Scope(
                holderId, dispatchId, grantId, false, tokens, false);
        try {
            SupervisionRequestContext.runWith(scope, () -> {
                try {
                    filterChain.doFilter(request, response);
                } catch (IOException | ServletException ex) {
                    throw new WrappedServletException(ex);
                }
            });
        } catch (WrappedServletException wrapped) {
            if (wrapped.getCause() instanceof IOException io) {
                throw io;
            }
            if (wrapped.getCause() instanceof ServletException se) {
                throw se;
            }
            throw new ServletException(wrapped.getCause());
        }
    }

    private String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private static final class WrappedServletException extends RuntimeException {
        WrappedServletException(Throwable cause) {
            super(cause);
        }
    }
}
