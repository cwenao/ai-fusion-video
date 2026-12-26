package com.stonewu.fusion.service.supervision.phase5b;

import com.stonewu.fusion.service.supervision.StoryboardMutationGateway;
import org.springframework.beans.factory.annotation.Autowired;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.AssetDeclaration;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.supervision.TargetGovernanceEntity;
import com.stonewu.fusion.entity.supervision.phase5b.StudioCanonLineageEntity;
import com.stonewu.fusion.entity.supervision.phase5b.StudioIpVaultItemEntity;
import com.stonewu.fusion.mapper.supervision.phase5b.StudioCanonLineageMapper;
import com.stonewu.fusion.mapper.supervision.phase5b.StudioIpVaultItemMapper;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase4b.Phase4bOwnershipHelper;
import com.stonewu.fusion.service.supervision.phase5b.Phase5bOwnershipHelper.Key;
import com.stonewu.fusion.service.supervision.phase5b.Phase5bOwnershipHelper.StudioOwner;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static com.stonewu.fusion.dto.supervision.phase5b.Phase5b.*;

@Service
@RequiredArgsConstructor
public class StudioIpVaultAndCanonHandoverService {
    @Autowired
    private StoryboardMutationGateway gateway;

    private final Phase5bOwnershipHelper ownership;
    private final CanvasAccessPolicy access;
    private final TargetGovernanceService governance;
    private final StudioIpVaultItemMapper vault;
    private final StudioCanonLineageMapper lineage;
    private final Phase4bOwnershipHelper boards;
    private final ReactiveEventOutboxService outbox;
    private final CanvasJson json;
    private final VaultSnapshots snapshots;
    private final StudioMediaCopies copies;
    private final SeasonCanon canon;
    private final AttentionTriageAndCanvasRedlineService attention;

    @Transactional(readOnly = true)
    public List<String> reuseSuggestions(long project, CanvasActor actor, List<AssetDeclaration> draft) {
        var owner = ownership.ownerOf(project);
        var readable = new HashSet<>(access.readableProjects(actor));
        readable.remove(project);
        if (readable.isEmpty()) {
            return List.of();
        }
        var suggestions = new LinkedHashSet<String>();
        var candidates = vault.selectList(Wrappers.<StudioIpVaultItemEntity>lambdaQuery()
                .select(StudioIpVaultItemEntity.class, f -> !f.getColumn().equals("canonical_payload_json"))
                .eq(StudioIpVaultItemEntity::getOwnerType, owner.ownerType())
                .eq(StudioIpVaultItemEntity::getOwnerUserId, owner.ownerId())
                .in(StudioIpVaultItemEntity::getSourceProjectId, readable)
                .in(StudioIpVaultItemEntity::getAssetCategory, Category.CHARACTER_ANCHOR_MATRIX.name(),
                        Category.SCENE_ACOUSTIC_RIG.name())
                .eq(StudioIpVaultItemEntity::getStatus, "ACTIVE")
                .orderByDesc(StudioIpVaultItemEntity::getId));
        for (var candidate : candidates) {
            if (!owner.equals(ownership.ownerOf(candidate.getSourceProjectId()))) {
                continue;
            }
            var item = view(candidate);
            String type = Category.CHARACTER_ANCHOR_MATRIX.name().equals(item.assetCategory()) ? "character" : "scene";
            for (var asset : draft) {
                if (type.equals(asset.type()) && (item.title().contains(asset.name())
                        || item.vaultCode().equalsIgnoreCase(asset.name()) || item.genreTags().contains(asset.name()))) {
                    suggestions.add(asset.name() + " 可从 IP 金库复用「" + item.title() + "」（" + item.vaultCode() + "）");
                }
            }
        }
        return List.copyOf(suggestions);
    }

    @Transactional(readOnly = true)
    public Overview overview(long project, Long episode, CanvasActor actor) {
        access.requireProject(id(project), actor);
        if (episode != null) {
            boards.requireOwnedStoryboardEpisode(project, id(episode));
        }
        var episodes = boards.listProjectEpisodes(project).stream()
                .map(e -> new Episode(e.getId(), e.getEpisodeNumber(), e.getTitle())).toList();
        var owner = ownership.ownerOf(project);
        boolean edit = access.canEditProject(project, actor);
        List<VaultItem> items = List.of();
        List<StudioCanonLineageEntity> history = List.of();
        if (edit) {
            var readable = new HashSet<>(access.readableProjects(actor));
            items = vault.selectList(Wrappers.<StudioIpVaultItemEntity>lambdaQuery()
                            .select(StudioIpVaultItemEntity.class, f -> !f.getColumn().equals("canonical_payload_json"))
                            .eq(StudioIpVaultItemEntity::getOwnerType, owner.ownerType())
                            .eq(StudioIpVaultItemEntity::getOwnerUserId, owner.ownerId())
                            .eq(StudioIpVaultItemEntity::getStatus, "ACTIVE")
                            .orderByDesc(StudioIpVaultItemEntity::getId))
                    .stream().filter(item -> readable.contains(item.getSourceProjectId())
                            && owner.equals(ownership.ownerOf(item.getSourceProjectId())))
                    .map(this::view).toList();
            history = lineage.selectList(Wrappers.<StudioCanonLineageEntity>lambdaQuery()
                            .eq(StudioCanonLineageEntity::getOwnerType, owner.ownerType())
                            .eq(StudioCanonLineageEntity::getOwnerUserId, owner.ownerId())
                            .eq(StudioCanonLineageEntity::getTargetProjectId, project)
                            .orderByDesc(StudioCanonLineageEntity::getId))
                    .stream().filter(row -> readable.contains(row.getSourceProjectId())
                            && owner.equals(ownership.ownerOf(row.getSourceProjectId()))).toList();
        }
        var triage = episode == null ? null : attention.read(project, episode);
        return new Overview(episodes, triage, items, history, access.canManageProject(project, actor), edit, edit,
                episode == null ? null : attention.protection(project, episode, triage));
    }

