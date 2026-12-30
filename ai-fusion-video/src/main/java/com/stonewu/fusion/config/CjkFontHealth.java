package com.stonewu.fusion.config;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.actuate.health.Status;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.util.Arrays;
import java.util.function.Supplier;

@Component
@ConditionalOnProperty(name = "afv.media.cjk-font-check.enabled", matchIfMissing = true)
public class CjkFontHealth implements HealthIndicator, InitializingBean {
    private final Supplier<Font[]> fonts;

    public CjkFontHealth() {
        this(() -> GraphicsEnvironment.getLocalGraphicsEnvironment().getAllFonts());
    }

    CjkFontHealth(Supplier<Font[]> fonts) {
        this.fonts = fonts;
    }

    @Override
    public Health health() {
        return Arrays.stream(fonts.get()).filter(f -> f.canDisplayUpTo("中漫剧") == -1)
                .findFirst().map(f -> Health.up().withDetail("font", f.getFontName()).build())
                .orElseGet(() -> Health.down().withDetail("reason", "缺少中文字体，请安装 fonts-noto-cjk").build());
    }

    @Override
    public void afterPropertiesSet() {
        var result = health();
        if (!result.getStatus().equals(Status.UP)) {
            throw new IllegalStateException(result.getDetails().get("reason").toString());
        }
    }
}
