package com.stonewu.fusion.service.storage;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.common.PageResult;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.controller.storage.vo.StorageConfigSaveReqVO;
import com.stonewu.fusion.entity.storage.StorageConfig;
import com.stonewu.fusion.mapper.storage.StorageConfigMapper;
import com.stonewu.fusion.service.media.ManagedStorageConfiguration;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.system.ConfigSecrets;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * 存储配置服务
 */
@Service
@RequiredArgsConstructor
public class StorageConfigService {

    private final StorageConfigMapper storageConfigMapper;
    private final ObjectStorageClients objectStorageClients;
    private final ObjectStorageConfigResolver objectStorageConfigResolver;
    private final ObjectProvider<StorageConfigReferenceGuard> referenceGuards;
    private final ObjectProvider<StorageConfigUpdateGuard> updateGuards;
    private final BuiltInLocalStorage builtIn;
    private final ManagedStorageConfiguration storage;
    private final CredentialCipher cipher;
    private final TransactionTemplate transactions;

    // 凭据行不再进入 Redis，避免滚动期缓存历史明文或命中已轮换的密钥。
    public StorageConfig getById(Long id) {
        if (Long.valueOf(BuiltInLocalStorage.CONFIG_ID).equals(id)) {
            return builtIn.configuration();
        }
        StorageConfig config = storageConfigMapper.selectById(id);
        if (config == null) {
            throw new BusinessException(404, "存储配置不存在");
        }
        return config;
    }

    /**
     * 用户尚未配置时返回代码内置的本地存储；用户配置不完整时明确报错。
     */
    public StorageConfig getDefaultConfig() {
        return storage.requireDefault();
    }

    public List<StorageConfig> getList() {
        return storageConfigMapper.selectList(new LambdaQueryWrapper<StorageConfig>()
                .orderByDesc(StorageConfig::getIsDefault).orderByAsc(StorageConfig::getId));
    }

    public List<StorageConfig> getEnabledList() {
        return storageConfigMapper.selectList(
                new LambdaQueryWrapper<StorageConfig>()
                        .eq(StorageConfig::getStatus, 1)
                        .orderByAsc(StorageConfig::getId));
    }

    public PageResult<StorageConfig> page(String name, String type, Integer status, int pageNo, int pageSize) {
        LambdaQueryWrapper<StorageConfig> wrapper = new LambdaQueryWrapper<>();
        wrapper.like(name != null, StorageConfig::getName, name)
                .eq(type != null, StorageConfig::getType, type)
                .eq(status != null, StorageConfig::getStatus, status)
                .orderByDesc(StorageConfig::getIsDefault)
                .orderByDesc(StorageConfig::getId);
        return PageResult.of(storageConfigMapper.selectPage(new Page<>(pageNo, pageSize), wrapper));
    }

    @CacheEvict(value = "storageConfig", allEntries = true)
    public Long create(StorageConfigSaveReqVO request) {
        requireUserConfiguration(request.getId());
        MediaIoBoundary.requireOutsideTransaction();
        StorageConfig config = buildConfig(request, null);
        transactions.executeWithoutResult(status -> {
            storageConfigMapper.insert(config);
            if (Boolean.TRUE.equals(config.getIsDefault())) {
                clearOtherDefaults(config.getId());
            }
        });
        return config.getId();
    }

    @CacheEvict(value = "storageConfig", allEntries = true)
    public void update(StorageConfigSaveReqVO request) {
        Long id = request.getId();
        if (id == null) {
            throw new BusinessException(400, "请选择要更新的存储配置");
        }
        requireUserConfiguration(id);
        MediaIoBoundary.requireOutsideTransaction();
        StorageConfig snapshot = getById(id);
        StorageConfig config = buildConfig(request, snapshot);
        transactions.executeWithoutResult(status -> {
            StorageConfig current = storageConfigMapper.selectForUpdate(id);
            if (current == null) {
                throw new BusinessException(404, "存储配置不存在");
            }
            if (!current.equals(snapshot)) {
                throw new BusinessException(409, "存储配置已更改，请刷新后重试");
            }
            updateGuards.orderedStream().forEach(guard -> guard.assertUpdatable(current, config));
            storageConfigMapper.update(config, new LambdaUpdateWrapper<StorageConfig>()
                    .eq(StorageConfig::getId, id)
                    .set(config.getAccessKey() == null, StorageConfig::getAccessKey, null)
                    .set(config.getSecretKey() == null, StorageConfig::getSecretKey, null)
                    .set(config.getProvider() == null, StorageConfig::getProvider, null));
            if (Boolean.TRUE.equals(config.getIsDefault())) {
                clearOtherDefaults(id);
            }
        });
        objectStorageClients.invalidate(id);
    }

    public StorageConfig prepareTest(StorageConfigSaveReqVO request) {
        MediaIoBoundary.requireOutsideTransaction();
        return buildConfig(request, request.getId() == null ? null : getById(request.getId()));
    }

