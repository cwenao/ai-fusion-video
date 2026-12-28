package com.stonewu.fusion.service.supervision.phase5b;

import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.Motion;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.Sequence;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.TimeRemap;
import com.stonewu.fusion.entity.supervision.phase2a.*;
import com.stonewu.fusion.entity.supervision.phase2b.ShotRecipeEntity;
import com.stonewu.fusion.entity.supervision.phase4a.*;
import com.stonewu.fusion.entity.supervision.phase4b.RetentionShotAttributionEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.*;
import com.stonewu.fusion.mapper.supervision.phase2b.ShotRecipeMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.*;
import com.stonewu.fusion.mapper.supervision.phase4b.RetentionShotAttributionMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aOwnershipHelper;
import com.stonewu.fusion.service.supervision.phase5b.Phase5bOwnershipHelper.Key;
import com.stonewu.fusion.service.supervision.phase5a.KinematicActionAndHitStopService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.dto.supervision.phase5b.Phase5b.*;

@Component
@RequiredArgsConstructor
class VaultSnapshots {
    @Autowired
    private ArtifactProvenance provenance;

    private final VaultProps props;
    private final Phase5bOwnershipHelper ownership;
    private final BibleCharacterVariantMapper variants;
    private final VisualAnchorMatrixMapper anchors;
    private final VoiceCastBindingMapper casts;
    private final VocalActingScoreMapper voices;
    private final SceneAcousticRigMapper rigs;
    private final MangaFxLayerSpecMapper effects;
    private final ShotRecipeMapper recipes;
    private final RetentionShotAttributionMapper retention;
    private final Phase4aOwnershipHelper craft;
    private final CanvasJson json;
    private final ObjectProvider<KinematicActionAndHitStopService> actions;

    record ActionLook(MangaFxLayerSpecEntity layer, Long sourceStripId, String title,
                      List<Motion> motions, TimeRemap timing) {
    }

    record Snapshot(Key source, BigDecimal retention, String data) {
    }

    record CharacterLook(BibleCharacterVariantEntity variant, VisualAnchorMatrixEntity matrix,
                         VoiceCastBindingEntity cast, List<VocalActingScoreEntity> performance, List<VaultProps.Prop> props) {
    }

    Snapshot capture(long project, Category category, long assetId) {
        var snapshot = captureSource(project, category, assetId);
        verifySources(category, snapshot);
        return snapshot;
    }

    // 旧金库快照也须复核。仅检查快照内的媒体引用，不把任意字符串当作媒体编号。
    private void verifySources(Category category, Snapshot snapshot) {
        if (category == Category.CHARACTER_ANCHOR_MATRIX) {
            var look = json.read(snapshot.data(), CharacterLook.class);
            var matrix = look.matrix();
            provenance.requireFinal(matrix.getFrontMediaId());
            provenance.requireFinal(matrix.getSide3qMediaId());
            provenance.requireFinal(matrix.getBackMediaId());
            provenance.requireFinal(matrix.getExpressionGridMediaId());
            provenance.requireFinal(matrix.getPropDetailMediaId());
            verifyList(look.variant().getReferenceMediaIdsJson());
            if (look.cast() != null) {
                provenance.requireFinal(look.cast().getSampleMediaId());
            }
            for (var score : look.performance()) {
                provenance.requireFinal(score.getSourceAudioMediaId());
                provenance.requireFinal(score.getProcessedAudioMediaId());
            }
        } else if (category == Category.ACTION_MANGA_PRESET) {
            var layer = json.read(snapshot.data(), ActionLook.class).layer();
            verifyList(layer.getPartnerMediaIdsJson());
            provenance.requireFinal(layer.getRenderedFxMediaId());
        }
    }

    private void verifyList(String ids) {
        if (ids != null) {
            for (String id : json.read(ids, String[].class)) {
                provenance.requireFinal(id);
            }
        }
    }

