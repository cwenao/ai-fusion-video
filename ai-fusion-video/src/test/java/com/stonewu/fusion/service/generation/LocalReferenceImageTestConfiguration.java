package com.stonewu.fusion.service.generation;

import com.stonewu.fusion.common.security.ssrf.OutboundHttp;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.service.media.MediaInputTransport;
import com.stonewu.fusion.service.storage.StorageConfigService;
import com.stonewu.fusion.service.system.PresetArtStyleResourceResolver;
import com.stonewu.fusion.service.system.SystemConfigService;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.time.Duration;

/** 仅供准备阶段的真实 HTTP 测试。生产参考图下载仍使用 PUBLIC_ONLY，不继承部署白名单。 */
@TestConfiguration(proxyBeanMethods = false)
public class LocalReferenceImageTestConfiguration {
    @Bean
    @Primary
    ReferenceImageTransportService localReferenceTransport(StorageConfigService storage, SystemConfigService system,
                                                          PresetArtStyleResourceResolver presets, MediaInputTransport media,
                                                          @Value("${test.reference-image-port}") int port) {
        var policy = new OutboundPolicy("127.0.0.1:" + port);
        var client = OutboundHttp.guard(new OkHttpClient.Builder(), policy)
                .readTimeout(Duration.ofSeconds(30)).build();
        return new ReferenceImageTransportService(storage, system, presets, media, client);
    }
}
