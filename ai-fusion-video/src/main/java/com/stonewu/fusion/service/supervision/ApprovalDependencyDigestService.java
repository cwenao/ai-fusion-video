package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import java.util.ArrayList;
import com.stonewu.fusion.service.resource.model.ResourceHeader;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.mapper.resource.ResourceRevisionMapper;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase4a.SceneAcousticRigEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VisualAnchorMatrixEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VocalActingScoreEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.MediaPrecheckEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.phase4a.TableReadSessionEntity;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.entity.generation.AudioTask;
import com.stonewu.fusion.mapper.generation.AudioTaskMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.MediaPrecheckMapper;
import com.stonewu.fusion.mapper.supervision.ProjectBudgetMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionRunEntity;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleSceneRigMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.PromptShotSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VoiceCastBindingMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VoiceDialogueAudioMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.BudgetPoolAllocationMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.PerformanceDialogueTrackMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.AutonomyGovernancePolicyMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.SceneAcousticRigMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.TableReadSessionMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.ShotReferencePackMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.VisualAnchorMatrixMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.VocalActingScoreMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.WorldStateSnapshotMapper;
import com.stonewu.fusion.mapper.supervision.phase5a.EpisodeScriptIrMapper;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.season.SeasonOutputs;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.TargetKey;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

import static com.stonewu.fusion.service.supervision.ApprovalScope.*;

/** 按审批对象投影依赖。顺序固定，托管媒体只查库内内容摘要，不做远程 I/O。 */
@Service
@RequiredArgsConstructor
public class ApprovalDependencyDigestService {
    @Autowired
    private ResourceRevisionMapper revisions;
    @Autowired
    private SeasonOutputs seasonOutputs;

    private final CanvasJson json;
    private final TargetGovernanceService governance;
    private final ResourceReadRepository resources;
    private final StoryboardItemMapper shots;
    private final StoryboardSceneMapper scenes;
    private final StoryboardMapper boards;
    private final AssetItemMapper assets;
    private final StoryboardEpisodeMapper episodes;
    private final MediaResourceMapper media;
    private final AudioTaskMapper audioTasks;
    private final WorldStateSnapshotMapper world;
    private final ShotReferencePackMapper packs;
    private final VisualAnchorMatrixMapper anchors;
    private final BibleCharacterVariantMapper variants;
    private final BibleSceneRigMapper rigs;
    private final EpisodeScriptIrMapper scripts;
    private final PromptShotSpecMapper prompts;
    private final VlmCriticReportMapper critics;
    private final MediaPrecheckMapper checks;
    private final TableReadSessionMapper tableReads;
    private final TimelineManifestMapper manifests;
    private final VocalActingScoreMapper scores;
    private final SceneAcousticRigMapper acoustics;
    private final VoiceDialogueAudioMapper dialogue;
    private final PerformanceDialogueTrackMapper performance;
    private final VoiceCastBindingMapper voices;
    private final ProjectBudgetMapper budgets;
    private final ProductionRunMapper productionRuns;
    private final BudgetPoolAllocationMapper pools;
    private final ShotTierRoutingPlanMapper routes;
    private final AutonomyGovernancePolicyMapper policies;

    public record Evidence(ApprovalScope scope, int targetVersion, String dependencyDigest, String snapshot) {
        public boolean matches(Integer version, String digest) {
            return Objects.equals(targetVersion, version) && dependencyDigest.equals(digest);
        }

        public void require(Integer version, String digest) {
            if (!matches(version, digest)) {
                var details = new LinkedHashMap<String, Object>();
                details.put("currentVersion", targetVersion);
                details.put("currentDigest", dependencyDigest);
                if (version != null) {
                    details.put("expectedVersion", version);
                }
                if (digest != null) {
                    details.put("expectedDigest", digest);
                }
                throw new SupervisionException(409, "APPROVAL_EVIDENCE_STALE", "审批依据已变化或缺失，请重新审阅", details);
            }
        }
    }

    public static SupervisionException stale() {
        return new SupervisionException(409, "APPROVAL_EVIDENCE_STALE", "审批依据已变化或缺失，请重新审阅", Map.of());
    }

    private Evidence evidence(ApprovalScope scope, long project, int version, Object dependencies) {
        var data = Map.of("scope", scope, "project", project, "targetVersion", version,
                "dependencies", dependencies, "rules", "6.1a.1");
        String snapshot = json.write(data);
        return new Evidence(scope, version, json.hash(json.read(snapshot, JsonNode.class)), snapshot);
    }