    private Snapshot captureSource(long project, Category category, long assetId) {
        return switch (category) {
            case CHARACTER_ANCHOR_MATRIX -> {
                var matrix = anchors.selectById(assetId);
                if (matrix == null || matrix.getProjectId() != project) {
                    throw denied();
                }
                if (!"CHARACTER_VARIANT".equals(matrix.getTargetKind()) || matrix.getGatePassed() != 1) {
                    throw conflict("请先完成角色定妆核验");
                }
                var variant = craft.requireOwnedCharacterVariant(project, matrix.getTargetId());
                long character = variant.getCharacterAssetId();
                craft.requireOwnedAsset(project, character, "角色");
                var cast = casts.selectOne(Wrappers.<VoiceCastBindingEntity>lambdaQuery()
                        .eq(VoiceCastBindingEntity::getProjectId, project)
                        .eq(VoiceCastBindingEntity::getCharacterAssetId, character));
                var scores = voices.selectList(Wrappers.<VocalActingScoreEntity>lambdaQuery()
                        .eq(VocalActingScoreEntity::getProjectId, project)
                        .eq(VocalActingScoreEntity::getSpeakerCharacterId, character)
                        .eq(VocalActingScoreEntity::getProsodyGatePassed, 1)
                        .orderByAsc(VocalActingScoreEntity::getId));
                yield new Snapshot(new Key(project, TargetKinds.ASSET, character), null,
                        json.write(new CharacterLook(variant, matrix, cast, scores,
                                props.capture(project, variant.getPropAssetIdsJson(), false))));
            }
            case SCENE_ACOUSTIC_RIG -> {
                var rig = rigs.selectById(assetId);
                if (rig == null || rig.getProjectId() != project) {
                    throw denied();
                }
                String kind = craft.requireOwnedSceneAndResolveTargetKind(project, rig.getSceneId());
                yield new Snapshot(new Key(project, kind, rig.getSceneId()), null, json.write(rig));
            }
            case ACTION_MANGA_PRESET -> {
                var layer = effects.selectById(assetId);
                if (layer == null || layer.getProjectId() != project) {
                    throw denied();
                }
                var shot = craft.requireOwnedShot(project, layer.getShotId());
                var service = actions.getObject();
                var matching = service.episodeStrips(project, shot.getStoryboardEpisodeId()).stream()
                        .filter(s -> service.shotIds(s).contains(shot.getId())).toList();
                if (matching.size() > 1) {
                    throw conflict("镜头属于多条动作链，请选择仅关联一条动作链的动效层");
                }
                ActionLook preset;
                if (matching.isEmpty()) {
                    preset = new ActionLook(layer, null, null, List.of(), null);
                } else {
                    var strip = matching.getFirst();
                    if (!"PASSED".equals(strip.getMomentumGateStatus())) {
                        throw conflict("请先通过动作链动势校验");
                    }
                    var motions = Arrays.asList(json.read(strip.getBeatPhasesJson(), Motion[].class));
                    if (!motions.stream().map(Motion::shotId).toList().equals(service.shotIds(strip))) {
                        throw conflict("动作链与镜头顺序不符，请重新校验");
                    }
                    for (Motion motion : motions) {
                        if (!shot.getStoryboardEpisodeId().equals(craft.requireOwnedShot(project, motion.shotId())
                                .getStoryboardEpisodeId())) {
                            throw denied();
                        }
                    }
                    preset = new ActionLook(layer, strip.getId(), strip.getTitle(), motions,
                            json.read(strip.getTimeRemapSpecJson(), TimeRemap.class));
                }
                yield new Snapshot(new Key(project, TargetKinds.SHOT, layer.getShotId()), null, json.write(preset));
            }
            case PROVEN_SHOT_RECIPE -> {
                var recipe = recipes.selectById(assetId);
                if (recipe == null || recipe.getProjectId() != project) {
                    throw denied();
                }
                var proof = retention.selectOne(Wrappers.<RetentionShotAttributionEntity>lambdaQuery()
                        .eq(RetentionShotAttributionEntity::getProjectId, project)
                        .eq(RetentionShotAttributionEntity::getLinkedRecipeId, assetId)
                        .in(RetentionShotAttributionEntity::getAttributionClass, "VIRAL_HOOK_PEAK", "HIGH_HOLD")
                        .orderByDesc(RetentionShotAttributionEntity::getId).last("LIMIT 1"));
                if (recipe.getActive() != 1 || proof == null && (!TargetKinds.SHOT.equals(recipe.getSourceTargetKind())
                        || recipe.getSourceTargetId() == null)) {
                    throw conflict("配方需要已签收的来源镜头或留存验证");
                }
                long shot = proof == null ? recipe.getSourceTargetId() : proof.getShotId();
                craft.requireOwnedShot(project, shot);
                yield new Snapshot(new Key(project, TargetKinds.SHOT, shot),
                        proof == null ? null : proof.getRetentionDeltaPct(), json.write(recipe));
            }
        };
    }

