package com.stonewu.fusion.service.supervision.phase5b;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.director.CritiqueRule;
import com.stonewu.fusion.mapper.supervision.director.CritiqueRuleMapper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VoiceCastBindingEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ShotRecipeEntity;
import com.stonewu.fusion.entity.supervision.phase3a.EpistemicFactStateEntity;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeForeshadowLedgerEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VisualAnchorMatrixEntity;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VoiceCastBindingMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ShotRecipeMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.EpistemicFactStateMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeForeshadowLedgerMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.VisualAnchorMatrixMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.CanonicalTargetKey;
import com.stonewu.fusion.service.supervision.CritiqueRulePromotionService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.LongUnaryOperator;

import static com.stonewu.fusion.dto.supervision.phase5b.Phase5b.denied;

@Component
@RequiredArgsConstructor
class SeriesInheritance {
    private final VoiceCastBindingMapper voices;
    private final ShotRecipeMapper recipes;
    private final EpistemicFactStateMapper facts;
    private final NarrativeForeshadowLedgerMapper threads;
    private final VisualAnchorMatrixMapper anchors;
    private final CritiqueRulePromotionService rules;
    private final AssetItemMapper items;
    private final StoryboardSceneMapper scenes;
    private final Phase2bOwnershipValidator boards;
    private final CritiqueRuleMapper inheritedRules;
    private final CanvasJson json;

    record Source(List<EpistemicFactStateEntity> facts, List<NarrativeForeshadowLedgerEntity> threads,
                  List<VisualAnchorMatrixEntity> anchors, List<VoiceCastBindingEntity> voices,
                  List<CritiqueRule> rules, List<ShotRecipeEntity> recipes) {
    }

    record Transfer(long source, long target, long actor, int finale, StoryboardEpisode entry, int end,
                    Map<String, String> bindings, LongUnaryOperator asset) {
        int inheritedEnd(int from, Integer to) {
            // 续季制作时通常只建了首集，终集仍生效的约束保持开放。
            if (to == null || to >= finale || to >= 9999) {
                return Math.max(end, 9999);
            }
            return Math.max(end, entry.getEpisodeNumber() + Math.max(0, to - from));
        }

        long mapped(String key) {
            return CanonicalTargetKey.parse(bindings.get(key)).targetId();
        }
    }

    Source load(long source, List<BibleCharacterVariantEntity> variants) {
        var active = new HashSet<>(variants.stream().map(BibleCharacterVariantEntity::getId).toList());
        var matrices = anchors.selectList(Wrappers.<VisualAnchorMatrixEntity>query()
                .eq("project_id", source).orderByAsc("id")).stream()
                .filter(a -> "PROP".equals(a.getTargetKind()) || active.contains(a.getTargetId())).toList();
        return new Source(facts.selectList(Wrappers.<EpistemicFactStateEntity>query()
                .eq("project_id", source).orderByAsc("id")),
                threads.selectList(Wrappers.<NarrativeForeshadowLedgerEntity>query()
                        .eq("project_id", source).in("status", "OPEN", "PLANTED", "REINFORCED")
                        .isNull("actual_payoff_episode").orderByAsc("id")),
                matrices, voices.selectList(Wrappers.<VoiceCastBindingEntity>query()
                        .eq("project_id", source).orderByAsc("id")), rules.list(source, "ACTIVE"),
                recipes.selectList(Wrappers.<ShotRecipeEntity>query().eq("project_id", source).eq("active", 1)
                        .gt("approved_count", 0).ge("win_rate_score", new BigDecimal("0.7500")).orderByAsc("id")));
    }

    void prepare(Source source, StudioMediaCopies.Batch copies) {
        for (var a : source.anchors()) {
            a.setFrontMediaId(copies.copy(a.getFrontMediaId()));
            a.setSide3qMediaId(copies.copy(a.getSide3qMediaId()));
            a.setBackMediaId(copies.copy(a.getBackMediaId()));
            a.setExpressionGridMediaId(copies.copy(a.getExpressionGridMediaId()));
            a.setPropDetailMediaId(copies.copy(a.getPropDetailMediaId()));
        }
        for (var voice : source.voices()) {
            voice.setSampleMediaId(copies.copy(voice.getSampleMediaId()));
        }
    }

