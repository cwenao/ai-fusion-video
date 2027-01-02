package com.stonewu.fusion.service.system;

import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.service.ai.ApiConfigService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ComfyUiConnectivityProbeTests {
    @Test
    void loopbackInsideContainerExplainsHostGatewayBeforeNetworkAccess() {
        var configs = mock(ApiConfigService.class);
        when(configs.getById(7L)).thenReturn(ApiConfig.builder().platform("comfyui").apiUrl("http://localhost:8188").build());
        var probe = new ComfyUiConnectivityProbe(mock(InteractiveAdmin.class), configs, null);
        assertThatThrownBy(() -> probe.probe(7L, () -> true))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(409))
                .hasMessageContaining("host.docker.internal");
    }
}
