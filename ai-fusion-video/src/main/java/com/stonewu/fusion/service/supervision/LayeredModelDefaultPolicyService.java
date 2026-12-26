package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.Optional;
import java.util.Map;
import java.util.List;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.mapper.ai.ApiConfigMapper;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.mapper.ai.AiModelMapper;
import com.stonewu.fusion.mapper.supervision.ModelDefaultPolicyMapper;
import com.stonewu.fusion.entity.supervision.ModelDefaultPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class LayeredModelDefaultPolicyService {
    public enum Layer {
        ROLE, PROJECT, USER, SYSTEM, PERMIT
    }

    private final ModelDefaultPolicyMapper defaults;
    private final AiModelMapper models;
    private final ApiConfigMapper channels;
    private final SupervisionPrincipalResolver principals;

    public record Entry(String layer, String subject, String modality, String modelId, String apiConfigId) {
    }

    private void requireManager(long project) {
        var principal = principals.require(project, true);
        if (!principals.canForceRelease(project, principal)) {
            throw new SupervisionException(403, "MODEL_POLICY_DENIED", "请联系项目管理员配置模型", Map.of());
        }
    }

    public List<Entry> list(long project) {
        requireManager(project);
        return defaults.selectList(Wrappers.<ModelDefaultPolicy>lambdaQuery()
                        .eq(ModelDefaultPolicy::getProjectId, project).orderByAsc(ModelDefaultPolicy::getId))
                .stream().map(row -> new Entry(row.getLayer(), row.getSubjectKey(), row.getModality(),
                        row.getModelId().toString(), row.getApiConfigId().toString())).toList();
    }

    @Transactional
    public void put(long project, Layer layer, String subject, GenerationKind kind, long modelId) {
        requireManager(project);
        if (layer == null || kind == null || modelId <= 0) {
            throw SupervisionException.invalid("请指定有效的策略层级、生成类型和模型编号");
        }
        if (subject == null || subject.length() > 96 || subject.isBlank() || !subject.equals(subject.trim())
                || (layer == Layer.PROJECT || layer == Layer.SYSTEM) && !"*".equals(subject)
                || layer == Layer.PERMIT && !Long.toString(modelId).equals(subject)
                || layer == Layer.USER && !subject.matches("[1-9][0-9]*")) {
            throw SupervisionException.invalid("请选择有效的默认模型作用范围");
        }
        var model = models.selectById(modelId);
        if (!active(model, kind) || layer != Layer.PERMIT && !permitted(project, model, kind)) {
            throw denied();
        }
        var row = lookup(project, layer, subject, kind);
        if (row == null) {
            row = new ModelDefaultPolicy();
            row.setProjectId(project);
            row.setLayer(layer.name());
            row.setSubjectKey(subject);
            row.setModality(kind.name());
        }
        row.setModelId(modelId);
        row.setApiConfigId(model.getApiConfigId());
        if (row.getId() == null) {
            defaults.insert(row);
        } else {
            defaults.updateById(row);
        }
    }

    private ModelDefaultPolicy lookup(long project, Layer layer, String subject, GenerationKind kind) {
        return defaults.selectOne(Wrappers.<ModelDefaultPolicy>lambdaQuery()
                .eq(ModelDefaultPolicy::getProjectId, project).eq(ModelDefaultPolicy::getLayer, layer.name())
                .eq(ModelDefaultPolicy::getSubjectKey, subject).eq(ModelDefaultPolicy::getModality, kind.name()));
    }

    public Optional<AiModel> resolve(long project, String role, long user, GenerationKind kind) {
        for (var layer : List.of(Layer.ROLE, Layer.PROJECT, Layer.USER, Layer.SYSTEM)) {
            String key = switch (layer) {
                case ROLE -> role;
                case USER -> Long.toString(user);
                default -> "*";
            };
            var row = lookup(project, layer, key, kind);
            if (row != null) {
                var model = require(project, row.getModelId(), kind);
                if (!row.getApiConfigId().equals(model.getApiConfigId())) {
                    throw denied();
                }
                return Optional.of(model);
            }
        }
        return Optional.empty();
    }

    public AiModel require(long project, long id, GenerationKind kind) {
        var model = models.selectById(id);
        if (!active(model, kind) || !permitted(project, model, kind)) {
            throw denied();
        }
        return model;
    }

    public boolean restricted(long project, GenerationKind kind) {
        return defaults.exists(Wrappers.<ModelDefaultPolicy>lambdaQuery()
                .eq(ModelDefaultPolicy::getProjectId, project).eq(ModelDefaultPolicy::getModality, kind.name())
                .eq(ModelDefaultPolicy::getLayer, Layer.PERMIT.name()));
    }

    public boolean hasVideoCatalog(long project) {
        return restricted(project, GenerationKind.VIDEO)
                || models.exists(Wrappers.<AiModel>lambdaQuery().eq(AiModel::getModelType, 3));
    }

    public Optional<AiModel> video(long project, String code) {
        var candidates = models.selectList(Wrappers.<AiModel>lambdaQuery()
                        .eq(AiModel::getCode, code).eq(AiModel::getModelType, 3).eq(AiModel::getStatus, 1))
                .stream().filter(model -> active(model, GenerationKind.VIDEO)
                        && permitted(project, model, GenerationKind.VIDEO)).toList();
        return candidates.size() == 1 ? Optional.of(candidates.getFirst()) : Optional.empty();
    }

    private boolean active(AiModel model, GenerationKind kind) {
        if (model == null || !Integer.valueOf(1).equals(model.getStatus()) || model.getApiConfigId() == null
                || !Integer.valueOf(kind == GenerationKind.IMAGE ? 2 : 3).equals(model.getModelType())
                || model.getMaxConcurrency() == null || model.getMaxConcurrency() < 1) {
            return false;
        }
        var api = channels.selectById(model.getApiConfigId());
        return api != null && Integer.valueOf(1).equals(api.getStatus());
    }

    private boolean permitted(long project, AiModel model, GenerationKind kind) {
        if (!restricted(project, kind)) {
            return true;
        }
        var permit = lookup(project, Layer.PERMIT, model.getId().toString(), kind);
        return permit != null && permit.getApiConfigId().equals(model.getApiConfigId());
    }

    private SupervisionException denied() {
        return new SupervisionException(403, "MODEL_NOT_PERMITTED", "模型已停用或不在项目许可范围内", Map.of());
    }
}
