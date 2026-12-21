package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.AestheticMemoryEntity;
import com.stonewu.fusion.mapper.supervision.AestheticMemoryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 能力五：人类审美与连续性约束记忆沉淀与 Agent 上下文回流服务
 */
@Service
@RequiredArgsConstructor
public class AestheticMemoryService {
    public static final String TYPE_EXEMPLAR = "EXEMPLAR";
    public static final String TYPE_DEFECT_AVOIDANCE = "DEFECT_AVOIDANCE";
    public static final String TYPE_DIRECTIVE = "DIRECTIVE";
    private static final Set<String> VALID_TYPES = Set.of(TYPE_EXEMPLAR, TYPE_DEFECT_AVOIDANCE, TYPE_DIRECTIVE);

    private final AestheticMemoryMapper memoryMapper;

    public record AestheticContext(
            Long projectId,
            List<AestheticMemoryEntity> exemplars,
            List<AestheticMemoryEntity> avoidanceRules,
            List<AestheticMemoryEntity> directives,
            String promptConstraintBlock) {
    }

    @Cacheable(value = "supervisionAesthetic", key = "#projectId")
    public AestheticContext getProjectContext(Long projectId) {
        List<AestheticMemoryEntity> activeRules = memoryMapper.selectList(
                Wrappers.<AestheticMemoryEntity>lambdaQuery()
                        .eq(AestheticMemoryEntity::getProjectId, projectId)
                        .eq(AestheticMemoryEntity::getActive, 1)
                        .orderByDesc(AestheticMemoryEntity::getHitCount)
                        .orderByDesc(AestheticMemoryEntity::getUpdateTime));
        List<AestheticMemoryEntity> exemplars = new ArrayList<>();
        List<AestheticMemoryEntity> avoidance = new ArrayList<>();
        List<AestheticMemoryEntity> directives = new ArrayList<>();
        for (AestheticMemoryEntity rule : activeRules) {
            if (TYPE_EXEMPLAR.equals(rule.getRuleType())) {
                exemplars.add(rule);
            } else if (TYPE_DEFECT_AVOIDANCE.equals(rule.getRuleType())) {
                avoidance.add(rule);
            } else {
                directives.add(rule);
            }
        }
        String block = buildPromptConstraintBlock(exemplars, avoidance, directives);
        return new AestheticContext(projectId, exemplars, avoidance, directives, block);
    }

    public List<AestheticMemoryEntity> listAll(Long projectId, String ruleType, Boolean activeOnly) {
        var query = Wrappers.<AestheticMemoryEntity>lambdaQuery()
                .eq(AestheticMemoryEntity::getProjectId, projectId);
        if (ruleType != null && !ruleType.isBlank()) {
            query.eq(AestheticMemoryEntity::getRuleType, normalizeRuleType(ruleType));
        }
        if (Boolean.TRUE.equals(activeOnly)) {
            query.eq(AestheticMemoryEntity::getActive, 1);
        }
        query.orderByDesc(AestheticMemoryEntity::getActive)
                .orderByDesc(AestheticMemoryEntity::getHitCount)
                .orderByDesc(AestheticMemoryEntity::getUpdateTime);
        return memoryMapper.selectList(query);
    }

    @CacheEvict(value = "supervisionAesthetic", key = "#projectId")
    @Transactional(rollbackFor = Exception.class)
    public AestheticMemoryEntity createManualRule(Long projectId, String ruleType, String title, String content,
                                                  String defectTag, String targetKind, Long targetId,
                                                  String mediaUrl, Long actorId) {
        String type = normalizeRuleType(ruleType);
        if (title == null || title.isBlank() || content == null || content.isBlank()) {
            throw SupervisionException.invalid("审美约束标题和内容不能为空");
        }
        String normalizedTag = (defectTag == null || defectTag.isBlank()) ? null : DefectTag.parse(defectTag).name();
        String normalizedKind = (targetKind == null || targetKind.isBlank()) ? null : TargetKinds.normalize(targetKind);
        LocalDateTime now = LocalDateTime.now();
        AestheticMemoryEntity entity = AestheticMemoryEntity.builder()
                .projectId(projectId)
                .ruleType(type)
                .title(title.trim())
                .content(content.trim())
                .defectTag(normalizedTag)
                .targetKind(normalizedKind)
                .targetId(targetId)
                .mediaUrl(mediaUrl)
                .source("MANUAL")
                .hitCount(1)
                .active(1)
                .createdBy(actorId)
                .createTime(now)
                .updateTime(now)
                .build();
        memoryMapper.insert(entity);
        return entity;
    }

