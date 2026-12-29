package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.security.SecurityUtils;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import com.stonewu.fusion.service.system.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import java.util.Map;

@Component
@RequiredArgsConstructor
public class FleetAuthority {
    private final ObjectProvider<UserService> users;

    public boolean administrator() {
        return PrincipalScope.current() == null && users.getObject().isAdmin(SecurityUtils.requireCurrentUserId());
    }

    public long requireAdmin() {
        if (!administrator()) {
            throw new SupervisionException(403, "ADMIN_REQUIRED", "请由系统管理员操作", Map.of());
        }
        return SecurityUtils.requireCurrentUserId();
    }
}