    Key destination(long project, Category category, long target) {
        String kind = switch (category) {
            case CHARACTER_ANCHOR_MATRIX -> {
                var asset = craft.requireOwnedAsset(project, target, "角色");
                if (!"character".equalsIgnoreCase(asset.getType())) {
                    throw bad("请选择目标项目的角色");
                }
                yield TargetKinds.ASSET;
            }
            case SCENE_ACOUSTIC_RIG -> craft.requireOwnedSceneAndResolveTargetKind(project, target);
            case ACTION_MANGA_PRESET, PROVEN_SHOT_RECIPE -> {
                craft.requireOwnedShot(project, target);
                yield TargetKinds.SHOT;
            }
        };
        return new Key(project, kind, target);
    }

    interface Prepared {
        Map<String, Long> insert();
    }

    Prepared prepare(Category category, Snapshot snapshot, Key target, Fork fork, List<Key> keys,
                     StudioMediaCopies.Batch copies, CanvasActor actor) {
        verifySources(category, snapshot);
        if (category != Category.ACTION_MANGA_PRESET && fork.targetShotIds() != null) {
            throw bad("只有动作预设需要连续镜头");
        }
        long project = target.project();
        long id = target.target();
        var now = LocalDateTime.now();
        return switch (category) {
            case SCENE_ACOUSTIC_RIG -> {
                var row = json.read(snapshot.data(), SceneAcousticRigEntity.class);
                row.setId(null);
                row.setProjectId(project);
                row.setSceneId(id);
                row.setCreatedAt(now);
                row.setUpdatedAt(now);
                yield () -> {
                    rigs.insert(row);
                    return Map.of("sceneAcousticRigId", row.getId());
                };
            }
            case ACTION_MANGA_PRESET -> {
                var preset = json.read(snapshot.data(), ActionLook.class);
                var sequence = bindSequence(preset, target, fork, keys);
                var row = preset.layer();
                row.setId(null);
                row.setProjectId(project);
                row.setShotId(id);
                row.setPartnerMediaIdsJson(copies.copyList(row.getPartnerMediaIdsJson()));
                row.setRenderedFxMediaId(null);
                row.setAppliedToTimeline(0);
                row.setCreatedAt(now);
                row.setUpdatedAt(now);
                yield () -> {
                    effects.insert(row);
                    if (sequence == null) {
                        return Map.of("mangaFxId", row.getId());
                    }
                    long sequenceId = actions.getObject().importPreset(project, sequence);
                    return Map.of("mangaFxId", row.getId(), "actionSequenceStripId", sequenceId,
                            "sourceActionSequenceStripId", preset.sourceStripId());
                };
            }
            case PROVEN_SHOT_RECIPE -> {
                var row = json.read(snapshot.data(), ShotRecipeEntity.class);
                row.setId(null);
                row.setProjectId(project);
                row.setScope("PROJECT");
                row.setSourceStepId(null);
                row.setSourceTargetKind(TargetKinds.SHOT);
                row.setSourceTargetId(id);
                row.setCreatedBy(actor.userId());
                row.setReuseCount(0);
                row.setCreateTime(now);
                row.setUpdateTime(now);
                yield () -> {
                    recipes.insert(row);
                    return Map.of("recipeId", row.getId());
                };
            }
            case CHARACTER_ANCHOR_MATRIX -> prepareCharacter(snapshot, target, fork.voiceShotId(), copies, actor);
        };
    }