    private <T> QueryWrapper<T> ordered(long project) {
        return new QueryWrapper<T>().eq("project_id", project).orderByAsc("id");
    }

    private <T> List<T> project(BaseMapper<T> mapper, long project) {
        return mapper.selectList(ordered(project));
    }

    private <T> List<T> related(BaseMapper<T> mapper, long project, String field, long id) {
        return mapper.selectList(this.<T>ordered(project).eq(field, id));
    }

    public record Source(String address, String content) {
    }

    public Source fingerprint(long project, String raw) {
        String address = raw == null ? "" : raw.strip();
        if (address.isEmpty()) {
            return new Source(json.hash("ABSENT:"), null);
        }
        String addressDigest = json.hash("PRESENT:" + address);
        boolean managed = MediaReference.managed(address);
        String id = managed ? MediaReference.id(address) : address;
        var row = media.selectById(id);
        if (row == null || !Objects.equals(project, row.getProjectId()) || row.getContentHash() == null) {
            return new Source(addressDigest, null);
        }
        return new Source(addressDigest, json.hash(Arrays.asList(id, row.getContentHash(), row.getState(), row.getVersion())));
    }

    public boolean hasVerifiedSources(long project, long id) {
        var shot = shots.selectById(id);
        boolean present = false;
        for (String address : Arrays.asList(shot.getVideoUrl(), shot.getGeneratedVideoUrl())) {
            if (address == null || address.isBlank()) {
                continue;
            }
            present = true;
            String ref = address.strip();
            var row = media.selectById(MediaReference.managed(ref) ? MediaReference.id(ref) : ref);
            if (row == null || !Objects.equals(row.getProjectId(), project)
                    || row.getContentHash() == null || !"READY".equals(row.getState())) {
                return false;
            }
        }
        return present;
    }

    // 圣经允许以角色名为键。原场景完整入账，仅规范数字键用于查资产。
    private static boolean assetKey(String key) {
        String limit = Long.toString(Long.MAX_VALUE);
        return key.matches("[1-9][0-9]{0,18}") && (key.length() < limit.length() || key.compareTo(limit) <= 0);
    }