    @CacheEvict(value = "supervisionAesthetic", key = "#projectId")
    @Transactional(rollbackFor = Exception.class)
    public AestheticMemoryEntity updateRule(Long projectId, Long ruleId, String title, String content,
                                            Boolean active) {
        AestheticMemoryEntity entity = memoryMapper.selectById(ruleId);
        if (entity == null || !projectId.equals(entity.getProjectId())) {
            throw SupervisionException.notFound("审美约束规则不存在");
        }
        if (title != null && !title.isBlank()) {
            entity.setTitle(title.trim());
        }
        if (content != null && !content.isBlank()) {
            entity.setContent(content.trim());
        }
        if (active != null) {
            entity.setActive(active ? 1 : 0);
        }
        entity.setUpdateTime(LocalDateTime.now());
        memoryMapper.updateById(entity);
        return entity;
    }

    @CacheEvict(value = "supervisionAesthetic", key = "#projectId")
    @Transactional(rollbackFor = Exception.class)
    public void deleteRule(Long projectId, Long ruleId) {
        AestheticMemoryEntity entity = memoryMapper.selectById(ruleId);
        if (entity == null || !projectId.equals(entity.getProjectId())) {
            throw SupervisionException.notFound("审美约束规则不存在");
        }
        memoryMapper.deleteById(ruleId);
    }

    @CacheEvict(value = "supervisionAesthetic", key = "#projectId")
    @Transactional(rollbackFor = Exception.class)
    public void recordExemplar(Long projectId, String targetKind, Long targetId, String title,
                               String description, String mediaUrl, Long actorId) {
        String normalizedKind = TargetKinds.normalize(targetKind);
        AestheticMemoryEntity existing = memoryMapper.selectOne(
                Wrappers.<AestheticMemoryEntity>lambdaQuery()
                        .eq(AestheticMemoryEntity::getProjectId, projectId)
                        .eq(AestheticMemoryEntity::getRuleType, TYPE_EXEMPLAR)
                        .eq(AestheticMemoryEntity::getTargetKind, normalizedKind)
                        .eq(AestheticMemoryEntity::getTargetId, targetId));
        LocalDateTime now = LocalDateTime.now();
        String safeTitle = (title == null || title.isBlank())
                ? "锁稿标杆：" + normalizedKind + " #" + targetId
                : title.trim();
        String safeContent = (description == null || description.isBlank())
                ? "人类审片定稿基准产物，后续同角色/同场景及续集生成须对齐此视觉风格与连续性。"
                : description.trim();
        if (existing != null) {
            existing.setTitle(safeTitle);
            existing.setContent(safeContent);
            if (mediaUrl != null && !mediaUrl.isBlank()) {
                existing.setMediaUrl(mediaUrl);
            }
            existing.setHitCount((existing.getHitCount() == null ? 0 : existing.getHitCount()) + 1);
            existing.setActive(1);
            existing.setUpdateTime(now);
            memoryMapper.updateById(existing);
            return;
        }
        AestheticMemoryEntity created = AestheticMemoryEntity.builder()
                .projectId(projectId)
                .ruleType(TYPE_EXEMPLAR)
                .title(safeTitle)
                .content(safeContent)
                .targetKind(normalizedKind)
                .targetId(targetId)
                .mediaUrl(mediaUrl)
                .source("AUTO_SIGN_OFF")
                .hitCount(1)
                .active(1)
                .createdBy(actorId)
                .createTime(now)
                .updateTime(now)
                .build();
        memoryMapper.insert(created);
    }