    @CacheEvict(value = "storageConfig", allEntries = true)
    @Transactional
    public void delete(Long id) {
        requireUserConfiguration(id);
        if (storageConfigMapper.selectForUpdate(id) == null) {
            throw new BusinessException(404, "存储配置不存在");
        }
        referenceGuards.orderedStream().forEach(guard -> guard.assertDeletable(id));
        objectStorageClients.invalidate(id);
        storageConfigMapper.deleteById(id);
    }

    /**
     * 设置某个配置为默认
     */
    @CacheEvict(value = "storageConfig", allEntries = true)
    @Transactional
    public void setDefault(Long id) {
        requireUserConfiguration(id);
        // 先清除所有默认标记
        storageConfigMapper.update(null,
                new LambdaUpdateWrapper<StorageConfig>()
                        .set(StorageConfig::getIsDefault, false)
                        .eq(StorageConfig::getIsDefault, true));
        // 设置指定配置为默认
        if (storageConfigMapper.selectForUpdate(id) == null) {
            throw new BusinessException(404, "存储配置不存在");
        }
        storageConfigMapper.update(null, new LambdaUpdateWrapper<StorageConfig>()
                .eq(StorageConfig::getId, id).set(StorageConfig::getIsDefault, true));
    }

    /**
     * 清除指定 ID 之外的其他默认标记
     */
    private void clearOtherDefaults(Long excludeId) {
        storageConfigMapper.update(null,
                new LambdaUpdateWrapper<StorageConfig>()
                        .set(StorageConfig::getIsDefault, false)
                        .eq(StorageConfig::getIsDefault, true)
                        .ne(StorageConfig::getId, excludeId));
    }

    private void requireUserConfiguration(Long id) {
        if (Long.valueOf(BuiltInLocalStorage.CONFIG_ID).equals(id)) {
            throw new BusinessException(400, "内置本地存储为只读配置，不能修改或删除");
        }
    }

    private StorageConfig buildConfig(StorageConfigSaveReqVO reqVO, StorageConfig existing) {
        String access = ConfigSecrets.validate(reqVO.getAccessKey(), "Access Key", 256);
        String secret = ConfigSecrets.validate(reqVO.getSecretKey(), "Secret Key", 256);
        if (reqVO.isClearAccessKey() && access != null || reqVO.isClearSecretKey() && secret != null) {
            throw new BusinessException(400, "同一密钥不能同时填写和清空");
        }
        StorageConfig config = StorageConfig.builder()
                .id(existing != null ? existing.getId() : reqVO.getId())
                .name(valueOrExisting(reqVO.getName(), existing != null ? existing.getName() : null))
                .type(valueOrExisting(reqVO.getType(), existing != null ? existing.getType() : null))
                .provider(valueOrExisting(reqVO.getProvider(), existing != null ? existing.getProvider() : null))
                .endpoint(valueOrExisting(reqVO.getEndpoint(), existing != null ? existing.getEndpoint() : null))
                .bucketName(valueOrExisting(reqVO.getBucketName(), existing != null ? existing.getBucketName() : null))
                .region(valueOrExisting(reqVO.getRegion(), existing != null ? existing.getRegion() : null))
                .basePath(valueOrExisting(reqVO.getBasePath(), existing != null ? existing.getBasePath() : null))
                .customDomain(
                        valueOrExisting(reqVO.getCustomDomain(), existing != null ? existing.getCustomDomain() : null))
                .isDefault(reqVO.getIsDefault() != null ? reqVO.getIsDefault()
                        : existing != null ? existing.getIsDefault() : false)
                .status(reqVO.getStatus() != null ? reqVO.getStatus()
                        : existing != null ? existing.getStatus() : 1)
                .remark(valueOrExisting(reqVO.getRemark(), existing != null ? existing.getRemark() : null))
                .options(reqVO.getOptions() != null
                        ? StorageConfigOptions.toJson(reqVO.getOptions())
                        : existing != null ? existing.getOptions() : null)
                .build();

        if (StorageTypes.LOCAL.equals(StorageTypes.normalizeType(config.getType()))) {
            config.setType(StorageTypes.LOCAL);
            config.setProvider(null);
        } else if (StorageTypes.isObjectStorage(config.getType())) {
            config.setAccessKey(credential(access, reqVO.isClearAccessKey(),
                    existing == null ? null : existing.getAccessKey(), "Access Key"));
            config.setSecretKey(credential(secret, reqVO.isClearSecretKey(),
                    existing == null ? null : existing.getSecretKey(), "Secret Key"));
            config.setProvider(objectStorageConfigResolver.resolveProvider(config));
            config.setType(StorageTypes.S3);
            boolean tos = StorageProviderRegistry.VOLCENGINE_TOS.equals(config.getProvider());
            objectStorageConfigResolver.validateForSave(config, existing == null && tos);
            if (tos) {
                config.setOptions("{}");
            }
        } else {
            throw new BusinessException(400, "不支持的存储类型");
        }
        return config;
    }

    private String credential(String value, boolean clear, String stored, String label) {
        if (clear) {
            return null;
        }
        return value == null ? ConfigSecrets.retain(cipher, stored, label, 256) : cipher.write(value);
    }

    private String valueOrExisting(String value, String existing) {
        return value != null ? value : existing;
    }
}