    public Evidence visual(long project, StoryboardItem shot, ApprovalScope scope) {
        long id = shot.getId();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", id);
        data.put("videoUrl", fingerprint(project, shot.getVideoUrl()));
        data.put("generatedVideoUrl", fingerprint(project, shot.getGeneratedVideoUrl()));
        data.put("frame", Arrays.asList(shot.getFirstFrameImageUrl(), shot.getLastFrameImageUrl(),
                shot.getVideoPrompt(), shot.getDialogue(), shot.getCharacterIds(), shot.getSceneAssetItemId()));
        var references = related(packs, project, "shot_id", id);
        data.put("pack", references);
        var anchorKeys = new HashSet<String>();
        var variantIds = new HashSet<Long>();
        for (var pack : references) {
            if (pack.getSelectedSlotBindingsJson() != null) {
                for (var slot : json.read(pack.getSelectedSlotBindingsJson(), JsonNode.class)) {
                    String kind = slot.path("targetKind").asText();
                    long target = slot.path("targetId").asLong();
                    anchorKeys.add(kind + ":" + target);
                    if ("CHARACTER_VARIANT".equals(kind)) {
                        variantIds.add(target);
                    }
                }
            }
        }
        var board = boards.selectById(shot.getStoryboardId());
        Long episodeId = shot.getStoryboardEpisodeId();
        if (episodeId == null && shot.getStoryboardSceneId() != null) {
            episodeId = scenes.selectById(shot.getStoryboardSceneId()).getEpisodeId();
        }
        if (board.getScriptId() != null && episodeId == null) {
            data.put("script", resources.require(CanvasValueType.SCRIPT, board.getScriptId(), false));
        }
        boolean preview = scope == EPISODE_CUT;
        data.put("prompt", preview ? List.of() : related(prompts, project, "shot_id", id));
        var characterAssets = new HashSet<Long>();
        if (shot.getCharacterIds() != null && !shot.getCharacterIds().isBlank()) {
            for (var item : json.read(shot.getCharacterIds(), JsonNode.class)) {
                var character = assets.selectById(item.asLong());
                if (character != null) {
                    characterAssets.add(character.getAssetId());
                }
            }
        }
        if (shot.getStoryboardSceneId() != null) {
            var scene = related(rigs, project, "scene_id", shot.getStoryboardSceneId());
            data.put("scene", scene);
            for (var rig : scene) {
                if (rig.getCharacterVariantMapJson() != null) {
                    json.read(rig.getCharacterVariantMapJson(), JsonNode.class).fieldNames()
                            .forEachRemaining(key -> {
                                if (assetKey(key)) {
                                    characterAssets.add(Long.parseLong(key));
                                }
                            });
                }
            }
        }
        if (episodeId != null) {
            var ep = episodes.selectById(episodeId);
            var boundaries = related(world, project, "episode_no", ep.getEpisodeNumber());
            // 锁稿后单独补录的分集 ENTRY 只供开拍准入使用，既有成对的世界状态仍完整签收。
            if (preview && boundaries.size() == 1 && "ENTRY".equals(boundaries.getFirst().getBoundaryType())
                    && CanonicalTargetKey.format(TargetKinds.STORYBOARD_EPISODE, ep.getId()).equals(boundaries.getFirst().getEntityKey())) {
                boundaries = List.of();
            }
            data.put("world", boundaries);
            boundaries.forEach(state -> variantIds.add(state.getActiveVariantId()));
            data.put("scriptIr", related(scripts, project, "episode_id", ep.getId()));
            if (ep.getScriptEpisodeId() != null) {
                data.put("scriptEpisode", resources.require(CanvasValueType.SCRIPT_EPISODE, ep.getScriptEpisodeId(), false));
            }
        }
        var cast = project(variants, project).stream().filter(v -> characterAssets.contains(v.getCharacterAssetId())
                || variantIds.contains(v.getId())).toList();
        data.put("variants", cast);
        cast.forEach(v -> anchorKeys.add("CHARACTER_VARIANT:" + v.getId()));
        data.put("anchors", project(anchors, project).stream().filter(a ->
                anchorKeys.contains(a.getTargetKind() + ":" + a.getTargetId())).toList());
        data.put("precheck", preview ? List.of() : checks.selectList(Wrappers.query(new MediaPrecheckEntity()).eq("project_id", project)
                .eq("target_kind", TargetKinds.SHOT).eq("target_id", id).orderByDesc("id").last("LIMIT 1")));
        // 并发预审的报告属于输出。签收和三色复验则必须包含最新报告。
        if (scope != VISUAL_EVALUATION_INPUT) {
            data.put("critic", preview ? List.of() : critics.selectList(Wrappers.<VlmCriticReportEntity>lambdaQuery()
                    .select(VlmCriticReportEntity.class, field -> !Set.of("decisionId", "summary", "signalMetricsJson")
                            .contains(field.getProperty()))
                    .eq(VlmCriticReportEntity::getProjectId, project).eq(VlmCriticReportEntity::getTargetKind, TargetKinds.SHOT)
                    .eq(VlmCriticReportEntity::getTargetId, id).orderByDesc(VlmCriticReportEntity::getId).last("LIMIT 1")));
        }
        data.put("policy", project(policies, project));
        data.put("sound", sound(scope, project, List.of(shot), related(scores, project, "shot_id", id),
                shot.getStoryboardSceneId() == null ? List.of() : related(acoustics, project, "scene_id", shot.getStoryboardSceneId())));
        // 旧版分集摘要内嵌的镜头信封使用 SHOT_SIGNOFF，保留其规范字节，依赖选择由外层作用域决定。
        return evidence(preview ? SHOT_SIGNOFF : scope, project, shot.getVersion(), data);
    }

