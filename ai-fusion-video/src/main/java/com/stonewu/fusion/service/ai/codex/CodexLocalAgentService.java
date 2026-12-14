package com.stonewu.fusion.service.ai.codex;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.mapper.ai.ApiConfigMapper;
import com.stonewu.fusion.service.ai.catalog.ProviderModelCandidate;
import com.stonewu.fusion.service.ai.catalog.ProviderSetupResult;
import com.stonewu.fusion.service.ai.catalog.ProviderSetupWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class CodexLocalAgentService {
    private static final List<ProviderModelCandidate> MODELS = List.of(new ProviderModelCandidate(
            CodexLocalAgent.MODEL_CODE, CodexLocalAgent.MODEL_NAME, 1, CodexLocalAgent.PROVIDER_ID,
            null, null, null, null));

    private final CodexCliRuntime runtime;
    private final ApiConfigMapper configs;
    private final ProviderSetupWriter writer;

    @Transactional(propagation = Propagation.NEVER)
    public CodexCliRuntime.Discovery discover() {
        return runtime.discover();
    }

    @Transactional(propagation = Propagation.NEVER)
    public ProviderSetupResult add() {
        var status = runtime.discover();
        if (!"ready".equals(status.status())) {
            throw new BusinessException(409, status.message());
        }
        var saved = existingConfig();
        if (saved != null) {
            return saveModel(saved);
        }

        var config = ApiConfig.builder().name(CodexLocalAgent.MODEL_NAME)
                .providerId(CodexLocalAgent.PROVIDER_ID).platform(CodexLocalAgent.PROVIDER_ID)
                .textProtocol(CodexLocalAgent.PROVIDER_ID).autoAppendV1Path(false).build();
        try {
            return writer.save(config, MODELS, CodexLocalAgent.SETUP_KEY, CodexLocalAgent.SETUP_KEY);
        } catch (DuplicateKeyException concurrent) {
            var winner = existingConfig();
            if (winner == null) {
                throw concurrent;
            }
            return saveModel(winner);
        }
    }

    private ApiConfig existingConfig() {
        return configs.selectOne(new LambdaQueryWrapper<ApiConfig>()
                .eq(ApiConfig::getProviderSetupKey, CodexLocalAgent.SETUP_KEY));
    }

    private ProviderSetupResult saveModel(ApiConfig config) {
        if (!Integer.valueOf(1).equals(config.getStatus())) {
            throw new BusinessException(409, "请先启用现有的本地 Codex 配置");
        }
        return writer.save(config, MODELS, CodexLocalAgent.SETUP_KEY, CodexLocalAgent.SETUP_KEY);
    }
}
