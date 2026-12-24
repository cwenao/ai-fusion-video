package com.stonewu.fusion.service.system;

import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.system.SystemConfig;
import com.stonewu.fusion.mapper.system.SystemConfigMapper;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import org.springframework.transaction.support.TransactionOperations;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SystemConfigServiceTests {

    private final SystemConfigMapper systemConfigMapper = mock(SystemConfigMapper.class);
    private final PresetArtStyleResourceResolver presetResolver = mock(PresetArtStyleResourceResolver.class);
    private final SystemConfigService service = new SystemConfigService(systemConfigMapper, presetResolver, null,
                new CredentialCipher("", false), TransactionOperations.withoutTransaction());

    /** 未保存时默认关闭，部署预开启只决定初值。网页关闭后不能因重启再次开启。 */
    @Test
    void localAgentSettingUsesTheDeploymentDefaultOnlyUntilSaved() {
        assertThat(service.getAll()).singleElement().satisfies(agent -> {
            assertThat(agent.getConfigKey()).isEqualTo("local_agent_enabled");
            assertThat(agent.getConfigValue()).isEqualTo("false");
            assertThat(agent.isReadOnly()).isFalse();
        });
        var enabled = new SystemConfigService(systemConfigMapper, presetResolver, true,
                new CredentialCipher("", false), TransactionOperations.withoutTransaction());
        assertThat(enabled.isLocalAgentEnabled()).isTrue();
        var saved = SystemConfig.builder().configKey("local_agent_enabled").configValue("false").build();
        when(systemConfigMapper.selectOne(any())).thenReturn(saved);
        when(systemConfigMapper.selectList(any())).thenReturn(List.of(saved));
        assertThat(enabled.getValue("local_agent_enabled")).isEqualTo("false");
        assertThat(enabled.getAll()).singleElement().satisfies(agent -> {
            assertThat(agent.isReadOnly()).isFalse();
            assertThat(agent.getConfigValue()).isEqualTo("false");
        });
    }

    /** 强制禁用必须压过数据库中原有的开启状态，并且不能让页面绕过部署限制。 */
    @Test
    void deploymentOffLocksLocalAgentEvenIfPreviouslyEnabled() {
        var locked = new SystemConfigService(systemConfigMapper, presetResolver, false,
                new CredentialCipher("", false), TransactionOperations.withoutTransaction());
        var saved = SystemConfig.builder().configKey("local_agent_enabled").configValue("true").build();
        when(systemConfigMapper.selectList(any())).thenReturn(List.of(saved));
        assertThat(locked.getAll()).singleElement().satisfies(agent -> {
            assertThat(agent.getConfigValue()).isEqualTo("false");
            assertThat(agent.isReadOnly()).isTrue();
        });
        assertThat(locked.isLocalAgentEnabled()).isFalse();
        assertThatThrownBy(() -> locked.setValue("local_agent_enabled", "true"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("当前部署");
        verify(systemConfigMapper, never()).updateById(any(SystemConfig.class));
    }

    /** 无效开关不能被布尔解析静默转换为关闭，导致所有用户突然失去模型。 */
    @Test
    void rejectsInvalidLocalAgentValues() {
        assertThatThrownBy(() -> service.setValue("local_agent_enabled", "on"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("开启或关闭");
        assertThatThrownBy(() -> service.setValue("local_agent_enabled", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("开启或关闭");
        verify(systemConfigMapper, never()).selectOne(any());
    }

    @Test
    void resourceBaseUrlDoesNotReadSiteBaseUrlWhenItIsMissing() {
        when(systemConfigMapper.selectOne(any())).thenReturn(null);

        assertThat(service.getPublicResourceBaseUrl()).isNull();

        verify(systemConfigMapper).selectOne(any());
    }

    @Test
    void resolvesRelativeMediaAgainstExplicitResourceBaseUrl() {
        when(presetResolver.isPresetArtStylePath("/media/reference.png")).thenReturn(false);
        when(systemConfigMapper.selectOne(any())).thenReturn(
                SystemConfig.builder().configKey("resource_base_url").configValue("https://api.example.com").build());

        assertThat(service.resolvePublicUrl("/media/reference.png"))
                .isEqualTo("https://api.example.com/media/reference.png");
    }

    @Test
    void doesNotResolvePresetResourceWithoutResourceBaseUrl() {
        when(presetResolver.isPresetArtStylePath("/art-styles/demo.png")).thenReturn(true);
        when(presetResolver.toApiPath("/art-styles/demo.png")).thenReturn("/api/art-styles/demo.png");
        when(systemConfigMapper.selectOne(any())).thenReturn(null);

        assertThat(service.resolvePublicUrl("/art-styles/demo.png")).isNull();
    }

    @Test
    void rejectsResourceBaseUrlEndingWithApiPath() {
        assertThatThrownBy(() -> service.setValue(
                SystemConfigService.RESOURCE_BASE_URL_KEY,
                "https://api.example.com/api"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能包含末尾 /api");

        verify(systemConfigMapper, never()).selectOne(any());
    }

    @Test
    void normalizesConfiguredPublicUrlBeforeSaving() {
        when(systemConfigMapper.selectOne(any())).thenReturn(null);
        ArgumentCaptor<SystemConfig> captor = ArgumentCaptor.forClass(SystemConfig.class);

        service.setValue(SystemConfigService.SITE_BASE_URL_KEY, " https://app.example.com/// ");

        verify(systemConfigMapper).insert(captor.capture());
        assertThat(captor.getValue().getConfigValue()).isEqualTo("https://app.example.com");
    }
}
