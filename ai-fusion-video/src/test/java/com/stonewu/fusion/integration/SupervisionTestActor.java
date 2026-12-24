package com.stonewu.fusion.integration;

import com.stonewu.fusion.security.SecurityUserDetails;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.function.Supplier;

/** 直调服务的集成用例使用已落库用户，线程池任务结束时恢复原认证。 */
final class SupervisionTestActor {
    private SupervisionTestActor() {
    }

    static <T> T as(long userId, Supplier<T> task) {
        var previous = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        var actor = new SecurityUserDetails(userId, "supervision", null, 1, null, List.of());
        context.setAuthentication(new UsernamePasswordAuthenticationToken(actor, null, actor.getAuthorities()));
        SecurityContextHolder.setContext(context);
        try {
            return task.get();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
