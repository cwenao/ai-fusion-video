package com.stonewu.fusion.service.ai.comfyui;

import cn.hutool.json.JSONUtil;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.ai.AiModel;
import java.time.Duration;
import java.time.LocalDateTime;

public record ComfyUiTiming(long intervalMillis, long timeoutMillis) {
    public static ComfyUiTiming of(AiModel model) {
        boolean video = Integer.valueOf(3).equals(model.getModelType());
        var config = model.getConfig() == null || model.getConfig().isBlank()
                ? JSONUtil.createObj() : JSONUtil.parseObj(model.getConfig());
        long interval = config.getLong("comfyuiPollIntervalMillis", video ? 5000L : 2000L);
        long timeout = config.getLong("comfyuiTimeoutMillis", video ? 3600000L : 1500000L);
        if (interval <= 0 || timeout <= 0 || timeout > Integer.MAX_VALUE || interval > Integer.MAX_VALUE) {
            throw new BusinessException(400, "请检查 ComfyUI 轮询间隔与超时时间");
        }
        return new ComfyUiTiming(interval, timeout);
    }

    public int seconds() {
        return Math.toIntExact(Math.ceilDiv(Math.min(intervalMillis, timeoutMillis), 1000));
    }

    public long remaining(LocalDateTime created, LocalDateTime now) {
        return timeoutMillis - Duration.between(created, now).toMillis();
    }
}