    Map<String, Map<Long, Long>> apply(Source data, Transfer dest) {
        var inherited = new LinkedHashMap<String, Map<Long, Long>>();
        for (var kind : List.of("facts", "threads", "anchors", "voices", "rules", "recipes")) {
            inherited.put(kind, new LinkedHashMap<>());
        }
        var now = LocalDateTime.now();
        int start = dest.entry().getEpisodeNumber();
        for (var row : data.facts()) {
            var id = row.getId();
            row.setId(null);
            row.setProjectId(dest.target());
            row.setCharacterAssetId(dest.asset().applyAsLong(row.getCharacterAssetId()));
            if (!"UNKNOWN".equals(row.getKnowledgeMode())) {
                if (row.getKnownFromEpisode() <= dest.finale()) {
                    row.setKnownFromEpisode(start);
                    row.setKnownFromBeatOrder(0);
                } else {
                    row.setKnownFromEpisode(start + row.getKnownFromEpisode() - dest.finale() - 1);
                }
            }
            row.setVersion(0);
            row.setUpdatedBy(dest.actor());
            row.setCreateTime(now);
            row.setUpdateTime(now);
            facts.insert(row);
            inherited.get("facts").put(id, row.getId());
        }
        for (var row : data.threads()) {
            row.setInheritedFromThreadId(row.getId());
            row.setId(null);
            row.setProjectId(dest.target());
            row.setPlantedEpisode(start);
            row.setPlantedBeatId(null);
            row.setActualPayoffBeatId(null);
            row.setExpectedPayoffEpisode(start + Math.max(0, row.getExpectedPayoffEpisode() - dest.finale() - 1));
            if (row.getClueAssetId() != null) {
                row.setClueAssetId(dest.asset().applyAsLong(row.getClueAssetId()));
            }
            row.setVersion(0);
            row.setUpdatedBy(dest.actor());
            row.setCreateTime(now);
            row.setUpdateTime(now);
            threads.insert(row);
            inherited.get("threads").put(row.getInheritedFromThreadId(), row.getId());
        }
        for (var row : data.anchors()) {
            var id = row.getId();
            row.setId(null);
            row.setProjectId(dest.target());
            row.setTargetId("PROP".equals(row.getTargetKind()) ? dest.asset().applyAsLong(row.getTargetId())
                    : dest.mapped("CHARACTER_VARIANT:" + row.getTargetId()));
            row.setLockedVersion(0);
            row.setCreatedAt(now);
            row.setUpdatedAt(now);
            anchors.insert(row);
            inherited.get("anchors").put(id, row.getId());
        }
        for (var row : data.voices()) {
            var id = row.getId();
            row.setId(null);
            row.setProjectId(dest.target());
            row.setCharacterAssetId(dest.asset().applyAsLong(row.getCharacterAssetId()));
            row.setVersion(0);
            row.setUpdatedBy(dest.actor());
            row.setCreateTime(now);
            row.setUpdateTime(now);
            voices.insert(row);
            inherited.get("voices").put(id, row.getId());
        }
        var ruleIds = new ArrayList<Long>();
        for (var row : data.rules()) {
            row.setInheritedFromRuleId(row.getId());
            row.setId(null);
            row.setProjectId(dest.target());
            row.setSourceKind("SEASON_HANDOVER");
            row.setSourceId(row.getInheritedFromRuleId());
            row.setCharacterIdsJson(remap(row.getCharacterIdsJson(), dest, true));
            row.setSceneIdsJson(remap(row.getSceneIdsJson(), dest, false));
            row.setEffectiveToEpisode(dest.inheritedEnd(row.getEffectiveFromEpisode(), row.getEffectiveToEpisode()));
            row.setEffectiveFromEpisode(start);
            row.setVersion(0);
            row.setCreatedAt(now);
            inheritedRules.insert(row);
            ruleIds.add(row.getId());
            inherited.get("rules").put(row.getInheritedFromRuleId(), row.getId());
        }
        // 全部规则写入后再判定冲突，避免被后续高优先级规则压制的低层规则误报。
        ruleIds.forEach(id -> rules.captureInheritedReplay(dest.target(), id));
        for (var row : data.recipes()) {
            var id = row.getId();
            row.setId(null);
            row.setProjectId(dest.target());
            row.setScope("PROJECT");
            row.setSourceTargetId(null);
            row.setSourceTargetKind(null);
            row.setSourceStepId(null);
            row.setCreatedBy(dest.actor());
            row.setCreateTime(now);
            row.setUpdateTime(now);
            recipes.insert(row);
            inherited.get("recipes").put(id, row.getId());
        }
        return inherited;
    }

    private String remap(String raw, Transfer dest, boolean character) {
        var result = new ArrayList<Long>();
        for (long id : json.read(raw, Long[].class)) {
            String key = (character ? "ASSET_ITEM:" : "STORYBOARD_SCENE:") + id;
            boards.validateExistingTargetOwnership(dest.source(),
                    character ? TargetKinds.ASSET_ITEM : TargetKinds.STORYBOARD_SCENE, id);
            if (!dest.bindings().containsKey(key)) {
                if (character) {
                    var old = items.selectById(id);
                    var copy = AssetItem.builder().assetId(dest.asset().applyAsLong(old.getAssetId()))
                            .itemType(old.getItemType()).name(old.getName()).properties(old.getProperties())
                            .aiPrompt(old.getAiPrompt()).build();
                    items.insert(copy);
                    dest.bindings().put(key, "ASSET_ITEM:" + copy.getId());
                } else {
                    var old = scenes.selectById(id);
                    var copy = StoryboardScene.builder().storyboardId(dest.entry().getStoryboardId())
                            .episodeId(dest.entry().getId()).sceneNumber(old.getSceneNumber())
                            .sceneHeading(old.getSceneHeading()).version(0).build();
                    scenes.insert(copy);
                    dest.bindings().put(key, "STORYBOARD_SCENE:" + copy.getId());
                }
            } else if (character && items.selectById(dest.mapped(key)).getAssetId()
                    != dest.asset().applyAsLong(items.selectById(id).getAssetId())) {
                throw denied();
            }
            result.add(dest.mapped(key));
        }
        return json.write(result);
    }
}