    private Map<String, Object> sound(ApprovalScope scope, long project, List<StoryboardItem> items, List<VocalActingScoreEntity> lines,
                                      List<SceneAcousticRigEntity> environments) {
        Map<String, Object> data = new TreeMap<>();
        Set<Long> speakers = new HashSet<>();
        data.put("scores", lines);
        data.put("acoustics", environments);
        lines.forEach(line -> speakers.add(line.getSpeakerCharacterId()));
        for (var item : items) {
            long id = item.getId();
            var audio = related(dialogue, project, "shot_id", id);
            if (scope == AUDIO_TABLE_READ || scope == EPISODE_CUT) {
                audio = audio.stream().filter(line -> {
                    var resource = media.selectById(line.getAudioMediaId());
                    return resource == null || !Objects.equals(resource.getProjectId(), project)
                            || !ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT.name().equals(resource.getPurpose());
                }).toList();
            } else if (scope == SHOT_SIGNOFF) {
                // 正式 TTS 完成时只写任务产物，尚未手工绑定到对白表也必须影响终签。
                var voices = audioTasks.selectList(Wrappers.<AudioTask>lambdaQuery()
                        .select(AudioTask::getId, AudioTask::getResultJson)
                        .eq(AudioTask::getProjectId, project).eq(AudioTask::getShotId, id)
                        .eq(AudioTask::getPurpose, ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT.name())
                        .eq(AudioTask::getState, "COMPLETED").orderByAsc(AudioTask::getId));
                if (!voices.isEmpty()) {
                    data.put("formalVoice", voices.stream().map(task -> json.hash(Arrays.asList(task.getId(), task.getResultJson()))).toList());
                }
            }
            var acting = related(performance, project, "shot_id", id);
            audio.forEach(line -> speakers.add(line.getCharacterAssetId()));
            acting.forEach(line -> speakers.add(line.getCharacterAssetId()));
            data.put(String.valueOf(id), Arrays.asList(item.getDialogue(), item.getStoryboardSceneId(), audio,
                    acting.stream().map(track -> Arrays.asList(track.getCharacterAssetId(), track.getDialogueText(),
                            track.getDeliveryMode(), track.getEmotionStyle(), track.getProsodyMarkersJson(),
                            track.getSpeechStartMs(), track.getSpeechEndMs(), track.getDialogueAudioMediaId())).toList()));
        }
        data.put("voices", project(voices, project).stream().filter(v -> speakers.contains(v.getCharacterAssetId())).toList());
        return data;
    }

    public Evidence audio(long project, long episode, String mix, int version) {
        var items = shots.episodeShots(episode);
        var lines = related(scores, project, "episode_id", episode);
        if (mix == null) {
            // 听审写回的派生音轨与更新时间不属于下一次合成的输入。
            for (var line : lines) {
                line.setProcessedAudioMediaId(null);
                line.setUpdatedAt(null);
            }
        }
        var sceneIds = scenes.selectList(Wrappers.<StoryboardScene>lambdaQuery()
                .select(StoryboardScene::getId).eq(StoryboardScene::getEpisodeId, episode))
                .stream().map(StoryboardScene::getId).toList();
        List<SceneAcousticRigEntity> environments = sceneIds.isEmpty() ? List.of()
                : acoustics.selectList(Wrappers.<SceneAcousticRigEntity>lambdaQuery()
                        .eq(SceneAcousticRigEntity::getProjectId, project)
                        .in(SceneAcousticRigEntity::getSceneId, sceneIds).orderByAsc(SceneAcousticRigEntity::getId));
        var dependencies = Arrays.asList(episode, fingerprint(project, mix), sound(AUDIO_TABLE_READ, project, items, lines, environments),
                items.stream().map(item -> Arrays.asList(item.getId(), item.getFirstFrameImageUrl(),
                        item.getImageUrl(), item.getSortOrder())).toList(), project(policies, project));
        return evidence(AUDIO_TABLE_READ, project, version, dependencies);
    }

    public boolean approved(TableReadSessionEntity row) {
        return Integer.valueOf(1).equals(row.getHumanApproved()) && AUDIO_TABLE_READ.name().equals(row.getApprovalScope())
                && row.getTargetVersion() != null && row.getEvidenceSnapshotJson() != null
                && audio(row.getProjectId(), row.getEpisodeId(), row.getRenderedAudioMediaId(), row.getTargetVersion())
                .matches(row.getTargetVersion(), row.getDependencyDigest());
    }

    public Evidence evaluationInput(long project, String kind, long id) {
        if (TargetKinds.SHOT.equals(kind)) {
            var shot = ownedShot(project, id);
            return visual(project, shot, VISUAL_EVALUATION_INPUT);
        }
        return target(project, kind, id);
    }

    private StoryboardItem ownedShot(long project, long id) {
        var header = resources.require(CanvasValueType.SHOT, id, false);
        if (!Objects.equals(header.projectId(), project)) {
            throw stale();
        }
        return shots.selectById(id);
    }

