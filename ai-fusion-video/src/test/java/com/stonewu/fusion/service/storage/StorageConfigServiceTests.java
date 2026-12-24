package com.stonewu.fusion.service.storage;

import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.controller.storage.vo.StorageConfigSaveReqVO;
import com.stonewu.fusion.mapper.storage.StorageConfigMapper;
import com.stonewu.fusion.service.media.ManagedStorageConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class StorageConfigServiceTests {

    @Test
    void builtInConfigurationIsReadOnlyAndNeverTouchesTheConfigurationTable() {
        var configurations = mock(StorageConfigMapper.class);
        var beans = new StaticListableBeanFactory();
        var service = new StorageConfigService(configurations, mock(ObjectStorageClients.class),
                mock(ObjectStorageConfigResolver.class),
                beans.getBeanProvider(StorageConfigReferenceGuard.class),
                beans.getBeanProvider(StorageConfigUpdateGuard.class), new BuiltInLocalStorage("./data/media"),
                mock(ManagedStorageConfiguration.class), null, null);
        assertThat(service.getById(0L).getBasePath()).isEqualTo("./data/media");
        var builtIn = new StorageConfigSaveReqVO();
        builtIn.setId(0L);
        for (Runnable mutation : List.<Runnable>of(() -> service.create(builtIn), () -> service.update(builtIn),
                () -> service.delete(0L), () -> service.setDefault(0L))) {
            assertThatThrownBy(mutation::run).isInstanceOf(BusinessException.class).hasMessageContaining("只读");
        }
        verifyNoInteractions(configurations);
    }
}