    private Sequence bindSequence(ActionLook preset, Key target, Fork fork, List<Key> keys) {
        var ids = fork.targetShotIds();
        if (preset.sourceStripId() == null) {
            if (ids != null) {
                throw bad("独立漫剧动效无需指定动作链");
            }
            return null;
        }
        if (ids == null || ids.size() != preset.motions().size() || ids.stream().distinct().count() != ids.size()) {
            throw bad("请按顺序指定 " + preset.motions().size() + " 个不同的连续镜头");
        }
        var destination = craft.requireOwnedShot(target.project(), target.target());
        var motions = new ArrayList<Motion>();
        for (int i = 0; i < ids.size(); i++) {
            var source = preset.motions().get(i);
            long shot = id(ids.get(i));
            if (source.shotId().equals(preset.layer().getShotId()) && shot != target.target()) {
                throw bad("动效目标须为第 " + (i + 1) + " 个镜头");
            }
            keys.add(new Key(target.project(), TargetKinds.SHOT, shot));
            motions.add(new Motion(shot, source.phase(), source.entryVectorDeg(), source.exitVectorDeg(),
                    source.momentumLevel(), source.cutBridgeType(), source.pose()));
        }
        return new Sequence(destination.getStoryboardEpisodeId(), "vault-" + fork.vaultItemId() + "-" + target.target(),
                preset.title(), motions, preset.timing());
    }

    private Prepared prepareCharacter(Snapshot snapshot, Key target, Long voiceShot, StudioMediaCopies.Batch copies,
                                      CanvasActor actor) {
        CharacterLook look = json.read(snapshot.data(), CharacterLook.class);
        var variant = look.variant();
        var matrix = look.matrix();
        long project = target.project();
        var now = LocalDateTime.now();
        variant.setProjectId(project);
        variant.setId(null);
        variant.setCharacterAssetId(target.target());
        variant.setReferenceMediaIdsJson(copies.copyList(variant.getReferenceMediaIdsJson()));
        var preparedProps = props.prepare(snapshot.source().project(), look, copies);
        variant.setVersion(0);
        variant.setCreatedBy(actor.userId());
        variant.setCreateTime(now);
        variant.setUpdateTime(now);
        matrix.setId(null);
        matrix.setProjectId(project);
        matrix.setLockedVersion(0);
        matrix.setFrontMediaId(copies.copy(matrix.getFrontMediaId()));
        matrix.setSide3qMediaId(copies.copy(matrix.getSide3qMediaId()));
        matrix.setBackMediaId(copies.copy(matrix.getBackMediaId()));
        matrix.setExpressionGridMediaId(copies.copy(matrix.getExpressionGridMediaId()));
        matrix.setPropDetailMediaId(copies.copy(matrix.getPropDetailMediaId()));
        matrix.setCreatedAt(now);
        matrix.setUpdatedAt(now);
        var cast = look.cast();
        if (cast != null) {
            cast.setId(null);
            cast.setProjectId(project);
            cast.setCharacterAssetId(target.target());
            cast.setSampleMediaId(copies.copy(cast.getSampleMediaId()));
            cast.setVersion(0);
            cast.setUpdatedBy(actor.userId());
            cast.setCreateTime(now);
            cast.setUpdateTime(now);
        }
        if (!look.performance().isEmpty()) {
            if (voiceShot == null) {
                throw bad("请选择接收表演谱的镜头");
            }
            var shot = craft.requireOwnedShot(project, voiceShot);
            int line = 0;
            for (var score : look.performance()) {
                score.setId(null);
                score.setProjectId(project);
                score.setEpisodeId(shot.getStoryboardEpisodeId());
                score.setShotId(voiceShot);
                score.setLineIndex(++line);
                score.setSpeakerCharacterId(target.target());
                score.setSourceAudioMediaId(copies.copy(score.getSourceAudioMediaId()));
                score.setProcessedAudioMediaId(copies.copy(score.getProcessedAudioMediaId()));
                score.setCreatedAt(now);
                score.setUpdatedAt(now);
            }
        }
        return () -> {
            variant.setPropAssetIdsJson(props.insert(project, ownership.ownerOf(project), actor.userId(), preparedProps));
            variants.insert(variant);
            matrix.setTargetId(variant.getId());
            anchors.insert(matrix);
            if (cast != null) {
                casts.insert(cast);
            }
            for (var score : look.performance()) {
                voices.insert(score);
            }
            return Map.of("characterVariantId", variant.getId(), "anchorMatrixId", matrix.getId(),
                    "performanceLines", (long) look.performance().size());
        };
    }
}