    public Evidence target(long project, String kind, long id) {
        return target(project, kind, id, null);
    }

    // 同批次的另一镜已经写回。只还原写回产生的两个输出字段和修订号，其余依赖全部取当前值。
    private StoryboardItem batchInput(long project, StoryboardItem shot, String run, ResourceHeader parent) {
        if (run == null || shot.getGeneratedVideoUrl() == null) {
            return shot;
        }
        var revision = revisions.batchVideoWriteback(project, shot.getId(), shot.getVersion(), run,
                parent.resourceType().code(), parent.resourceId());
        if (revision == null) {
            return shot;
        }
        var after = json.read(revision.getAfterJson(), JsonNode.class);
        if (!shot.getGeneratedVideoUrl().equals(after.path("generatedVideoUrl").textValue())
                || !Objects.equals(shot.getVideoPrompt(), after.path("videoPrompt").textValue())) {
            return shot;
        }
        var before = json.read(revision.getBeforeJson(), JsonNode.class);
        var original = new StoryboardItem();
        BeanUtils.copyProperties(shot, original);
        original.setVersion(shot.getVersion() - 1);
        original.setGeneratedVideoUrl(before.path("generatedVideoUrl").textValue());
        original.setVideoPrompt(before.path("videoPrompt").textValue());
        return original;
    }

    private Evidence target(long project, String kind, long id, String run) {
        return target(project, kind, id, run, null, null);
    }

    private Evidence target(long project, String kind, long id, String run, Long subject, JsonNode siblings) {
        var scope = ApprovalScope.of(kind);
        if (scope == SHOT_SIGNOFF) {
            return visual(project, ownedShot(project, id), scope);
        }
        var type = CanvasValueType.fromCode(kind);
        var header = resources.require(type, id, false);
        if (!Objects.equals(header.projectId(), project)) {
            throw stale();
        }
        var state = new LinkedHashMap<String, Object>();
        state.put("target", header);
        if (scope == LOOKDEV) {
            long assetId = type == CanvasValueType.ASSET_ITEM ? assets.selectById(id).getAssetId() : id;
            var cast = related(variants, project, "character_asset_id", assetId);
            var variantIds = cast.stream().map(BibleCharacterVariantEntity::getId).toList();
            var associated = anchors.selectList(Wrappers.<VisualAnchorMatrixEntity>lambdaQuery()
                    .eq(VisualAnchorMatrixEntity::getProjectId, project)
                    .and(query -> {
                        query.nested(prop -> prop.eq(VisualAnchorMatrixEntity::getTargetKind, "PROP")
                                .eq(VisualAnchorMatrixEntity::getTargetId, assetId));
                        if (!variantIds.isEmpty()) {
                            query.or(variant -> variant.eq(VisualAnchorMatrixEntity::getTargetKind, "CHARACTER_VARIANT")
                                    .in(VisualAnchorMatrixEntity::getTargetId, variantIds));
                        }
                    }).orderByAsc(VisualAnchorMatrixEntity::getId));
            state.put("assetId", assetId);
            state.put("variants", cast);
            state.put("anchors", associated);
        } else if (scope == NARRATIVE) {
            // 剧本场次的修订由目标版本承载，分集仅引用映射到该剧本分集的执行稿。
            if (type == CanvasValueType.SCRIPT_EPISODE) {
                var linked = episodes.selectList(Wrappers.<StoryboardEpisode>lambdaQuery()
                        .eq(StoryboardEpisode::getScriptEpisodeId, id).orderByAsc(StoryboardEpisode::getId));
                state.put("scripts", linked.stream().map(ep -> related(scripts, project, "episode_id", ep.getId())).toList());
            } else if (type == CanvasValueType.SCRIPT) {
                var linked = boards.selectList(Wrappers.<Storyboard>lambdaQuery()
                        .eq(Storyboard::getProjectId, project).eq(Storyboard::getScriptId, id));
                var ids = linked.stream().map(Storyboard::getId).toList();
                if (!ids.isEmpty()) {
                    var children = episodes.selectList(Wrappers.<StoryboardEpisode>lambdaQuery()
                            .in(StoryboardEpisode::getStoryboardId, ids).orderByAsc(StoryboardEpisode::getId));
                    state.put("scripts", children.stream().map(ep -> related(scripts, project, "episode_id", ep.getId())).toList());
                }
            }
        } else {
            var items = switch (type) {
                case STORYBOARD_EPISODE -> shots.episodeShots(id);
                case STORYBOARD -> shots.selectList(Wrappers.<StoryboardItem>lambdaQuery()
                        .eq(StoryboardItem::getStoryboardId, id).orderByAsc(StoryboardItem::getId));
                case STORYBOARD_SCENE -> shots.selectList(Wrappers.<StoryboardItem>lambdaQuery()
                        .eq(StoryboardItem::getStoryboardSceneId, id).orderByAsc(StoryboardItem::getId));
                default -> throw stale();
            };
            var digests = new ArrayList<String>();
            int revision = header.version();
            for (var shot : items) {
                var input = siblings == null ? batchInput(project, shot, run, header)
                        : seasonOutputs.input(shot, subject, siblings);
                // 每笔同批回填同时推进一次父资源空修订。其余修订仍须使原审批失效。
                if (siblings == null || input != shot && seasonOutputs.touchesEpisode(project, id, shot)) {
                    revision -= shot.getVersion() - input.getVersion();
                }
                digests.add(visual(project, input, EPISODE_CUT).dependencyDigest());
            }
            state.put("shots", digests);
            if (revision != header.version()) {
                state.put("target", new ResourceHeader(type, id, project, revision, header.deleted()));
                return evidence(scope, project, revision, state);
            }
        }
        return evidence(scope, project, header.version(), state);
    }

