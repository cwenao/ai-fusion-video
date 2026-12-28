package com.stonewu.fusion.service.supervision.phase5b;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleSceneRigEntity;
import com.stonewu.fusion.entity.supervision.phase4b.*;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleSceneRigMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.*;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.CanonicalTargetKey;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase4b.Phase4bOwnershipHelper;
import com.stonewu.fusion.service.supervision.phase4b.Phase4bSafeZoneAndRetentionHelper;
import com.stonewu.fusion.service.supervision.phase5b.Phase5bOwnershipHelper.Key;
import com.stonewu.fusion.service.supervision.phase5b.Phase5bOwnershipHelper.StudioOwner;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.*;

import static com.stonewu.fusion.dto.supervision.phase5b.Phase5b.*;

@Component
@RequiredArgsConstructor
class SeasonCanon {
    private final SeriesInheritance inheritance;
    private final Phase4bOwnershipHelper boards;
    private final BibleCharacterVariantMapper variants;
    private final BibleSceneRigMapper rigs;
    private final WorldStateSnapshotMapper states;
    private final GoldenDriftAuditMapper audits;
    private final DeadEndMemoryMapper deadEnds;
    private final AssetMapper assets;
    private final AssetItemMapper items;
    private final StoryboardSceneMapper scenes;
    private final CanvasJson json;
    private final ObjectMapper mapper;

    record Source(List<BibleCharacterVariantEntity> characters, List<BibleSceneRigEntity> locations,
                  List<WorldStateSnapshotEntity> exits, List<DeadEndMemoryEntity> blacklist,
                  GoldenDriftAuditEntity golden, SeriesInheritance.Source series) {
    }

    private record Destination(long project, StudioOwner owner, long creator) {
    }

    record Prepared(Source data, String digest, Map<String, String> bindings, Set<Key> keys, ObjectNode golden) {
    }

    private boolean validBinding(String value) {
        if (value == null || !value.matches("(?:[A-Z_]+|(?i:asset)):[1-9][0-9]{0,18}")) {
            return false;
        }
        try {
            return boards.isCoreGovernanceKind(CanonicalTargetKey.parse(value).targetKind());
        } catch (SupervisionException invalid) {
            return false;
        }
    }

    private Source load(long source, int episodeNo) {
        var exits = states.selectList(Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                .eq(WorldStateSnapshotEntity::getProjectId, source).eq(WorldStateSnapshotEntity::getEpisodeNo, episodeNo)
                .eq(WorldStateSnapshotEntity::getBoundaryType, "EXIT").orderByAsc(WorldStateSnapshotEntity::getId));
        if (exits.isEmpty() || exits.stream().anyMatch(exit -> exit.getLocked() != 1)) {
            throw conflict("请先锁定上季终集的全部离场状态");
        }
        var characters = variants.selectList(Wrappers.<BibleCharacterVariantEntity>lambdaQuery()
                .eq(BibleCharacterVariantEntity::getProjectId, source).eq(BibleCharacterVariantEntity::getActive, 1)
                .orderByAsc(BibleCharacterVariantEntity::getId));
        var locations = rigs.selectList(Wrappers.<BibleSceneRigEntity>lambdaQuery()
                .eq(BibleSceneRigEntity::getProjectId, source).orderByAsc(BibleSceneRigEntity::getId));
        var blacklist = deadEnds.selectList(Wrappers.<DeadEndMemoryEntity>lambdaQuery()
                .eq(DeadEndMemoryEntity::getProjectId, source).eq(DeadEndMemoryEntity::getActive, 1)
                .orderByAsc(DeadEndMemoryEntity::getId));
        var golden = audits.selectList(Wrappers.<GoldenDriftAuditEntity>lambdaQuery()
                .eq(GoldenDriftAuditEntity::getProjectId, source).eq(GoldenDriftAuditEntity::getBaselineEpisodeNo, 1)
                .isNotNull(GoldenDriftAuditEntity::getDiagnosisJson)
                .orderByAsc(GoldenDriftAuditEntity::getEpisodeNo)).stream().filter(row -> {
                    var diagnosis = json.read(row.getDiagnosisJson(), ObjectNode.class);
                    return !diagnosis.has("characterAudits") || diagnosis.hasNonNull("baselineMediaId");
                }).findFirst().orElse(null);
        return new Source(characters, locations, exits, blacklist, golden, inheritance.load(source, characters));
    }

