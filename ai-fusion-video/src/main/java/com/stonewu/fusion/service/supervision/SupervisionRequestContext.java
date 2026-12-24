package com.stonewu.fusion.service.supervision;

import java.util.List;
import java.util.function.Supplier;

/**
 * 线程级监督上下文：在 HTTP 边界或 MCP 工具边界注入租约持有者与受控覆写令牌，结束时自动清理。
 * trustedSystemWriteback 仅能由服务端内部异步生成回填入口激活，绝不接受外部参数或请求头构造。
 */
public final class SupervisionRequestContext {
    public record Scope(
            String holderId,
            String dispatchId,
            String overrideToken,
            boolean humanOverride,
            List<String> leaseTokens,
            boolean trustedSystemWriteback) {

        public Scope(String holderId, String dispatchId, String overrideToken, boolean humanOverride) {
            this(holderId, dispatchId, overrideToken, humanOverride, List.of(), false);
        }

        public static Scope empty() {
            return new Scope(null, null, null, false, List.of(), false);
        }
    }

    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

    private SupervisionRequestContext() {
    }

    public static Scope current() {
        Scope scope = CURRENT.get();
        return scope == null ? Scope.empty() : scope;
    }

    public static <T> T runWith(Scope scope, Supplier<T> action) {
        Scope sanitized = scope == null
                ? null
                : new Scope(scope.holderId(), scope.dispatchId(), scope.overrideToken(), scope.humanOverride(),
                        scope.leaseTokens(), false);
        return executeWithScope(sanitized, action);
    }

    public static void runWith(Scope scope, Runnable action) {
        runWith(scope, () -> {
            action.run();
            return null;
        });
    }

    /**
     * 仅供服务端异步生成结果回填（如 ProjectMediaCompletion.poll）在已通过入口治理与授权校验后使用。
     */
    public static <T> T runAsTrustedSystemWriteback(Supplier<T> action) {
        Scope current = current();
        Scope trusted = new Scope(
                current.holderId(),
                current.dispatchId(),
                current.overrideToken(),
                current.humanOverride(),
                current.leaseTokens(),
                true);
        return executeWithScope(trusted, action);
    }

    private static <T> T executeWithScope(Scope scope, Supplier<T> action) {
        Scope previous = CURRENT.get();
        if (scope == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(scope);
        }
        try {
            return action.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }
}
