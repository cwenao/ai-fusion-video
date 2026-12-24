package com.stonewu.fusion.convert.ai;

import com.stonewu.fusion.controller.ai.vo.ApiConfigRespVO;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.service.system.ConfigSecrets;
import org.mapstruct.AfterMapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.Mapping;
import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;

import java.util.List;

/**
 * API配置 Convert
 */
@Mapper
public interface ApiConfigConvert {

    ApiConfigConvert INSTANCE = Mappers.getMapper(ApiConfigConvert.class);

    @AfterMapping
    default void redact(ApiConfig config, @MappingTarget ApiConfigRespVO result) {
        result.setApiKey(ConfigSecrets.mask(config.getApiKey()));
        result.setAppSecret(ConfigSecrets.mask(config.getAppSecret()));
        result.setProxyPassword(ConfigSecrets.mask(config.getProxyPassword()));
        result.setHasApiKey(result.getApiKey() != null);
        result.setHasAppSecret(result.getAppSecret() != null);
        result.setHasProxyPassword(result.getProxyPassword() != null);
    }

    @Mapping(target = "apiKey", ignore = true)
    @Mapping(target = "appSecret", ignore = true)
    @Mapping(target = "proxyPassword", ignore = true)
    @Mapping(target = "hasApiKey", ignore = true)
    @Mapping(target = "hasAppSecret", ignore = true)
    @Mapping(target = "hasProxyPassword", ignore = true)
    ApiConfigRespVO convert(ApiConfig config);

    List<ApiConfigRespVO> convertList(List<ApiConfig> configs);
}
