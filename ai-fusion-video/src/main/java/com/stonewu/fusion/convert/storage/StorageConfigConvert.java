package com.stonewu.fusion.convert.storage;

import com.stonewu.fusion.controller.storage.vo.StorageConfigRespVO;
import com.stonewu.fusion.entity.storage.StorageConfig;
import com.stonewu.fusion.service.storage.StorageConfigOptions;
import com.stonewu.fusion.service.system.ConfigSecrets;
import org.mapstruct.AfterMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.factory.Mappers;

import java.util.List;

/**
 * 存储配置 MapStruct 转换器
 */
@Mapper
public interface StorageConfigConvert {

    StorageConfigConvert INSTANCE = Mappers.getMapper(StorageConfigConvert.class);

    @Mapping(target = "accessKey", ignore = true)
    @Mapping(target = "secretKey", ignore = true)
    @Mapping(target = "hasAccessKey", ignore = true)
    @Mapping(target = "hasSecretKey", ignore = true)
    @Mapping(target = "options", ignore = true)
    StorageConfigRespVO convert(StorageConfig config);

    List<StorageConfigRespVO> convertList(List<StorageConfig> list);

    @AfterMapping
    default void maskSecrets(StorageConfig config, @MappingTarget StorageConfigRespVO respVO) {
        respVO.setAccessKey(ConfigSecrets.mask(config.getAccessKey()));
        respVO.setSecretKey(ConfigSecrets.mask(config.getSecretKey()));
        respVO.setHasAccessKey(respVO.getAccessKey() != null);
        respVO.setHasSecretKey(respVO.getSecretKey() != null);
        respVO.setOptions(StorageConfigOptions.toMap(config.getOptions()));
    }
}
