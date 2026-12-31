package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.entity.supervision.SelfHealCandidate;
import com.stonewu.fusion.mapper.supervision.SelfHealCandidateMapper;
import java.math.RoundingMode;
import java.math.BigDecimal;
import com.stonewu.fusion.service.supervision.kernel.AuthoritativePricingService;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.entity.supervision.DeliverySnapshot;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.mapper.supervision.DeliverySnapshotMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import org.springframework.beans.factory.annotation.Value;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.director.CritiqueReplay;
import com.stonewu.fusion.entity.supervision.director.CritiqueRule;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.director.CritiqueReplayMapper;
import com.stonewu.fusion.mapper.supervision.director.CritiqueRuleMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.RepairPinpointAnnotationMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ScreeningRoomNoteMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import org.springframework.context.ApplicationEventPublisher;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CritiqueRulePromotionService {
    private final ProjectMapper projects;
    private final DeliverySnapshotMapper snapshots;
    private final ShotTierRoutingPlanMapper routes;
    private final SelfHealCandidateMapper candidates;
    @Value("${afv.blast-radius.max-episodes:2}")
    private int maxEpisodes;
    @Value("${afv.blast-radius.max-units:500}")
    private long maxUnits;
    private final ChargeLedgerService charges;
    private final CritiqueRuleResolver resolver;
    private final ContinuityDecisionService decisions;
    private final ApplicationEventPublisher events;
    private final CritiqueRuleMapper rules;
    private final CritiqueReplayMapper replays;
    private final RepairPinpointAnnotationMapper annotations;
    private final ScreeningRoomNoteMapper notes;
    private final StoryboardItemMapper shots;
    private final StoryboardEpisodeMapper episodes;
    private final TargetGovernanceService governance;
    private final SupervisionPrincipalResolver principals;
    private final CanvasJson json;
    private final DirectorAuditLog audit;
    private final Phase2bOwnershipValidator ownership;

    public record Draft(String sourceKind, long sourceId, String constraintText, List<String> positiveExamples,
                        List<String> negativeExamples, List<Long> characterIds, List<Long> sceneIds,
                        int effectiveFromEpisode, int effectiveToEpisode, CritiqueRuleResolver.Tier priorityTier,
                        Integer priorityWeight, String conflictGroupKey) {
        public Draft(String sourceKind, long sourceId, String constraintText, List<String> positiveExamples,
                     List<String> negativeExamples, List<Long> characterIds, List<Long> sceneIds,
                     int effectiveFromEpisode, int effectiveToEpisode) {
            this(sourceKind, sourceId, constraintText, positiveExamples, negativeExamples, characterIds, sceneIds,
                    effectiveFromEpisode, effectiveToEpisode, null, null, null);
        }
    }

    public record Promotion(Draft draft, String blastRadiusDigest, boolean confirmBlastRadius) {
    }

    @Transactional(noRollbackFor = ConfirmationRequired.class)
    public View promote(long project, Promotion input, long actor) {
        if (input.draft() == null || !"CANVAS_REDLINE".equals(input.draft().sourceKind())) {
            throw SupervisionException.invalid("请选择已复验的画框批注");
        }
        charges.lockForRelease(project);
        projects.lock(project);
        SupervisionApproval.requireManager(PrincipalScope.current() == null);
        var draft = draft(project, input.draft(), actor);
        if ("ACTIVE".equals(draft.rule().getStatus())) {
            return draft;
        }
        // 仅在等待二次确认时保留草案，确保重试绑定原始规则编号、报价和回放。
        return change(project, draft.rule().getId(), new Confirmation(draft.rule().getVersion(), draft.replayDigest(),
                input.blastRadiusDigest(), input.confirmBlastRadius()), true);
    }

    private static final class ConfirmationRequired extends SupervisionException {
        ConfirmationRequired(Map<String, Object> details) {
            super(409, "BLAST_RADIUS_CONFIRMATION_REQUIRED", "请核对受影响分集和预计用量", details);
        }
    }

    public record Impact(Long shotId, String shotNumber, String lockState, int targetVersion, String reason) {
    }

    public record BlastRadius(List<Long> affectedUnfrozenEpisodeIds, int affectedShotCount,
                              long estimatedIncrementalUnits, List<Long> protectedFrozenEpisodeIds,
                              String blastRadiusDigest, boolean confirmationRequired) {
    }

    public record View(CritiqueRule rule, String replayDigest, List<Impact> potentialFalseImpactShots,
                       BlastRadius blastRadius) {
    }

    public record Confirmation(int version, String replayDigest, String blastRadiusDigest, boolean confirmBlastRadius) {
        public Confirmation(int version, String replayDigest) {
            this(version, replayDigest, null, false);
        }
    }

    private Set<Long> protectedEpisodes(long project) {
        return new TreeSet<>(snapshots.selectList(Wrappers.<DeliverySnapshot>lambdaQuery()
                .select(DeliverySnapshot::getEpisodeId).eq(DeliverySnapshot::getProjectId, project)
                .in(DeliverySnapshot::getStatus, "FROZEN", "DELIVERED")).stream()
                .map(DeliverySnapshot::getEpisodeId).toList());
    }

    private BlastRadius radius(CritiqueRule rule, String replayDigest) {
        long project = rule.getProjectId();
        var locked = protectedEpisodes(project);
        var protectedIds = new TreeSet<Long>();
        var affected = new TreeSet<Long>();
        var costs = new TreeMap<Long, List<Object>>();
        long units = 0;
        var scope = scope(rule);
        for (var shot : shots.projectShots(project)) {
            if (!matches(rule, scope, shot)) {
                continue;
            }
            long episode = shot.getStoryboardEpisodeId();
            if (locked.contains(episode)) {
                protectedIds.add(episode);
                continue;
            }
            if (alreadyRendered(rule, shot)) {
                continue;
            }
            affected.add(episode);
            var plan = routes.selectOne(Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                    .eq(ShotTierRoutingPlanEntity::getProjectId, project)
                    .eq(ShotTierRoutingPlanEntity::getShotId, shot.getId()));
            BigDecimal estimate = plan == null
                    ? AuthoritativePricingService.VIDEO_SECOND.multiply((shot.getDuration() == null
                    ? BigDecimal.valueOf(3.5) : shot.getDuration()).setScale(0, RoundingMode.CEILING))
                    : plan.getEstimatedComputeUnits();
            long cost = estimate.setScale(0, RoundingMode.CEILING).longValueExact();
            units = Math.addExact(units, cost);
            costs.put(shot.getId(), List.of(episode, shot.getVersion(), cost));
        }
        String digest = json.hash(List.of(project, rule.getId(), rule.getVersion(), rule.getStatus(), replayDigest,
                rule.getConstraintText(), costs, protectedIds, maxEpisodes, maxUnits));
        return new BlastRadius(List.copyOf(affected), costs.size(), units, List.copyOf(protectedIds),
                digest, affected.size() > maxEpisodes || units > maxUnits);
    }

    private boolean alreadyRendered(CritiqueRule rule, StoryboardItem shot) {
        return "CANVAS_REDLINE".equals(rule.getSourceKind())
                && (shot.getGeneratedVideoUrl() != null || shot.getVideoUrl() != null);
    }

    private record Scope(List<Long> characters, List<Long> scenes) {
    }

    private JsonNode array(String raw, String label) {
        if (raw != null && !raw.isBlank()) {
            try {
                var value = json.read(raw, JsonNode.class);
                if (value.isArray()) {
                    return value;
                }
            } catch (IllegalArgumentException | IllegalStateException malformed) {
                throw SupervisionException.invalid(label + "格式错误，请检查后重新保存");
            }
        }
        throw SupervisionException.invalid(label + "应为列表，请检查后重新保存");
    }

    private List<Long> ids(String raw, String label) {
        var result = new ArrayList<Long>();
        for (var value : array(raw, label)) {
            if ((!value.isTextual() && !value.isIntegralNumber()) || !value.asText().matches("[1-9][0-9]{0,18}")) {
                throw SupervisionException.invalid(label + "包含无效编号");
            }
            try {
                result.add(Long.parseLong(value.asText()));
            } catch (NumberFormatException overflow) {
                throw SupervisionException.invalid(label + "编号超出范围");
            }
        }
        return result;
    }

    private void validateExamples(String raw, String label) {
        var values = array(raw, label);
        if (values.isEmpty()) {
            throw SupervisionException.invalid("请至少填写一个" + label);
        }
        for (var example : values) {
            if (!example.isTextual() || example.textValue().isBlank()) {
                throw SupervisionException.invalid(label + "内容不能为空");
            }
        }
    }

    private Scope scope(CritiqueRule rule) {
        if (rule.getConstraintText() == null || rule.getConstraintText().isBlank()) {
            throw SupervisionException.invalid("请填写规则约束");
        }
        validateExamples(rule.getPositiveExamplesJson(), "正例");
        validateExamples(rule.getNegativeExamplesJson(), "反例");
        return new Scope(ids(rule.getCharacterIdsJson(), "适用角色"), ids(rule.getSceneIdsJson(), "适用场景"));
    }

    private boolean matches(CritiqueRule rule, Scope scope, StoryboardItem shot) {
        if (shot.getStoryboardEpisodeId() == null) {
            return false;
        }
        var episode = episodes.selectById(shot.getStoryboardEpisodeId());
        if (episode == null || episode.getEpisodeNumber() < rule.getEffectiveFromEpisode()
                || episode.getEpisodeNumber() > rule.getEffectiveToEpisode()) {
            return false;
        }
        var cast = shot.getCharacterIds() == null ? List.<Long>of() : ids(shot.getCharacterIds(), "镜头出场角色");
        return (scope.scenes().isEmpty() || scope.scenes().contains(shot.getStoryboardSceneId()))
                && (scope.characters().isEmpty() || !Collections.disjoint(scope.characters(), cast));
    }

    private List<Impact> replay(CritiqueRule rule) {
        var scope = scope(rule);
        var impacts = new ArrayList<Impact>();
        for (var shot : shots.projectShots(rule.getProjectId())) {
            if (matches(rule, scope, shot)) {
                var state = governance.getSnapshot(rule.getProjectId(), TargetKinds.SHOT, shot.getId());
                String reason = "集数在生效范围内" + (scope.scenes().isEmpty() ? "" : "，场景匹配")
                        + (scope.characters().isEmpty() ? "" : "，出场角色匹配");
                impacts.add(new Impact(shot.getId(), shot.getShotNumber(), state.state(), shot.getVersion(), reason));
            }
        }
        return impacts;
    }

    @Transactional
    public View draft(long project, Draft input, long actor) {
        charges.lockDispatch();
        projects.lock(project);
        if (input.conflictGroupKey() != null && !input.conflictGroupKey().matches("[A-Za-z0-9_.-]{1,96}")) {
            throw SupervisionException.invalid("请填写有效的互斥域");
        }
        if (input.constraintText() == null || input.constraintText().isBlank()
                || input.characterIds() == null || input.sceneIds() == null
                || input.effectiveFromEpisode() < 1 || input.effectiveToEpisode() < input.effectiveFromEpisode()) {
            throw SupervisionException.invalid("请填写约束、正反例、角色场景和有效集数");
        }
        for (var id : input.sceneIds()) {
            ownership.validateExistingTargetOwnership(project, TargetKinds.STORYBOARD_SCENE, id);
        }
        for (var id : input.characterIds()) {
            ownership.validateExistingTargetOwnership(project, TargetKinds.ASSET_ITEM, id);
        }
        if ("CANVAS_REDLINE".equals(input.sourceKind())) {
            var source = annotations.selectById(input.sourceId());
            if (source == null || source.getProjectId() != project || !TargetKinds.SHOT.equals(source.getTargetKind())) {
                throw SupervisionException.notFound("画框批注不存在");
            }
            if (!candidates.exists(Wrappers.<SelfHealCandidate>lambdaQuery()
                    .eq(SelfHealCandidate::getProjectId, project).eq(SelfHealCandidate::getShotId, source.getTargetId())
                    .eq(SelfHealCandidate::getStatus, "PROMOTED").eq(SelfHealCandidate::getEvidenceGrade, "REAL_VLM_AUDIO")
                    .likeRight(SelfHealCandidate::getRequestId, "canvas:" + source.getId() + ":"))) {
                throw new SupervisionException(409, "REDLINE_NOT_VERIFIED", "请先完成画框返修复验", Map.of());
            }
            var origin = episodes.selectById(ownership.findOwnedShot(project, source.getTargetId()).getStoryboardEpisodeId());
            if (input.effectiveFromEpisode() <= origin.getEpisodeNumber()) {
                throw SupervisionException.invalid("请选择画框所在集之后的生效范围");
            }
            for (var prior : list(project, null)) {
                if ("CANVAS_REDLINE".equals(prior.getSourceKind()) && !"REVOKED".equals(prior.getStatus())
                        && prior.getConstraintText().strip().equals(input.constraintText().strip())
                        && prior.getEffectiveFromEpisode() == input.effectiveFromEpisode()
                        && prior.getEffectiveToEpisode() == input.effectiveToEpisode()
                        && scope(prior).equals(new Scope(input.characterIds(), input.sceneIds()))
                        && json.read(prior.getPositiveExamplesJson(), JsonNode.class).equals(json.read(json.write(input.positiveExamples()), JsonNode.class))
                        && json.read(prior.getNegativeExamplesJson(), JsonNode.class).equals(json.read(json.write(input.negativeExamples()), JsonNode.class))
                        && Objects.equals(prior.getConflictGroupKey(), input.conflictGroupKey())
                        && Objects.equals(prior.getPriorityWeight(), Objects.requireNonNullElse(input.priorityWeight(), 0))
                        && prior.getPriorityTier().equals(Objects.requireNonNullElse(input.priorityTier(),
                                CritiqueRuleResolver.Tier.STYLE_PREFERENCE).name())) {
                    if ("DRAFT_REPLAYED".equals(prior.getStatus())) {
                        var current = replay(prior);
                        String digest = json.hash(List.of(prior.getId(), input, current));
                        if (!digest.equals(replayDigest(project, prior.getId()))) {
                            replays.update(null, Wrappers.<CritiqueReplay>lambdaUpdate()
                                    .eq(CritiqueReplay::getProjectId, project).eq(CritiqueReplay::getRuleId, prior.getId())
                                    .set(CritiqueReplay::getImpactsJson, json.write(current))
                                    .set(CritiqueReplay::getReplayDigest, digest));
                        }
                    }
                    return view(prior);
                }
            }
        } else if ("SCREENING_NOTE".equals(input.sourceKind())) {
            var source = notes.selectById(input.sourceId());
            if (source == null || source.getProjectId() != project) {
                throw SupervisionException.notFound("看片批注不存在");
            }
        } else {
            throw SupervisionException.invalid("请选择画框或看片批注");
        }
        var rule = new CritiqueRule();
        rule.setProjectId(project);
        rule.setSourceId(input.sourceId());
        rule.setSourceKind(input.sourceKind());
        rule.setConstraintText(input.constraintText());
        rule.setPositiveExamplesJson(json.write(input.positiveExamples()));
        rule.setNegativeExamplesJson(json.write(input.negativeExamples()));
        rule.setCharacterIdsJson(json.write(input.characterIds()));
        rule.setSceneIdsJson(json.write(input.sceneIds()));
        rule.setEffectiveFromEpisode(input.effectiveFromEpisode());
        rule.setEffectiveToEpisode(input.effectiveToEpisode());
        rule.setPriorityTier(Objects.requireNonNullElse(input.priorityTier(), CritiqueRuleResolver.Tier.STYLE_PREFERENCE).name());
        rule.setPriorityWeight(Objects.requireNonNullElse(input.priorityWeight(), 0));
        rule.setConflictGroupKey(input.conflictGroupKey());
        rule.setStatus("DRAFT_REPLAYED");
        rule.setVersion(0);
        rule.setCreatedAt(LocalDateTime.now());
        var impacts = replay(rule);
        rules.insert(rule);
        var check = new CritiqueReplay();
        check.setProjectId(project);
        check.setRuleId(rule.getId());
        check.setImpactsJson(json.write(impacts));
        check.setReplayDigest(json.hash(List.of(rule.getId(), input, impacts)));
        check.setCreatedAt(LocalDateTime.now());
        replays.insert(check);
        audit.append(project, rule.getId(), "RULE_DRAFTED", actor, 0);
        return new View(rule, check.getReplayDigest(), impacts, radius(rule, check.getReplayDigest()));
    }

    public List<CritiqueRule> list(long project, String status) {
        return rules.selectList(Wrappers.<CritiqueRule>lambdaQuery().eq(CritiqueRule::getProjectId, project)
                .eq(status != null, CritiqueRule::getStatus, status).orderByAsc(CritiqueRule::getId));
    }

    public List<String> constraints(long project, long id) {
        return effective(project, id).stream().map(CritiqueRule::getConstraintText).toList();
    }

    public List<String> instructions(long project, long id) {
        return effective(project, id).stream().map(CritiqueRuleResolver::instruction).toList();
    }

    public List<CritiqueRule> effective(long project, long id) {
        var active = list(project, "ACTIVE");
        if (active.isEmpty()) {
            return List.of();
        }
        var shot = ownership.findOwnedShot(project, id);
        if (shot == null) {
            throw SupervisionException.notFound("镜头不存在，请刷新");
        }
        return resolve(project, active, shot, null, true);
    }

    private List<CritiqueRule> resolve(long project, List<CritiqueRule> active, StoryboardItem shot,
                                       Long actor, boolean executing) {
        var cast = shot.getCharacterIds() == null ? List.<Long>of() : ids(shot.getCharacterIds(), "出场角色");
        return resolve(project, active, shot, actor, executing, cast);
    }

    private List<CritiqueRule> resolve(long project, List<CritiqueRule> active, StoryboardItem shot,
                                       Long actor, boolean executing, List<Long> cast) {
        if (shot.getStoryboardEpisodeId() != null && protectedEpisodes(project).contains(shot.getStoryboardEpisodeId())) {
            return List.of();
        }
        var applicable = active.stream().filter(r -> matches(r, scope(r), shot) && !alreadyRendered(r, shot)).toList();
        var selected = new TreeSet<>(CritiqueRuleResolver.ORDER);
        for (Long character : cast.isEmpty() ? Collections.<Long>singletonList(null) : cast) {
            var resolution = resolver.resolve(applicable.stream().filter(rule -> {
                var characters = scope(rule).characters();
                return characters.isEmpty() || characters.contains(character);
            }).toList());
            selected.addAll(resolution.effective());
            for (var group : resolution.conflicts()) {
                var conflict = new ContinuityDecisionService.Conflict(project, group, List.of(shot.getId()));
                if (executing) {
                    events.publishEvent(conflict);
                    throw new SupervisionException(409, "CRITIQUE_RULE_CONFLICT", "导演规则冲突，请先裁决",
                            Map.of("shotId", shot.getId()));
                }
                decisions.conflict(conflict, actor);
            }
        }
        return List.copyOf(selected);
    }

    public record AssetScope(Long episode, Long shot, CritiqueRule rule) {
    }

    public List<AssetScope> forAsset(long project, long item) {
        var active = list(project, "ACTIVE");
        if (active.isEmpty()) {
            return List.of();
        }
        ownership.validateExistingTargetOwnership(project, TargetKinds.ASSET_ITEM, item);
        boolean referenced = false;
        var result = new ArrayList<AssetScope>();
        for (var shot : shots.projectShots(project)) {
            if (ShotExecutionCompiler.assetIds(shot.getCharacterIds()).contains(item)
                    || ShotExecutionCompiler.assetIds(shot.getPropIds()).contains(item)
                    || Objects.equals(shot.getSceneAssetItemId(), item)) {
                referenced = true;
                for (var rule : resolve(project, active, shot, null, true, List.of(item))) {
                    result.add(new AssetScope(shot.getStoryboardEpisodeId(), shot.getId(), rule));
                }
            }
        }
        if (referenced) {
            return result;
        }
        // 尚无镜头引用的独立资产，仅下发无场景限制且明确适用于该资产的约束。
        var applicable = active.stream().filter(r -> scope(r).scenes().isEmpty()
                && (scope(r).characters().isEmpty() || scope(r).characters().contains(item))).toList();
        for (var start : applicable.stream().map(CritiqueRule::getEffectiveFromEpisode).distinct().toList()) {
            var resolution = resolver.resolve(applicable.stream().filter(r -> start >= r.getEffectiveFromEpisode()
                    && start <= r.getEffectiveToEpisode()).toList());
            for (var group : resolution.conflicts()) {
                events.publishEvent(new ContinuityDecisionService.Conflict(project, group, List.of()));
                throw new SupervisionException(409, "CRITIQUE_RULE_CONFLICT", "导演规则冲突，请先裁决", Map.of());
            }
            resolution.effective().forEach(r -> result.add(new AssetScope(null, null, r)));
        }
        return result.stream().distinct().toList();
    }

    public View replay(long project, long id) {
        var saved = get(project, id);
        return new View(saved.rule(), saved.replayDigest(), replay(saved.rule()), saved.blastRadius());
    }

    public void captureInheritedReplay(long project, long id) {
        var rule = rules.selectById(id);
        if (rule == null || rule.getProjectId() != project || rule.getInheritedFromRuleId() == null) {
            throw SupervisionException.notFound("继承规则不存在");
        }
        var impacts = replay(rule);
        if (rule.getConflictGroupKey() != null) {
            var active = list(project, "ACTIVE");
            for (var impact : impacts) {
                resolve(project, active, shots.selectById(impact.shotId()), null, false);
            }
        }
        var check = new CritiqueReplay();
        check.setProjectId(rule.getProjectId());
        check.setRuleId(rule.getId());
        check.setImpactsJson(json.write(impacts));
        check.setReplayDigest(json.hash(List.of(rule, impacts)));
        check.setCreatedAt(LocalDateTime.now());
        replays.insert(check);
    }

    public String replayDigest(long project, long ruleId) {
        var record = replays.selectOne(Wrappers.<CritiqueReplay>lambdaQuery()
                .select(CritiqueReplay::getReplayDigest)
                .eq(CritiqueReplay::getRuleId, ruleId).eq(CritiqueReplay::getProjectId, project));
        return record == null ? null : record.getReplayDigest();
    }

    private View view(CritiqueRule rule) {
        var record = replays.selectOne(Wrappers.<CritiqueReplay>lambdaQuery()
                .eq(CritiqueReplay::getRuleId, rule.getId()).eq(CritiqueReplay::getProjectId, rule.getProjectId()));
        if (record == null || record.getReplayDigest() == null || record.getImpactsJson() == null) {
            throw ApprovalDependencyDigestService.stale();
        }
        try {
            List<Impact> impacts = json.read(record.getImpactsJson(), new TypeReference<>() {
            });
            if (impacts == null || impacts.contains(null)) {
                throw SupervisionException.invalid("回放清单不完整，请重新草拟规则");
            }
            return new View(rule, record.getReplayDigest(), impacts, radius(rule, record.getReplayDigest()));
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw SupervisionException.invalid("回放清单格式错误，请重新草拟规则");
        }
    }

    public View get(long project, long id) {
        var rule = rules.selectById(id);
        if (rule == null || rule.getProjectId() != project) {
            throw SupervisionException.notFound("规则不存在");
        }
        return view(rule);
    }

    @Transactional
    public View change(long project, long id, Confirmation confirm, boolean activate) {
        charges.lockForRelease(project);
        projects.lock(project);
        SupervisionApproval.requireManager(PrincipalScope.current() == null);
        var actor = principals.require(project, true);
        SupervisionApproval.requireManager(principals.canForceRelease(project, actor));
        var rule = rules.selectOne(Wrappers.<CritiqueRule>lambdaQuery().eq(CritiqueRule::getProjectId, project)
                .eq(CritiqueRule::getId, id).last("FOR UPDATE"));
        if (rule == null) {
            throw SupervisionException.notFound("规则不存在");
        }
        var saved = view(rule);
        if (rule.getVersion() != confirm.version() || !(activate ? "DRAFT_REPLAYED" : "ACTIVE").equals(rule.getStatus())
                || activate && (!saved.replayDigest().equals(confirm.replayDigest())
                || !saved.potentialFalseImpactShots().equals(replay(rule)))) {
            throw ApprovalDependencyDigestService.stale();
        }
        var impact = saved.blastRadius();
        if ((impact.confirmationRequired() || confirm.confirmBlastRadius()) && (!confirm.confirmBlastRadius()
                || !impact.blastRadiusDigest().equals(confirm.blastRadiusDigest()))) {
            throw new ConfirmationRequired(json.read(json.write(impact), new TypeReference<Map<String, Object>>() {
                    }));
        }
        rule.setStatus(activate ? "ACTIVE" : "REVOKED");
        rule.setVersion(rule.getVersion() + 1);
        rules.updateById(rule);
        if (rule.getConflictGroupKey() != null) {
            var active = list(project, "ACTIVE");
            for (var shot : shots.projectShots(project)) {
                if (matches(rule, scope(rule), shot)) {
                    resolve(project, active, shot, actor.userId(), false);
                }
            }
        }
        audit.append(project, id, "RULE_" + rule.getStatus(), actor.userId(), rule.getVersion());
        return saved;
    }
}
