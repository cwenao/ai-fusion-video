package com.stonewu.fusion.service.supervision.runtime;

import java.util.function.Supplier;

/** 绑定到同步调用，嵌套退出及异常时均恢复原身份。 */
public final class PrincipalScope {
    public record Binding(ExecutionPrincipal principal, String receiptHolder) {
    }

    private static final ThreadLocal<Binding> CURRENT = new ThreadLocal<>();

    private PrincipalScope() {
    }

    public static Binding current() {
        return CURRENT.get();
    }

    public static <T> T runWith(ExecutionPrincipal principal, String receiptHolder, Supplier<T> action) {
        var previous = CURRENT.get();
        CURRENT.set(new Binding(principal, receiptHolder));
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