    @CacheEvict(value = "phase2bFlywheelMetrics", key = "#project")
    public VaultItem promote(long project, Promote req, CanvasActor actor) {
        var owner = ownership.requireStudio(project, project, actor);
        long asset = id(req.sourceAssetId());
        if (req.assetCategory() == null || req.vaultCode() == null || !req.vaultCode().matches("[A-Za-z0-9_-]{1,64}")
                || req.title() == null || req.title().isBlank() || req.title().length() > 160
                || req.genreTags() != null && (req.genreTags().size() > 20 || req.genreTags().stream()
                .anyMatch(tag -> tag == null || tag.isBlank() || tag.length() > 64))) {
            throw bad("请检查金库编码、类别、名称及题材标签");
        }
        var key = snapshots.capture(project, req.assetCategory(), asset).source();
        return ownership.locked(List.of(key), rows -> {
            if (!owner.equals(ownership.requireStudio(project, project, actor))) {
                throw denied();
            }
            var snapshot = snapshots.capture(project, req.assetCategory(), asset);
            if (!key.equals(snapshot.source()) || snapshot.retention() == null && !approved(rows.get(key))) {
                throw conflict("请先由导演签收来源资产");
            }
            var item = StudioIpVaultItemEntity.builder().ownerType(owner.ownerType()).ownerUserId(owner.ownerId())
                    .sourceProjectId(project)
                    .assetCategory(req.assetCategory().name()).title(req.title().trim()).vaultCode(req.vaultCode())
                    .genreTagsJson(json.write(req.genreTags() == null ? List.of() : req.genreTags()))
                    .canonicalPayloadJson(json.write(snapshot)).provenRetentionScore(snapshot.retention())
                    .forkCount(0).status("ACTIVE").build();
            try {
                vault.insert(item);
            } catch (DuplicateKeyException ex) {
                throw conflict("该金库编码已使用，请更换编码");
            }
            return view(item);
        });
    }

    private boolean approved(TargetGovernanceEntity row) {
        return row.getLockedBy() != null && Set.of("LOCKED", "APPROVED").contains(row.getState());
    }

    private VaultItem view(StudioIpVaultItemEntity row) {
        return new VaultItem(row.getId(), row.getOwnerType(), row.getOwnerUserId(), row.getSourceProjectId(),
                row.getVaultCode(), row.getAssetCategory(), row.getTitle(), Arrays.asList(json.read(row.getGenreTagsJson(), String[].class)),
                row.getProvenRetentionScore(), row.getForkCount());
    }

    private StudioIpVaultItemEntity item(long target, long itemId, CanvasActor actor) {
        var row = vault.selectById(itemId);
        if (row == null || !new StudioOwner(row.getOwnerType(), row.getOwnerUserId())
                .equals(ownership.requireStudio(row.getSourceProjectId(), target, actor))) {
            throw denied();
        }
        if (!"ACTIVE".equals(row.getStatus()) || row.getSourceProjectId() == target) {
            throw conflict("请选择同一空间内其他项目的可用资产");
        }
        return row;
    }

