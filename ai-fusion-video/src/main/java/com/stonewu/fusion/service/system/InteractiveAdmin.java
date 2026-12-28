package com.stonewu.fusion.service.system;

import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.security.SecurityUtils;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class InteractiveAdmin {
    private final UserService users;

    public long require() {
        long user = SecurityUtils.requireCurrentUserId();
        if (PrincipalScope.current() != null || !users.isAdmin(user)) {
            throw new BusinessException(403, "请由系统管理员在站内操作");
        }
        return user;
    }
}