    Prepared prepare(long target, Handover req, StoryboardEpisode last, StoryboardEpisode entry,
                     StudioMediaCopies.Batch copies) {
        long source = req.sourceProjectId();
        var data = load(source, last.getEpisodeNumber());
        String digest = json.hash(data);
        inheritance.prepare(data.series(), copies);
        Map<String, String> bindings = new LinkedHashMap<>();
        Set<Key> keys = new HashSet<>();
        keys.add(new Key(source, TargetKinds.STORYBOARD_EPISODE, last.getId()));
        keys.add(new Key(target, TargetKinds.STORYBOARD_EPISODE, entry.getId()));
        bindings.put(CanonicalTargetKey.format(TargetKinds.STORYBOARD_EPISODE, last.getId()),
                CanonicalTargetKey.format(TargetKinds.STORYBOARD_EPISODE, entry.getId()));
        if (req.targetBindings() != null) {
            for (var pair : req.targetBindings().entrySet()) {
                if (!validBinding(pair.getKey()) || !validBinding(pair.getValue())) {
                    throw bad("请检查正史对应对象的类型和编号");
                }
                var from = boards.validateCanonicalTargetOwnership(source, pair.getKey());
                var to = boards.validateCanonicalTargetOwnership(target, pair.getValue());
                if (!from.targetKind().equals(to.targetKind())
                        || bindings.containsValue(to.canonicalKey())
                        || bindings.putIfAbsent(from.canonicalKey(), to.canonicalKey()) != null) {
                    throw bad("请使用同类型且不重复的正史目标映射");
                }
                keys.add(new Key(source, from.targetKind(), from.targetId()));
                keys.add(new Key(target, to.targetKind(), to.targetId()));
            }
        }
        // 条目绑定也决定其父资产，确保声线、知情权和规则不会被分配给两个角色。
        for (var pair : Map.copyOf(bindings).entrySet()) {
            if (pair.getKey().startsWith("ASSET_ITEM:")) {
                var from = items.selectById(CanonicalTargetKey.parse(pair.getKey()).targetId());
                var to = items.selectById(CanonicalTargetKey.parse(pair.getValue()).targetId());
                if (from == null || to == null) {
                    throw denied();
                }
                String original = "ASSET:" + from.getAssetId();
                String mapped = "ASSET:" + to.getAssetId();
                if (!bindings.containsKey(original) && bindings.containsValue(mapped)
                        || !mapped.equals(bindings.getOrDefault(original, mapped))) {
                    throw conflict("请核对角色条目与所属资产的对应关系");
                }
                bindings.put(original, mapped);
                keys.add(new Key(source, TargetKinds.ASSET, from.getAssetId()));
                keys.add(new Key(target, TargetKinds.ASSET, to.getAssetId()));
            }
        }
        for (var exit : data.exits()) {
            var ref = boards.validateCanonicalTargetOwnership(source, exit.getEntityKey());
            exit.setEntityKey(ref.canonicalKey());
            if (boards.isCoreGovernanceKind(ref.targetKind())) {
                keys.add(new Key(source, ref.targetKind(), ref.targetId()));
            }
            for (String prop : inventory(exit)) {
                if (prop.startsWith("ASSET:")) {
                    var asset = boards.validateCanonicalTargetOwnership(source, prop);
                    keys.add(new Key(source, TargetKinds.ASSET, asset.targetId()));
                }
            }
        }
        for (var variant : data.characters()) {
            keys.add(new Key(source, TargetKinds.ASSET, variant.getCharacterAssetId()));
            variant.setReferenceMediaIdsJson(copies.copyList(variant.getReferenceMediaIdsJson()));
        }
        for (var rig : data.locations()) {
            rig.setEstablishingMasterMediaId(copies.copy(rig.getEstablishingMasterMediaId()));
        }
        ObjectNode golden = null;
        if (data.golden() != null) {
            var diagnosis = json.read(data.golden().getDiagnosisJson(), ObjectNode.class);
            String baseline = diagnosis.path("baselineMediaId").asText(null);
            if (baseline == null) {
                throw conflict("请先为初代画风审计绑定基准媒体");
            }
            golden = json.object(Map.of("baselineMediaId", copies.copy(baseline),
                    "baselineHistogram", copies.histogram(baseline), "sourceAuditId", data.golden().getId()));
        }
        return new Prepared(data, digest, bindings, keys, golden);
    }

    static String remapProp(String value, Map<String, String> bindings) {
        String prop = CanonicalTargetKey.normalizeProp(value);
        String mapped = bindings.get(prop);
        if (mapped == null && prop.startsWith("ASSET:")) {
            throw denied();
        }
        return mapped == null ? prop : mapped;
    }

    private List<String> inventory(WorldStateSnapshotEntity exit) {
        return exit.getPropInventoryJson() == null ? List.of()
                : Arrays.stream(json.read(exit.getPropInventoryJson(), String[].class))
                        .map(CanonicalTargetKey::normalizeProp).distinct().toList();
    }

