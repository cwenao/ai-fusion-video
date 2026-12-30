package com.stonewu.fusion.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Status;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.awt.Font;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CjkFontTests {
    @Test
    void missingGlyphsStopStartup() {
        var font = mock(Font.class);
        when(font.canDisplayUpTo("中漫剧")).thenReturn(1);
        var check = new CjkFontHealth(() -> new Font[]{font});
        assertThat(check.health().getStatus()).isEqualTo(Status.DOWN);
        assertThatThrownBy(check::afterPropertiesSet).hasMessageContaining("fonts-noto-cjk");
        when(font.getFontName()).thenReturn("CJK");
        when(font.canDisplayUpTo("中漫剧")).thenReturn(-1);
        check.afterPropertiesSet();
        assertThat(check.health().getStatus()).isEqualTo(Status.UP);
    }

    @Test
    void optOutForFontlessWorkers() {
        new ApplicationContextRunner().withUserConfiguration(CjkFontHealth.class)
                .withPropertyValues("afv.media.cjk-font-check.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(CjkFontHealth.class));
    }

    @Test
    void imageInstallsFontsAndExecutesJvmWithOptions() throws Exception {
        assertThat(Files.readString(Path.of("Dockerfile"))).contains("fontconfig fonts-noto-cjk", "fc-cache -fv",
                "ENTRYPOINT [\"sh\", \"-c\"", "exec java $JAVA_OPTS -jar app.jar");
    }
}