    @CacheEvict(value = "supervisionAesthetic", key = "#projectId")
    @Transactional(rollbackFor = Exception.class)
    public void recordRejectionFeedback(Long projectId, String targetKind, Long targetId,
                                        List<String> defectTags, String note, Long actorId) {
        LocalDateTime now = LocalDateTime.now();
        String normalizedKind = targetKind == null ? null : TargetKinds.normalize(targetKind);
        if (defectTags != null) {
            for (String rawTag : defectTags) {
                DefectTag tag = DefectTag.parse(rawTag);
                AestheticMemoryEntity existing = memoryMapper.selectOne(
                        Wrappers.<AestheticMemoryEntity>lambdaQuery()
                                .eq(AestheticMemoryEntity::getProjectId, projectId)
                                .eq(AestheticMemoryEntity::getRuleType, TYPE_DEFECT_AVOIDANCE)
                                .eq(AestheticMemoryEntity::getDefectTag, tag.name()));
                String appendedNote = (note == null || note.isBlank()) ? "" : "；近期人工批注：" + note.trim();
                if (existing != null) {
                    existing.setHitCount((existing.getHitCount() == null ? 0 : existing.getHitCount()) + 1);
                    if (!appendedNote.isBlank() && !existing.getContent().contains(note.trim())) {
                        String merged = existing.getContent() + appendedNote;
                        existing.setContent(merged.length() > 1500 ? merged.substring(0, 1500) : merged);
                    }
                    existing.setActive(1);
                    existing.setUpdateTime(now);
                    memoryMapper.updateById(existing);
                } else {
                    AestheticMemoryEntity created = AestheticMemoryEntity.builder()
                            .projectId(projectId)
                            .ruleType(TYPE_DEFECT_AVOIDANCE)
                            .title("规避高频缺陷：" + tag.getLabel())
                            .content(tag.getGuidance() + appendedNote)
                            .defectTag(tag.name())
                            .targetKind(normalizedKind)
                            .targetId(targetId)
                            .source("AUTO_REJECT")
                            .hitCount(1)
                            .active(1)
                            .createdBy(actorId)
                            .createTime(now)
                            .updateTime(now)
                            .build();
                    memoryMapper.insert(created);
                }
            }
        }
        if ((defectTags == null || defectTags.isEmpty()) && note != null && !note.isBlank()) {
            AestheticMemoryEntity directive = AestheticMemoryEntity.builder()
                    .projectId(projectId)
                    .ruleType(TYPE_DIRECTIVE)
                    .title("审片整改指令")
                    .content(note.trim())
                    .targetKind(normalizedKind)
                    .targetId(targetId)
                    .source("AUTO_REJECT")
                    .hitCount(1)
                    .active(1)
                    .createdBy(actorId)
                    .createTime(now)
                    .updateTime(now)
                    .build();
            memoryMapper.insert(directive);
        }
    }

    private String normalizeRuleType(String ruleType) {
        if (ruleType == null || ruleType.isBlank()) {
            throw SupervisionException.invalid("规则类型不能为空");
        }
        String upper = ruleType.trim().toUpperCase();
        if (!VALID_TYPES.contains(upper)) {
            throw SupervisionException.invalid("不支持的审美约束类型: " + ruleType);
        }
        return upper;
    }

    private String buildPromptConstraintBlock(List<AestheticMemoryEntity> exemplars,
                                              List<AestheticMemoryEntity> avoidance,
                                              List<AestheticMemoryEntity> directives) {
        StringBuilder sb = new StringBuilder();
        if (!exemplars.isEmpty()) {
            sb.append("【正向锁稿标杆】\n");
            for (AestheticMemoryEntity item : exemplars) {
                sb.append("- ").append(item.getTitle()).append("（")
                        .append(item.getTargetKind()).append("#").append(item.getTargetId()).append("）：")
                        .append(item.getContent());
                if (item.getMediaUrl() != null && !item.getMediaUrl().isBlank()) {
                    sb.append(" [参考媒体: ").append(item.getMediaUrl()).append("]");
                }
                sb.append("\n");
            }
        }
        if (!avoidance.isEmpty()) {
            sb.append("【高频缺陷规避规则】\n");
            for (AestheticMemoryEntity item : avoidance) {
                sb.append("- [").append(item.getDefectTag()).append(" x").append(item.getHitCount()).append("] ")
                        .append(item.getContent()).append("\n");
            }
        }
        if (!directives.isEmpty()) {
            sb.append("【人类导演审美指令】\n");
            for (AestheticMemoryEntity item : directives) {
                sb.append("- ").append(item.getTitle()).append("：").append(item.getContent()).append("\n");
            }
        }
        return sb.toString().trim();
    }
}