    public static String routingDigest(CanvasJson json, ShotTierRoutingPlanEntity plan) {
        return json.hash(Arrays.asList(ApprovalScope.ROUTING_PLAN, plan.getProjectId(), plan.getShotId(),
                plan.getTargetVersion(), plan.getPlanVersion(), plan.getPurpose(), plan.getShotTier(),
                plan.getSelectedModelCode(), plan.getSelectedGenerationMode(), plan.getDialectFamily(),
                plan.getCompiledDialectPrompt(), json.read(plan.getReferenceBindingsJson(), JsonNode.class),
                json.read(plan.getFallbackChainJson(), JsonNode.class), plan.getAttemptIndex(),
                json.read(plan.getFrozenQuoteJson(), JsonNode.class)));
    }

    private Evidence decision(DecisionInboxEntity row, List<Long> ids) {
        return decision(row, ids, null, null);
    }

    private Evidence decision(DecisionInboxEntity row, List<Long> ids, String run, Long subject) {
        long project = row.getProjectId();
        String kind = row.getTargetKind();
        if (row.getReviewRunId() != null && "TABLE_READ".equals(row.getCategory())) {
            var session = tableReads.selectForUpdate(project, row.getTargetId());
            if (session == null || session.getTargetVersion() == null || session.getRenderedAudioMediaId() == null
                    || !Integer.valueOf(1).equals(session.getGatePassed())) {
                throw stale();
            }
            var live = audio(project, session.getEpisodeId(), session.getRenderedAudioMediaId(), session.getTargetVersion());
            live.require(session.getTargetVersion(), session.getDependencyDigest());
            return live;
        }
        if (row.getReviewRunId() != null && "ANIMATIC_PRE_VIZ".equals(row.getCategory())) {
            var proof = json.read(row.getEvidenceJson(), JsonNode.class);
            var manifest = manifests.selectById(proof.path("manifestId").asLong());
            if (manifest == null || manifest.getProjectId() != project || manifest.getAnimaticMediaId() == null
                    || !manifest.getAnimaticMediaId().equals(proof.path("animaticMediaId").asText())
                    || row.getId() != null && !row.getId().equals(manifest.getAnimaticDecisionId())) {
                throw stale();
            }
            var siblings = subject == null ? null : seasonOutputs.siblings(row, subject);
            var base = target(project, kind, row.getTargetId(), run, subject, siblings);
            return evidence(EPISODE_CUT, project, manifest.getVersion(), List.of(base.dependencyDigest(),
                    manifest.getId(), fingerprint(project, manifest.getAnimaticMediaId()), manifest.getVideoClipsJson()));
        }
        if ("BUDGET_EXCEEDED".equals(row.getCategory())) {
            var budget = project(budgets, project);
            return evidence(BUDGET_QUOTA, project, budget.isEmpty() ? 0 : budget.getFirst().getVersion(),
                    Arrays.asList(budget, project(pools, project), project(routes, project), row.getRequestedBudgetUnits()));
        }
        if ("SCHEDULE_DEADLINE_BREACH".equals(row.getCategory())) {
            long id = json.read(row.getEvidenceJson(), JsonNode.class).path("runId").asLong();
            var current = productionRuns.selectByIdForUpdate(id);
            if (current == null || current.getProjectId() != project || !row.getId().equals(current.getHoldDecisionId())) {
                throw stale();
            }
            return schedule(current, current.getVersion(), RunEpochService.epoch(current));
        }
        if (kind == null && ids.isEmpty() && "REWORK_LIMIT".equals(row.getCategory())) {
            var header = resources.require(CanvasValueType.PROJECT, project, false);
            return evidence(NARRATIVE, project, header.version(), Arrays.asList(header, json.read(row.getEvidenceJson(), JsonNode.class)));
        }
        if (kind == null || ids.isEmpty()) {
            throw stale();
        }
        var targets = ids.stream().distinct().sorted().map(id -> target(project, kind, id, run)).toList();
        return evidence(ApprovalScope.of(kind), project, targets.getFirst().targetVersion(),
                targets.size() == 1
                        ? json.read(targets.getFirst().snapshot(), JsonNode.class)
                        : targets.stream().map(value -> json.read(value.snapshot(), JsonNode.class)).toList());
    }