    Map<String, Object> apply(long target, StudioOwner owner, Handover req, StoryboardEpisode last, StoryboardEpisode entry,
                              Prepared prepared, CanvasActor actor) {
        long source = req.sourceProjectId();
        if (!prepared.digest().equals(json.hash(load(source, last.getEpisodeNumber())))) {
            throw conflict("上季正史已变更，请重新核对");
        }
        if (states.exists(Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                .eq(WorldStateSnapshotEntity::getProjectId, target)
                .eq(WorldStateSnapshotEntity::getEpisodeNo, entry.getEpisodeNumber()))) {
            throw conflict("目标分集已有世界状态，请选择空白首集");
        }
        var bindings = prepared.bindings();
        var destination = new Destination(target, owner, actor.userId());
        var data = prepared.data();
        var now = LocalDateTime.now();
        var transfer = new SeriesInheritance.Transfer(source, target, actor.userId(), last.getEpisodeNumber(), entry,
                boards.listProjectEpisodes(target).stream().mapToInt(StoryboardEpisode::getEpisodeNumber).max().orElseThrow(),
                bindings, id -> asset(source, destination, id, bindings));
        // 先建目标资产，再回填变体、空间规则和离场状态引用，避免跨季沿用旧主键。
        for (var variant : data.characters()) {
            long oldId = variant.getId();
            variant.setId(null);
            variant.setProjectId(target);
            variant.setCharacterAssetId(asset(source, destination, variant.getCharacterAssetId(), bindings));
            variant.setPropAssetIdsJson(props(source, destination, variant.getPropAssetIdsJson(), bindings));
            variant.setToEpisode(transfer.inheritedEnd(variant.getFromEpisode(), variant.getToEpisode()));
            variant.setFromEpisode(entry.getEpisodeNumber());
            variant.setToScene(9999);
            variant.setFromScene(1);
            variant.setVersion(0);
            variant.setCreatedBy(actor.userId());
            variant.setCreateTime(now);
            variant.setUpdateTime(now);
            variants.insert(variant);
            bindings.put("CHARACTER_VARIANT:" + oldId, "CHARACTER_VARIANT:" + variant.getId());
        }
        for (var rig : data.locations()) {
            long oldId = rig.getId();
            String sceneKey = "STORYBOARD_SCENE:" + rig.getSceneId();
            if (!bindings.containsKey(sceneKey)) {
                var scene = StoryboardScene.builder().storyboardId(entry.getStoryboardId()).episodeId(entry.getId())
                        .sceneNumber(rig.getSceneCode()).sceneHeading(rig.getSceneCode()).version(0).build();
                scenes.insert(scene);
                bindings.put(sceneKey, "STORYBOARD_SCENE:" + scene.getId());
            }
            rig.setId(null);
            rig.setProjectId(target);
            rig.setSceneId(CanonicalTargetKey.parse(bindings.get(sceneKey)).targetId());
            rig.setEpisodeNumber(entry.getEpisodeNumber());
            rig.setPresentPropAssetIdsJson(props(source, destination, rig.getPresentPropAssetIdsJson(), bindings));
            if (rig.getCharacterVariantMapJson() != null) {
                var previous = characterVariants(rig.getCharacterVariantMapJson());
                Map<String, String> actors = new TreeMap<>();
                previous.forEach((id, code) -> actors.put(String.valueOf(
                        asset(source, destination, id, bindings)), code));
                rig.setCharacterVariantMapJson(json.write(actors));
            }
            rig.setVersion(0);
            rig.setCreatedBy(actor.userId());
            rig.setCreateTime(now);
            rig.setUpdateTime(now);
            rigs.insert(rig);
            bindings.put("SCENE_RIG:" + oldId, "SCENE_RIG:" + rig.getId());
        }
        var inherited = inheritance.apply(data.series(), transfer);
        for (var exit : data.exits()) {
            resolve(source, destination, exit.getEntityKey(), bindings);
            for (String item : inventory(exit)) {
                if (item.startsWith("ASSET:")) {
                    resolve(source, destination, item, bindings);
                }
            }
        }
        for (var memory : data.blacklist()) {
            resolve(source, destination, memory.getScopeTargetKey(), bindings);
        }
        for (var exit : data.exits()) {
            exit.setId(null);
            exit.setProjectId(target);
            exit.setEpisodeNo(entry.getEpisodeNumber());
            exit.setBoundaryType("ENTRY");
            exit.setEntityKey(bindings.get(exit.getEntityKey()));
            if (exit.getActiveVariantId() != null) {
                String variantKey = bindings.get("CHARACTER_VARIANT:" + exit.getActiveVariantId());
                if (variantKey == null) {
                    throw conflict("离场变体未启用，请先核对上季角色圣经");
                }
                exit.setActiveVariantId(CanonicalTargetKey.parse(variantKey).targetId());
            }
            List<String> inventory = inventory(exit).stream()
                    .map(item -> remapProp(item, bindings)).sorted().toList();
            Map<String, Integer> tension = new TreeMap<>();
            if (exit.getRelationshipTensionJson() != null) {
                Map<String, Integer> before = json.read(exit.getRelationshipTensionJson(), new TypeReference<>() {
                });
                before.forEach((key, value) -> {
                    String mapped = bindings.get(key);
                    if (mapped == null) {
                        throw bad("relationshipTension 缺少续季映射 " + key);
                    }
                    tension.put(mapped, value);
                });
            }
            exit.setPropInventoryJson(json.write(inventory));
            exit.setRelationshipTensionJson(json.write(tension));
            var canonical = new TreeMap<String, Object>();
            canonical.put("entityKey", exit.getEntityKey());
            canonical.put("locationSceneCode", exit.getLocationSceneCode());
            canonical.put("activeVariantId", exit.getActiveVariantId());
            canonical.put("injuryStateTag", exit.getInjuryStateTag());
            canonical.put("propInventory", inventory);
            canonical.put("relationshipTension", tension);
            canonical.put("timelineMarker", exit.getTimelineMarker());
            exit.setStateHash(Phase4bSafeZoneAndRetentionHelper.sha256Hex(json.write(canonical)));
            exit.setCreatedAt(now);
            exit.setUpdatedAt(now);
            states.insert(exit);
        }
        if (prepared.golden() != null) {
            audits.insert(GoldenDriftAuditEntity.builder().projectId(target).episodeNo(entry.getEpisodeNumber())
                    .baselineEpisodeNo(entry.getEpisodeNumber()).diagnosisJson(json.write(prepared.golden())).build());
        }
        for (var memory : data.blacklist()) {
            memory.setId(null);
            memory.setProjectId(target);
            memory.setScopeTargetKey(bindings.get(memory.getScopeTargetKey()));
            memory.setCreatedAt(now);
            memory.setUpdatedAt(now);
            deadEnds.insert(memory);
        }
        return Map.of("bindings", bindings, "variants", data.characters().size(), "sceneRigs", data.locations().size(),
                "entryStates", data.exits().size(), "deadEnds", data.blacklist().size(),
                "goldenMaster", prepared.golden() != null, "sourceDigest", prepared.digest(), "inherited", inherited);
    }

