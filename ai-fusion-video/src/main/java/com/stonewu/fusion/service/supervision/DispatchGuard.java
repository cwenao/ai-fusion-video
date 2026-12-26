package com.stonewu.fusion.service.supervision;

import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import lombok.RequiredArgsConstructor;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.mapper.system.SystemConfigMapper;
import com.stonewu.fusion.entity.system.SystemConfig;

@Component
@RequiredArgsConstructor
public class DispatchGuard {
    public static final String KEY = "generation_dispatch_guard";
    private final SystemConfigMapper settings;

    @Value("${afv.generation.dispatch-guard:false}")
    private boolean configured;

    // 每次查主库，避免跨实例缓存造成开闸窗口。配置损坏时停止派发。
    public void requireOpen() {
        var row = settings.selectOne(Wrappers.<SystemConfig>lambdaQuery().eq(SystemConfig::getConfigKey, KEY));
        if (row == null ? configured : !"false".equalsIgnoreCase(row.getConfigValue())) {
            throw new SupervisionException(503, "DISPATCH_GUARD_ACTIVE", "已暂停新生成，请稍后重试", Map.of());
        }
    }
}