    public boolean current(DecisionInboxEntity row, List<Long> ids) {
        return current(row, ids, null);
    }

    public boolean current(DecisionInboxEntity row, List<Long> ids, String run) {
        return current(row, ids, run, null);
    }

    public boolean current(DecisionInboxEntity row, List<Long> ids, String run, Long subject) {
        var live = decision(row, ids, run, subject);
        return live.scope().name().equals(row.getApprovalScope()) && row.getEvidenceSnapshotJson() != null
                && live.matches(row.getTargetVersion(), row.getDependencyDigest())
                && json.hash(json.read(row.getEvidenceSnapshotJson(), JsonNode.class)).equals(row.getDependencyDigest());
    }

    void lockTargets(DecisionInboxEntity row, List<Long> ids) {
        if (!"BUDGET_EXCEEDED".equals(row.getCategory()) && row.getTargetKind() != null) {
            governance.lockTargetsForUpdate(row.getProjectId(), ids.stream()
                    .map(id -> new TargetKey(row.getTargetKind(), id)).toList());
        }
    }

    public void bind(DecisionInboxEntity row, List<Long> ids) {
        lockTargets(row, ids);
        bindEvidence(row, decision(row, ids));
    }

    // 暂停事务会推进一次批次版本及代次，必须签收暂停后的确切交付计划。
    public void bindScheduleHold(DecisionInboxEntity row, ProductionRunEntity run) {
        bindEvidence(row, schedule(run, Math.incrementExact(run.getVersion()),
                Math.incrementExact(RunEpochService.epoch(run))));
    }

    private Evidence schedule(ProductionRunEntity run, int version, long epoch) {
        return evidence(NARRATIVE, run.getProjectId(), version, Map.of("runId", run.getId(),
                "runEpoch", epoch, "schedule", json.read(run.getScheduleJson(), JsonNode.class)));
    }

    private void bindEvidence(DecisionInboxEntity row, Evidence value) {
        row.setTargetVersion(value.targetVersion());
        row.setApprovalScope(value.scope().name());
        row.setDependencyDigest(value.dependencyDigest());
        row.setEvidenceSnapshotJson(value.snapshot());
    }

    void lockBudget(long project) {
        budgets.selectByProjectIdForUpdate(project);
        pools.selectByProjectIdForUpdate(project);
    }

    public void verify(DecisionInboxEntity row, List<Long> ids) {
        lockTargets(row, ids);
        if (BUDGET_QUOTA.name().equals(row.getApprovalScope())) {
            lockBudget(row.getProjectId());
        }
        var live = decision(row, ids);
        live.require(row.getTargetVersion(), row.getDependencyDigest());
        if (!live.scope().name().equals(row.getApprovalScope()) || row.getEvidenceSnapshotJson() == null
                || !json.hash(json.read(row.getEvidenceSnapshotJson(), JsonNode.class)).equals(row.getDependencyDigest())) {
            throw stale();
        }
    }
}