    private Map<Long, String> characterVariants(String raw) {
        try {
            Map<String, String> entries = mapper.readerFor(new TypeReference<Map<String, String>>() {
            }).with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).readValue(raw);
            if (entries == null) {
                throw bad("characterVariantMap 必须是角色编号映射");
            }
            Map<Long, String> result = new TreeMap<>();
            entries.forEach((key, value) -> result.put(characterId(key), value));
            return result;
        } catch (JsonProcessingException invalid) {
            throw bad("characterVariantMap 格式错误或角色编号重复");
        }
    }

    private static long characterId(String key) {
        if (key == null || !key.matches("[1-9][0-9]{0,18}")) {
            throw bad("characterVariantMap 的角色编号必须是唯一正十进制数，收到 " + key);
        }
        try {
            return Long.parseLong(key);
        } catch (NumberFormatException overflow) {
            throw bad("characterVariantMap 角色编号超出范围 " + key);
        }
    }

    private void resolve(long source, Destination destination, String key, Map<String, String> bindings) {
        if (bindings.containsKey(key)) {
            return;
        }
        var ref = boards.validateCanonicalTargetOwnership(source, key);
        if (!TargetKinds.ASSET.equals(ref.targetKind())) {
            throw conflict("请为 " + key + " 指定续季对应对象");
        }
        asset(source, destination, ref.targetId(), bindings);
    }

    private String props(long source, Destination destination, String raw, Map<String, String> bindings) {
        if (raw == null) {
            return null;
        }
        return json.write(Arrays.stream(json.read(raw, Long[].class))
                .map(old -> asset(source, destination, old, bindings)).toList());
    }

    private long asset(long source, Destination destination, long oldId, Map<String, String> bindings) {
        String key = "ASSET:" + oldId;
        if (!bindings.containsKey(key)) {
            var original = assets.selectById(oldId);
            if (original == null || original.getProjectId() != source) {
                throw denied();
            }
            var copy = Asset.builder().projectId(destination.project()).userId(destination.creator())
                    .ownerType(destination.owner().ownerType()).ownerId(destination.owner().ownerId())
                    .type(original.getType()).name(original.getName()).description(original.getDescription())
                    .aiPrompt(original.getAiPrompt()).tags(original.getTags()).build();
            assets.insert(copy);
            bindings.put(key, "ASSET:" + copy.getId());
        }
        return CanonicalTargetKey.parse(bindings.get(key)).targetId();
    }
}
