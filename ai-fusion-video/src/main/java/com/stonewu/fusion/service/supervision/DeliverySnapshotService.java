package com.stonewu.fusion.service.supervision;

import java.util.TreeSet;
import com.stonewu.fusion.entity.media.MediaResourceEntity;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.VideoClip;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.SubtitleCue;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.entity.supervision.phase2a.*;
import com.stonewu.fusion.entity.supervision.phase3a.*;
import com.stonewu.fusion.entity.supervision.phase4a.*;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.mapper.supervision.phase2a.*;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.*;
import com.stonewu.fusion.mapper.supervision.phase4a.*;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.stonewu.fusion.service.supervision.ComplianceLexicon.AuditMode;
import com.stonewu.fusion.substrate.v1.DeliveryEvidenceV1;
import com.stonewu.fusion.substrate.v1.SignOffV1.MachineSigning;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class DeliverySnapshotService {
    private final HealthReviewBoundary health;
    private final ChargeLedgerService charges;
    private final SnapshotApprovals approvals;
    private final DeliveryEvidenceExporter exporter;
    private final ResourceReadRepository resources;
    private final ProductionRunMapper runs;
    private final StoryboardItemMapper shots;
    private final StoryboardEpisodeMapper episodes;
    private final HonestDeliveryHardGate hardGate;
    private final DeliverySnapshotMapper snapshots;
    private final DeliverySignoffMapper signatures;
    private final OrphanArtifactMapper orphans;
    private final MediaResourceMapper media;
    private final AssetMapper assets;
    private final ShotReferencePackMapper packs;
    private final VisualAnchorMatrixMapper anchors;
    private final PerformanceDialogueTrackMapper tracks;
    private final VocalActingScoreMapper scores;
    private final VoiceCastBindingMapper voices;
    private final VoiceDialogueAudioMapper audios;
    private final TimelineManifestMapper manifests;
    private final SoundscapeEpisodeMixPlanMapper mixes;
    private final SoundscapeCueAssetMapper cues;
    private final PhysicalTabooMapper taboos;
    private final CanvasJson json;
    private final SnapshotCompliance compliance;
    private final ComplianceSignOffGate gate;
    private final ComplianceOutputMapper outputs;

    public record Ticket(long deliverySnapshotId, String snapshotDigest) {
        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        public String legalDisclaimer() {
            return CompliancePolicyService.DISCLAIMER;
        }

        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        public boolean autoPublishEnabled() {
            return false;
        }
    }

    public static class Stale extends SupervisionException {
        public Stale() {
            super(409, "DELIVERY_SNAPSHOT_STALE", "交付清单已变化，请重新送审", Map.of());
        }
    }

    private static final class ReviewInvalidated extends Stale {
    }

    private void project(long project, long episode) {
        resources.require(CanvasValueType.PROJECT, project, true);
        var header = resources.require(CanvasValueType.STORYBOARD_EPISODE, episode, true);
        if (!Objects.equals(header.projectId(), project)) {
            throw SupervisionException.notFound("分集不存在");
        }
    }

    private DeliverySnapshot latest(long project, long episode) {
        return snapshots.selectOne(Wrappers.<DeliverySnapshot>query().eq("project_id", project)
                .eq("episode_id", episode).orderByDesc("snapshot_version").last("LIMIT 1"));
    }

    private Long epoch(long project, Long run) {
        if (run == null) {
            return null;
        }
        var row = runs.selectByIdForUpdate(run);
        if (row == null || row.getProjectId() != project || !"RUNNING".equals(row.getStatus())) {
            throw new Stale();
        }
        return RunEpochService.epoch(row);
    }

    private <T> QueryWrapper<T> ordered(long project) {
        return new QueryWrapper<T>().eq("project_id", project).orderByAsc("id").last("FOR UPDATE");
    }

    private void add(Set<String> ids, String raw) {
        if (raw != null && !raw.isBlank()) {
            ids.add(MediaReference.managed(raw) ? MediaReference.id(raw) : raw);
        }
    }

    private void collect(JsonNode node, Set<String> ids) {
        for (String field : List.of("mediaResourceId", "mediaId", "sampleMediaId", "audioMediaId",
                "dialogueAudioMediaId", "sourceAudioMediaId", "processedAudioMediaId")) {
            node.findValuesAsText(field).forEach(v -> {
                if (!"null".equals(v)) {
                    add(ids, v);
                }
            });
        }
    }

    private Map<String, MediaResourceEntity> lockedMedia(long project, Set<String> ids) {
        if (ids.isEmpty()) {
            throw HonestDeliveryHardGate.missing();
        }
        var rows = media.selectList(Wrappers.<MediaResourceEntity>lambdaQuery()
                .eq(MediaResourceEntity::getProjectId, project).in(MediaResourceEntity::getId, ids)
                .eq(MediaResourceEntity::getState, "READY").isNotNull(MediaResourceEntity::getContentHash)
                .orderByAsc(MediaResourceEntity::getId).last("FOR UPDATE"));
        var locked = new HashMap<String, MediaResourceEntity>();
        rows.forEach(row -> locked.put(row.getId(), row));
        if (!locked.keySet().equals(ids)) {
            throw HonestDeliveryHardGate.missing();
        }
        return locked;
    }

    private DeliverySnapshot capture(long project, long episode, Long run, int version, JsonNode manifest, AuditMode mode) {
        Long current = epoch(project, run);
        var items = shots.episodeShots(episode);
        if (items.isEmpty()) {
            throw HonestDeliveryHardGate.missing();
        }
        var keys = items.stream().map(StoryboardItem::getId).toList();
        var targets = new ArrayList<Map<String, Object>>();
        var ids = new TreeSet<String>();
        var lines = new TreeMap<Long, String>();
        var checks = new TreeMap<Long, List<String>>();
        for (long key : keys.stream().sorted().toList()) {
            resources.require(CanvasValueType.SHOT, key, true);
        }
        for (var item : shots.episodeShots(episode)) {
            lines.put(item.getId(), item.getDialogue());
            for (var value : Arrays.asList(item.getVideoUrl(), item.getGeneratedVideoUrl(), item.getFirstFrameImageUrl(),
                    item.getLastFrameImageUrl(), item.getImageUrl(), item.getReferenceImageUrl())) {
                add(ids, value);
            }
            var target = new LinkedHashMap<String, Object>();
            var source = Phase2aManagedMediaHelper.shotVideoReference(item);
            if (manifest.isNull() && (source == null || source.isBlank())) {
                throw HonestDeliveryHardGate.missing();
            }
            target.put("sourceType", manifest.isNull() ? "STORYBOARD" : "TIMELINE");
            target.put("shotId", item.getId());
            target.put("version", item.getVersion());
            target.put("mediaId", MediaReference.managed(source) ? MediaReference.id(source) : source);
            if (item.getProvenanceType() != null) {
                target.put("provenanceType", item.getProvenanceType());
            }
            target.put("shot", item);
            targets.add(target);
        }
        var packsInUse = packs.selectList(this.<ShotReferencePackEntity>ordered(project).in("shot_id", keys));
        var ref = new TreeMap<Long, String>();
        for (var pack : packsInUse) {
            var bindings = json.read(pack.getSelectedSlotBindingsJson(), JsonNode.class);
            collect(bindings, ids);
            var matrices = new ArrayList<VisualAnchorMatrixEntity>();
            for (var slot : bindings) {
                matrices.addAll(anchors.selectList(this.<VisualAnchorMatrixEntity>ordered(project)
                        .eq("target_id", slot.path("targetId").asLong()).eq("target_kind", slot.path("targetKind").asText())));
            }
            ref.put(pack.getShotId(), json.hash(List.of(pack, matrices)));
        }
        var acting = tracks.selectList(this.<PerformanceDialogueTrackEntity>ordered(project).in("shot_id", keys));
        var vocal = scores.selectList(this.<VocalActingScoreEntity>ordered(project).in("shot_id", keys));
        var audio = audios.selectList(this.<VoiceDialogueAudioEntity>ordered(project).in("shot_id", keys));
        var cast = new TreeSet<Long>();
        acting.stream().map(track -> track.getCharacterAssetId()).filter(Objects::nonNull).forEach(cast::add);
        vocal.stream().map(line -> line.getSpeakerCharacterId()).filter(Objects::nonNull).forEach(cast::add);
        audio.stream().map(line -> line.getCharacterAssetId()).filter(Objects::nonNull).forEach(cast::add);
        List<VoiceCastBindingEntity> bindings = cast.isEmpty() ? List.of()
                : voices.selectList(this.<VoiceCastBindingEntity>ordered(project).in("character_asset_id", cast));
        var dialogue = json.object(Map.of("verbatim", lines, "performance", acting, "lines", vocal, "audio", audio));
        collect(dialogue, ids);
        bindings.forEach(v -> add(ids, v.getSampleMediaId()));
        var mix = mixes.selectList(this.<SoundscapeEpisodeMixPlanEntity>ordered(project).eq("episode_id", episode));
        var soundtrack = new TreeMap<Long, SoundscapeCueAssetEntity>();
        for (var plan : mix) {
            for (var raw : Arrays.asList(plan.getBgmSegmentsJson(), plan.getSfxEventsJson())) {
                if (raw != null) {
                    for (var cue : json.read(raw, JsonNode.class)) {
                        var asset = cues.selectOne(this.<SoundscapeCueAssetEntity>ordered(project)
                                .eq("id", cue.required("cueId").asLong()));
                        if (asset == null) {
                            throw new Stale();
                        }
                        soundtrack.put(asset.getId(), asset);
                        add(ids, asset.getAudioMediaId());
                    }
                }
            }
        }
        var timeline = new ArrayList<Object>();
        for (var cut : manifests.selectList(this.<TimelineManifestEntity>ordered(project).eq("episode_id", episode))) {
            timeline.add(Arrays.asList(cut.getId(), cut.getVersion(), cut.getVideoClipsJson(), cut.getDialogueClipsJson(),
                    cut.getBgmSfxClipsJson(), cut.getSubtitleCuesJson()));
            for (var clips : Arrays.asList(cut.getVideoClipsJson(), cut.getDialogueClipsJson(), cut.getBgmSfxClipsJson())) {
                if (clips != null) {
                    collect(json.read(clips, JsonNode.class), ids);
                }
            }
        }
        collect(manifest, ids);
        var files = lockedMedia(project, ids);
        var digests = new TreeMap<String, String>();
        files.forEach((id, file) -> digests.put(id, file.getContentHash()));
        for (var target : targets) {
            if (target.get("mediaId") != null) {
                target.put("mediaDigest", digests.get(target.get("mediaId")));
                var source = files.get(target.get("mediaId"));
                long shot = (Long) target.get("shotId");
                if (source == null) {
                    throw HonestDeliveryHardGate.missing();
                }
                var item = (StoryboardItem) target.get("shot");
                // 按实际入库的不可变产物判轨，重新选型和改写路由计划不会改变历史片段。
                boolean local = source.getRequestId() != null && source.getRequestId().startsWith("p3b-25d-");
                if (local && acting.stream().noneMatch(track -> track.getShotId().equals(shot)
                        && Set.of("OFF_SCREEN_VO", "INNER_MONOLOGUE_OS").contains(track.getDeliveryMode()))) {
                    RenderTracks.requireCloud(item);
                }
                target.put("renderTrackType", local ? RenderTracks.LOCAL : RenderTracks.CLOUD);
                // 直接合成原片的历史分镜没有剪辑时长，按入库时实测的完整片长计帧。
                if (item.getDuration() == null && source.getDurationMs() == null) {
                    throw HonestDeliveryHardGate.missing();
                }
                double seconds = item.getDuration() == null ? source.getDurationMs() / 1000.0 : item.getDuration().doubleValue();
                target.put("targetFrames", ShotFrames.of(seconds, 24).frames());
                checks.put(shot, ModalityCheckPlan.plan("VIDEO".equals(source.getMediaKind()),
                        Boolean.TRUE.equals(source.getHasAudio()), lines.get(shot)).required());
            }
        }
        var names = new TreeMap<Long, String>();
        for (var track : acting) {
            if (track.getCharacterAssetId() != null) {
                var speaker = assets.selectOne(this.<Asset>ordered(project).eq("type", "character")
                        .eq("id", track.getCharacterAssetId()));
                if (speaker != null) {
                    names.put(speaker.getId(), speaker.getName());
                }
            }
        }
        var row = new DeliverySnapshot();
        row.setProjectId(project);
        row.setEpisodeId(episode);
        row.setProductionRunId(run);
        row.setRunEpoch(current);
        row.setSnapshotVersion(version);
        row.setProductionProfile("SERIES_EPISODE");
        var ep = episodes.selectById(episode);
        var caption = new EpisodeCopy(ep.getTitle(), ep.getSynopsis(), ep.getEpisodeNumber());
        var body = new LinkedHashMap<String, Object>(Map.of("episode", caption, "targets", targets,
                "timeline", timeline, "mix", mix, "soundtrack", soundtrack, "speakers", names, "manifest", manifest));
        if (manifest.isNull()) {
            body.putAll(RenderTracks.summarize(targets));
        }
        var binding = health.requireBinding(project, List.of(caption, targets, dialogue, timeline, manifest),
                mode == AuditMode.RECORD);
        row.setShotTargetsJson(json.write(body));
        row.setManifestDigest(manifest.isNull() ? null : json.hash(manifest));
        row.setInputMediaDigestsJson(json.write(digests));
        row.setDialogueVerbatimJson(json.write(dialogue));
        row.setRefPackDigestsJson(json.write(ref));
        row.setVoiceBindingsJson(json.write(bindings));
        row.setRequiredChecksJson(json.write(Map.of("checks", List.of("MEDIA", "DIALOGUE", "REFERENCES", "VOICE"),
                "byShot", checks,
                "taboos", taboos.selectList(this.<PhysicalTaboo>ordered(project)
                        .and(q -> q.isNull("shot_id").or().in("shot_id", keys))))));
        row.setRequiredSignoffsJson(json.write(List.of("SHOWRUNNER")));
        compliance.bind(row, targets, mode, binding);
        if (manifest.isNull()) {
            hardGate.sources(row, files);
        } else {
            // 剪辑签署依据是经 ProductionTimelines 校验的选段，允许静帧和独立音轨。
            for (var span : manifest.required("spans")) {
                var source = span.required("source");
                var file = files.get(source.required("mediaId").asText());
                if (file == null || !file.getContentHash().equals(source.required("sha256").asText())) {
                    throw HonestDeliveryHardGate.missing();
                }
            }
        }
        row.setSnapshotDigest(digest(row));
        row.setStatus("FROZEN");
        return row;
    }

    public record MasterInput(Ticket ticket, List<StoryboardItem> shots, Map<Long, PerformanceDialogueTrackEntity> tracks,
                              Map<Long, String> names, SoundscapeEpisodeMixPlanEntity mix,
                              Map<Long, SoundscapeCueAssetEntity> soundtrack, Map<Long, String> voiceText,
                              List<VideoClip> clips, List<SubtitleCue> subtitles, JsonNode disclosure) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = Stale.class)
    public MasterInput master(long project, long episode) {
        charges.lockForRelease(project);
        var row = verified(project, episode, null, null, true);
        var body = json.read(row.getShotTargetsJson(), JsonNode.class);
        var ordered = new ArrayList<StoryboardItem>();
        for (var target : body.required("targets")) {
            ordered.add(json.read(target.required("shot").toString(), StoryboardItem.class));
        }
        var byShot = new HashMap<Long, PerformanceDialogueTrackEntity>();
        var dialogue = json.read(row.getDialogueVerbatimJson(), JsonNode.class);
        for (var entry : dialogue.required("performance")) {
            var track = json.read(entry.toString(), PerformanceDialogueTrackEntity.class);
            byShot.put(track.getShotId(), track);
        }
        var voiceText = new HashMap<Long, String>();
        for (var entry : dialogue.required("audio")) {
            voiceText.put(entry.required("shotId").asLong(), entry.path("dialogueText").textValue());
        }
        var mix = body.required("mix");
        var plan = mix.isEmpty() ? null : json.read(mix.get(0).toString(), SoundscapeEpisodeMixPlanEntity.class);
        List<VideoClip> clips = List.of();
        List<SubtitleCue> cues = List.of();
        // 只用作用域定位清单，字幕内容取自已签署的时间线快照。
        Long id = plan == null ? null : plan.getTimelineManifestId();
        if (id == null && !body.required("timeline").isEmpty()) {
            var cut = manifests.selectOne(Wrappers.<TimelineManifestEntity>lambdaQuery()
                    .select(TimelineManifestEntity::getId).eq(TimelineManifestEntity::getProjectId, project)
                    .eq(TimelineManifestEntity::getScopeKey, "EP:" + episode));
            id = cut == null ? null : cut.getId();
        }
        for (var cut : body.required("timeline")) {
            if (Objects.equals(id, cut.required(0).asLong())) {
                clips = json.read(cut.required(2).textValue(), new TypeReference<>() {
                });
                if (cut.hasNonNull(5)) {
                    cues = json.read(cut.get(5).textValue(), new TypeReference<>() {
                    });
                }
            }
        }
        return new MasterInput(ticket(row), ordered, byShot,
                json.read(body.required("speakers").toString(), new TypeReference<>() {
                }), plan, json.read(body.required("soundtrack").toString(), new TypeReference<>() {
                }), voiceText, clips, cues, body);
    }

    private String digest(DeliverySnapshot row) {
        var data = json.object(row);
        data.remove(List.of("id", "createdAt", "snapshotDigest", "status", "invalidationReason",
                "legalDisclaimer", "autoPublishEnabled"));
        for (var field : List.copyOf(data.properties())) {
            if (field.getKey().endsWith("Json") && field.getValue().isTextual()) {
                data.set(field.getKey(), json.read(field.getValue().asText(), JsonNode.class));
            }
        }
        return json.hash(data);
    }

    public DeliverySnapshot inspect(long project, long episode, long snapshotId) {
        var row = snapshots.selectById(snapshotId);
        if (row == null || row.getProjectId() != project || row.getEpisodeId() != episode) {
            throw SupervisionException.notFound("交付快照不存在");
        }
        return row;
    }

    public record EpisodeCopy(String title, String synopsis, Integer episodeNumber) {
    }

    public record Release(Ticket ticket, EpisodeCopy episode, List<String> dialogue) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = {Stale.class, HonestDeliveryHardGate.Rejected.class})
    public Release release(long project, long episode, String mediaId, Ticket expected) {
        charges.lockForRelease(project);
        var row = assertDelivery(project, episode, expected, null, mediaId);
        if (!"DELIVERED".equals(row.getStatus())) {
            throw HonestDeliveryHardGate.blocked();
        }
        var copy = json.read(row.getShotTargetsJson(), JsonNode.class).required("episode");
        var lines = json.read(row.getDialogueVerbatimJson(), JsonNode.class);
        var text = new ArrayList<String>();
        lines.required("verbatim").forEach(line -> {
            if (line.isTextual()) {
                text.add(line.textValue());
            }
        });
        lines.findValues("dialogueText").stream().filter(JsonNode::isTextual).map(JsonNode::textValue).forEach(text::add);
        return new Release(ticket(row), json.read(copy.toString(), EpisodeCopy.class), List.copyOf(text));
    }

    private Ticket ticket(DeliverySnapshot row) {
        return new Ticket(row.getId(), row.getSnapshotDigest());
    }

    private void transition(DeliverySnapshot row, String state, String reason) {
        if ("INVALIDATED".equals(state) || "SUPERSEDED".equals(state)) {
            approvals.close(row, null, state, null);
        }
        snapshots.update(null, Wrappers.<DeliverySnapshot>update().eq("id", row.getId())
                .eq("status", row.getStatus()).set("status", state).set("invalidation_reason", reason));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ApprovalDependencyDigestService.Evidence previewFreeze(long project, long episode, Long run) {
        charges.lockForRelease(project);
        project(project, episode);
        var prior = latest(project, episode);
        int next = prior == null ? 1 : prior.getSnapshotVersion() + 1;
        var row = capture(project, episode, run, next, json.read("null", JsonNode.class), AuditMode.READ_ONLY);
        return new ApprovalDependencyDigestService.Evidence(ApprovalScope.EPISODE_CUT, next,
                row.getSnapshotDigest(), row.getShotTargetsJson());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Ticket freeze(long project, long episode, Long run, Object manifest) {
        if (manifest != null) {
            throw HonestDeliveryHardGate.blocked();
        }
        return createSnapshot(project, episode, run, json.read("null", JsonNode.class));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Ticket freezeEdit(long project, long episode, Object edit) {
        var manifest = json.read(json.write(edit), JsonNode.class);
        if (!manifest.path("spans").isArray() || manifest.path("spans").isEmpty()) {
            throw HonestDeliveryHardGate.missing();
        }
        return createSnapshot(project, episode, null, manifest);
    }

    private Ticket createSnapshot(long project, long episode, Long run, JsonNode manifest) {
        charges.lockForRelease(project);
        project(project, episode);
        var prior = latest(project, episode);
        var row = capture(project, episode, run, prior == null ? 1 : prior.getSnapshotVersion() + 1,
                manifest, AuditMode.RECORD);
        if (prior != null && !"INVALIDATED".equals(prior.getStatus())) {
            transition(prior, "SUPERSEDED", "NEW_VERSION");
        }
        snapshots.insert(row);
        approvals.request(row);
        return ticket(row);
    }

    void lockSignoff(long project, long id) {
        charges.lockProjectFunds(project);
        var snapshot = snapshots.selectById(id);
        if (snapshot == null || snapshot.getProjectId() != project) {
            throw SupervisionException.notFound("交付快照不存在");
        }
        project(project, snapshot.getEpisodeId());
        if (snapshot.getProductionRunId() != null) {
            runs.selectByIdForUpdate(snapshot.getProductionRunId());
        }
        snapshots.selectOne(Wrappers.<DeliverySnapshot>query().eq("project_id", project)
                .eq("id", id).last("FOR UPDATE"));
    }

    void validateApproval(DeliverySnapshot row) {
        verified(row.getProjectId(), row.getEpisodeId(), ticket(row), row.getManifestDigest(), false);
    }

    public DeliveryEvidenceV1.Export exportEvidenceV1(long project, long episode, Ticket expected, MachineSigning signing) {
        return exporter.export(project, signing, () -> committedEvidence(project, episode, expected));
    }

    DeliveryEvidenceV1 committedEvidence(long project, long episode, Ticket expected) {
        if (expected == null) {
            throw SupervisionException.invalid("请提供已签署的快照编号与摘要");
        }
        var source = inspect(project, episode, expected.deliverySnapshotId());
        var row = verified(project, episode, expected, source.getManifestDigest(), true, AuditMode.READ_ONLY);
        return new DeliveryEvidenceV1("project:" + project + ":episode:" + episode + ":snapshot:" + row.getId(),
                row.getSnapshotVersion().toString(), row.getSnapshotDigest());
    }

    private DeliverySnapshot verified(long project, long episode, Ticket expected, String manifestDigest, boolean signed) {
        return verified(project, episode, expected, manifestDigest, signed, AuditMode.RECORD);
    }

    private DeliverySnapshot verified(long project, long episode, Ticket expected, String manifestDigest,
                                      boolean signed, AuditMode mode) {
        project(project, episode);
        var row = latest(project, episode);
        if (row == null || !Set.of("FROZEN", "DELIVERED").contains(row.getStatus())
                || expected != null && !expected.equals(ticket(row)) || !Objects.equals(row.getManifestDigest(), manifestDigest)) {
            throw new Stale();
        }
        try {
            var manifest = json.read(row.getShotTargetsJson(), JsonNode.class).required("manifest");
            var current = capture(project, episode, row.getProductionRunId(), row.getSnapshotVersion(), manifest, mode);
            if (!row.getSnapshotDigest().equals(digest(row)) || !row.getSnapshotDigest().equals(current.getSnapshotDigest())) {
                throw new Stale();
            }
        } catch (SupervisionException stale) {
            if (mode == AuditMode.RECORD) {
                transition(row, "INVALIDATED", "INPUT_OR_EPOCH_CHANGED");
            }
            if ("BLOCKED_MISSING_MEDIA".equals(stale.getErrorCode())) {
                throw stale;
            }
            if (stale instanceof HealthReviewBoundary.ReviewRequired) {
                throw new ReviewInvalidated();
            }
            throw new Stale();
        }
        if (signed) {
            var director = signatures.selectOne(Wrappers.<DeliverySignoff>query().eq("delivery_snapshot_id", row.getId())
                    .eq("snapshot_digest", row.getSnapshotDigest()).eq("role_code", "SHOWRUNNER"));
            if (director == null) {
                throw new SupervisionException(409, "SIGN_OFF_INVALIDATED", "请先完成交付签署", Map.of());
            }
            if (row.getComplianceRulePackSha() != null) {
                gate.require(row, director.getActorId());
            }
        }
        return row;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = Stale.class)
    public Ticket sign(long project, long episode, Ticket expected, String manifest, long actor) {
        charges.lockForRelease(project);
        SupervisionApproval.requireManager(PrincipalScope.current() == null);
        if (expected == null || expected.deliverySnapshotId() <= 0 || expected.snapshotDigest() == null
                || !expected.snapshotDigest().matches("[0-9a-f]{64}")) {
            throw SupervisionException.invalid("请提供有效的送审快照编号与摘要");
        }
        var row = verified(project, episode, expected, manifest, false);
        health.requireApproval(project, actor);
        // 项目预算与分集锁串行化同一角色重试，保留首位签署人。
        if (signatures.exists(Wrappers.<DeliverySignoff>query().eq("delivery_snapshot_id", row.getId())
                .eq("snapshot_digest", row.getSnapshotDigest()).eq("role_code", "SHOWRUNNER"))) {
            return ticket(row);
        }
        var signature = new DeliverySignoff();
        signature.setDeliverySnapshotId(row.getId());
        signature.setSnapshotDigest(row.getSnapshotDigest());
        signature.setActorId(actor);
        signature.setRoleCode("SHOWRUNNER");
        signatures.insert(signature);
        approvals.close(row, "DELIVERY_SNAPSHOT", "SIGNED", actor);
        return ticket(row);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = Stale.class)
    public Ticket require(long project, long episode, Ticket expected, String manifest) {
        charges.lockForRelease(project);
        return ticket(verified(project, episode, expected, manifest, true));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = {Stale.class, HonestDeliveryHardGate.Rejected.class})
    public boolean publish(long project, long episode, Ticket expected, String manifest, String mediaId) {
        charges.lockForRelease(project);
        if (expected == null || manifest != null) {
            throw HonestDeliveryHardGate.blocked();
        }
        var row = assertDelivery(project, episode, expected, manifest, mediaId);
        transition(row, "DELIVERED", null);
        return true;
    }

    private DeliverySnapshot assertDelivery(long project, long episode, Ticket expected, String manifest, String mediaId) {
        try {
            var row = verified(project, episode, expected, manifest, true);
            hardGate.output(row, mediaId);
            if (row.getComplianceRulePackSha() != null) {
                checkOutput(ticket(row), media.lock(mediaId).getContentHash());
            }
            return row;
        } catch (SupervisionException ex) {
            if (ex instanceof ReviewInvalidated || "BLOCKED_MISSING_MEDIA".equals(ex.getErrorCode())) {
                throw ex;
            }
            throw HonestDeliveryHardGate.blocked();
        }
    }

    /** 普通合成和导出只能登记已有签署的产物，不能改变交付状态。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean validateArtifact(long project, long episode, Ticket expected, String manifest, String mediaId) {
        charges.lockForRelease(project);
        if (expected == null) {
            throw new Stale();
        }
        try {
            var row = verified(project, episode, expected, manifest, true);
            if (row.getComplianceRulePackSha() != null) {
                var file = media.lock(MediaReference.managed(mediaId) ? MediaReference.id(mediaId) : mediaId);
                if (file == null || !Objects.equals(file.getProjectId(), project) || !"READY".equals(file.getState())
                        || manifest == null && !"VIDEO".equals(file.getMediaKind())
                        || "VIDEO".equals(file.getMediaKind()) && !outputs.exists(Wrappers.<ComplianceOutput>query()
                        .eq("delivery_snapshot_id", row.getId()).eq("snapshot_digest", row.getSnapshotDigest())
                        .eq("content_hash", file.getContentHash()))) {
                    throw new Stale();
                }
            }
            return true;
        } catch (SupervisionException stale) {
            var old = snapshots.selectById(expected.deliverySnapshotId());
            if (old == null || old.getProjectId() != project || !expected.equals(ticket(old))) {
                throw stale;
            }
            quarantine(old, expected, mediaId);
            return false;
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    void quarantine(Ticket ticket, String reason) {
        charges.lockDispatch();
        var row = snapshots.selectById(ticket.deliverySnapshotId());
        if (!ticket.equals(ticket(row))) {
            throw new Stale();
        }
        quarantine(row, ticket, reason);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = Stale.class)
    void recordOutput(Ticket expected, String hash, JsonNode metadata) {
        charges.lockDispatch();
        var row = snapshots.selectById(expected.deliverySnapshotId());
        if (!ticket(row).equals(expected) || !Set.of("FROZEN", "DELIVERED").contains(row.getStatus())) {
            quarantine(row, expected, hash);
            throw new Stale();
        }
        if (!outputs.exists(Wrappers.<ComplianceOutput>query().eq("delivery_snapshot_id", row.getId())
                .eq("content_hash", hash))) {
            var output = new ComplianceOutput();
            output.setContentHash(hash);
            output.setSnapshotDigest(row.getSnapshotDigest());
            output.setDeliverySnapshotId(row.getId());
            output.setMetadataJson(metadata == null ? null : json.write(metadata));
            outputs.insert(output);
        }
    }

    void checkOutput(Ticket ticket, String hash) {
        if (!outputs.exists(Wrappers.<ComplianceOutput>query().eq("delivery_snapshot_id", ticket.deliverySnapshotId())
                .eq("snapshot_digest", ticket.snapshotDigest()).eq("content_hash", hash))) {
            throw new Stale();
        }
    }

    private void quarantine(DeliverySnapshot old, Ticket expected, String mediaId) {
        var orphan = new OrphanArtifact();
        orphan.setDeliverySnapshotId(old.getId());
        orphan.setRunId(old.getProductionRunId() == null ? 0 : old.getProductionRunId());
        orphan.setRunEpoch(old.getRunEpoch() == null ? 0 : old.getRunEpoch());
        orphan.setSubmissionKey("delivery:" + old.getId() + ":" + json.hash(mediaId));
        // 本地交付不发生付费预占，零值只在带交付快照的隔离行中表示无账目。
        orphan.setReservationId(0L);
        orphan.setMediaJson(json.write(Map.of("media", mediaId, "snapshot", expected)));
        orphan.setCreatedAt(LocalDateTime.now());
        if (!orphans.exists(Wrappers.<OrphanArtifact>query().eq("submission_key", orphan.getSubmissionKey()))) {
            orphans.insert(orphan);
        }
    }
}
