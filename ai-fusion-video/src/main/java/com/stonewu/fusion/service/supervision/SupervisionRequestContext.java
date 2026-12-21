package com.stonewu.fusion.service.supervision;

import java.util.function.Supplier;

/**
 * 线程级监督上下文：在 HTTP 边界或 MCP 工具边界注入租约持有者与受控覆写令牌，结束时自动清理。
 */
public final class SupervisionRequestContext {
    public record Scope(String holderId, String dispatchId, String overrideToken, boolean humanOverride) {
        public static Scope empty() {
            return new Scope(null, null, null, false);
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

    public static void runWith(Scope scope, Runnable action) {
        runWith(scope, () -> {
            action.run();
            return null;
        });
    }
}