    @Caching(evict = {
            @CacheEvict(value = "phase2bFlywheelMetrics", key = "#target"),
            @CacheEvict(value = "supervisionPhase2aBible", key = "#target")
    })
    public StudioCanonLineageEntity forkVaultItemToProject(long target, Fork req, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        var row = item(id(target), id(req.vaultItemId()), actor);
        var category = Category.valueOf(row.getAssetCategory());
        var snapshot = json.read(row.getCanonicalPayloadJson(), VaultSnapshots.Snapshot.class);
        Key dest = snapshots.destination(target, category, id(req.targetId()));
        List<Key> keys = new ArrayList<>(List.of(snapshot.source(), dest));
        if (req.voiceShotId() != null) {
            if (category != Category.CHARACTER_ANCHOR_MATRIX || boards.findOwnedShot(target, id(req.voiceShotId())) == null) {
                throw bad("请选择目标项目内的表演镜头");
            }
            keys.add(new Key(target, TargetKinds.SHOT, req.voiceShotId()));
        }
        return copies.withCopies(row.getSourceProjectId(), target, actor, batch -> {
            var prepared = snapshots.prepare(category, snapshot, dest, req, keys,
                    batch, actor);
            return ownership.locked(keys, rows -> {
                var current = item(target, row.getId(), actor);
                if (!current.getCanonicalPayloadJson().equals(row.getCanonicalPayloadJson())
                        || !dest.equals(snapshots.destination(target, category, req.targetId()))) {
                    throw conflict("金库资产或目标已变更，请刷新");
                }
                rows.forEach((key, state) -> {
                    if (key.project() == target) {
                        ownership.writable(key, state);
                    }
                });
                Map<String, Long> created;
                try {
                    created = prepared.insert();
                } catch (DuplicateKeyException ex) {
                    throw conflict("目标已有对应配置，请选择空白目标");
                }
                vault.update(null, Wrappers.<StudioIpVaultItemEntity>lambdaUpdate()
                        .eq(StudioIpVaultItemEntity::getId, row.getId())
                        .setIncrBy(StudioIpVaultItemEntity::getForkCount, 1));
                var audit = StudioCanonLineageEntity.builder().ownerType(row.getOwnerType())
                        .ownerUserId(row.getOwnerUserId())
                        .lineageKind("VAULT_ASSET_FORK").sourceProjectId(row.getSourceProjectId())
                        .vaultItemId(row.getId()).targetProjectId(target).executedBy(actor.userId())
                        .inheritedManifestJson(json.write(Map.of("category", category, "targetId", dest.target(),
                                "created", created, "snapshotDigest", json.hash(snapshot)))).build();
                lineage.insert(audit);
                return audit;
            });
        });
    }

    @Caching(evict = {
            @CacheEvict(value = "phase2bFlywheelMetrics", key = "#target"),
            @CacheEvict(value = "supervisionPhase2aBible", key = "#target")
    })
    public StudioCanonLineageEntity executeSeasonCanonHandover(long target, Handover req, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        long source = id(req.sourceProjectId());
        var owner = ownership.requireStudio(source, id(target), actor);
        if (source == target) {
            throw bad("请选择不同的上季项目");
        }
        var last = boundary(source, id(req.sourceFinalEpisodeId()), true);
        var entry = boundary(target, id(req.targetEntryEpisodeId()), false);
        var initial = governance.getSnapshot(source, TargetKinds.STORYBOARD_EPISODE, last.getId());
        if (!"LOCKED".equals(initial.state()) || initial.lockedBy() == null) {
            throw conflict("请先由导演锁定上季终集");
        }
        return copies.withCopies(source, target, actor, batch -> {
            var prepared = canon.prepare(target, req, last, entry, batch);
            return ownership.locked(prepared.keys(), rows -> {
                if (!owner.equals(ownership.requireStudio(source, target, actor))) {
                    throw denied();
                }
                var locked = rows.get(new Key(source, TargetKinds.STORYBOARD_EPISODE, last.getId()));
                if (!"LOCKED".equals(locked.getState()) || !approved(locked)) {
                    throw conflict("请先由导演锁定上季终集");
                }
                if (!last.equals(boundary(source, last.getId(), true)) || !entry.equals(boundary(target, entry.getId(), false))) {
                    throw conflict("分集已变更，请重新核对");
                }
                rows.forEach((key, state) -> {
                    if (key.project() == target) {
                        ownership.writable(key, state);
                    }
                });
                Map<String, Object> manifest;
                try {
                    manifest = canon.apply(target, owner, req, last, entry, prepared, actor);
                } catch (DuplicateKeyException ex) {
                    throw conflict("目标已有同名正史或画风基准，请先核对");
                }
                var audit = StudioCanonLineageEntity.builder().ownerType(owner.ownerType())
                        .ownerUserId(owner.ownerId()).lineageKind("SEASON_CANON_HANDOVER")
                        .sourceProjectId(source).sourceEpisodeId(last.getId()).targetProjectId(target)
                        .targetEntryEpisodeId(entry.getId()).inheritedManifestJson(json.write(manifest))
                        .executedBy(actor.userId()).build();
                lineage.insert(audit);
                gateway.scenes(entry.getStoryboardId(), entry.getId());
                outbox.publishEvent(target, null, Phase2bEventTypes.SEASON_CANON_HANDOVER_COMPLETED,
                        TargetKinds.STORYBOARD_EPISODE, entry.getId(), Map.of("lineageId", audit.getId(),
                                "sourceProjectId", source, "sourceFinalEpisodeId", last.getId(), "targetEntryEpisodeId", entry.getId()));
                return audit;
            });
        });
    }

    private StoryboardEpisode boundary(long project, long episode, boolean last) {
        var row = boards.requireOwnedStoryboardEpisode(project, episode);
        if (boards.listProjectEpisodes(project).stream().anyMatch(other -> last
                ? other.getEpisodeNumber() > row.getEpisodeNumber() : other.getEpisodeNumber() < row.getEpisodeNumber())) {
            throw bad("请核对上季终集和续季首集");
        }
        return row;
    }
}
