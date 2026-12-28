package com.stonewu.fusion.service.supervision.phase4b;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2a.*;
import com.stonewu.fusion.entity.supervision.phase3a.*;
import com.stonewu.fusion.entity.supervision.phase4a.*;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.*;
import com.stonewu.fusion.mapper.supervision.phase3a.*;
import com.stonewu.fusion.mapper.supervision.phase4a.*;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.function.ToDoubleBiFunction;

@Component
@RequiredArgsConstructor
class CharacterDrift {
    private final AssetItemMapper items;
    private final Phase2bOwnershipValidator targets;
    private final NarrativeBeatNodeMapper beats;
    private final ShotReferencePackMapper packs;
    private final Phase4bOwnershipHelper ownership;
    private final PerformanceDialogueTrackMapper tracks;
    private final VoiceCastBindingMapper cast;
    private final VoiceDialogueAudioMapper voices;
    private final VocalActingScoreMapper lines;
    private final BibleCharacterVariantMapper variants;
    private final BibleSceneRigMapper rigs;
    private final VisualAnchorMatrixMapper anchors;
    private final EpistemicFactStateMapper facts;
    private final VlmCriticReportMapper reports;
    private final CanvasJson json;

    record Audit(long episodeId, long characterId, List<Long> shotIds, Double identityDrift, Double paletteDrift,
                 Double voiceConsistency, Double propConsistency, Set<String> risks, double composite) {
    }

    private static final class Evidence {
        final List<Long> shots = new ArrayList<>();
        final Set<String> risks = new TreeSet<>();
        final DoubleSummaryStatistics identity = new DoubleSummaryStatistics();
        final DoubleSummaryStatistics palette = new DoubleSummaryStatistics();
        final DoubleSummaryStatistics voice = new DoubleSummaryStatistics();
        final DoubleSummaryStatistics prop = new DoubleSummaryStatistics();

        private static Double mean(DoubleSummaryStatistics values) {
            return values.getCount() == 0 ? null : values.getAverage();
        }

        Audit result(long episode, long character) {
            double score = 0.45 * palette.getAverage() + 0.35 * identity.getAverage()
                    + (risks.contains("EPISTEMIC_LEAK") ? 0.20 : 0);
            return new Audit(episode, character, shots, mean(identity), mean(palette), mean(voice), mean(prop), risks, score);
        }
    }

    List<Audit> inspect(long project, int number, Long episode, Long character, ToDoubleBiFunction<String, String> compare) {
        var matching = ownership.listProjectEpisodes(project).stream().filter(e -> e.getEpisodeNumber() == number
                && (episode == null || episode.equals(e.getId()))).toList();
        if (matching.size() > 1 || episode != null && matching.isEmpty()) {
            throw SupervisionException.invalid("请核对项目内的分集编号和集数");
        }
        if (character != null) {
            targets.validateExistingTargetOwnership(project, TargetKinds.ASSET, character);
        }
        if (matching.isEmpty()) {
            return List.of();
        }
        long id = matching.getFirst().getId();
        var orders = new HashMap<Long, Integer>();
        for (var beat : beats.selectList(Wrappers.<NarrativeBeatNodeEntity>query().eq("project_id", project)
                .eq("episode_number", number).isNotNull("linked_shot_ids_json"))) {
            for (long shot : json.read(beat.getLinkedShotIdsJson(), Long[].class)) {
                orders.merge(shot, beat.getBeatOrder(), Math::min);
            }
        }
        var evidence = new TreeMap<Long, Evidence>();
        for (var shot : ownership.listProjectShots(project, List.of(id))) {
            collect(project, number, orders.get(shot.getId()), shot, character, evidence, compare);
        }
        if (character != null && !evidence.containsKey(character)) {
            throw SupervisionException.invalid("该角色未在本集出场");
        }
        return evidence.entrySet().stream().map(e -> e.getValue().result(id, e.getKey())).toList();
    }

    private Set<Long> assets(long project, String raw) {
        var result = new TreeSet<Long>();
        if (raw != null && !raw.isBlank()) {
            for (long id : json.read(raw, Long[].class)) {
                targets.validateExistingTargetOwnership(project, TargetKinds.ASSET_ITEM, id);
                result.add(items.selectById(id).getAssetId());
            }
        }
        return result;
    }

    private void collect(long project, int number, Integer order, StoryboardItem shot, Long filter,
                         Map<Long, Evidence> evidence,
                         ToDoubleBiFunction<String, String> compare) {
        long episode = shot.getStoryboardEpisodeId();
        var characters = assets(project, shot.getCharacterIds());
        var dialogue = new HashMap<Long, List<String>>();
        var audio = voices.selectList(Wrappers.<VoiceDialogueAudioEntity>query().eq("project_id", project)
                .eq("episode_id", episode).eq("shot_id", shot.getId()));
        for (var row : audio) {
            add(dialogue, row.getCharacterAssetId(), row.getDialogueText());
        }
        for (var track : tracks.selectList(Wrappers.<PerformanceDialogueTrackEntity>query()
                .eq("project_id", project).eq("shot_id", shot.getId()))) {
            add(dialogue, track.getCharacterAssetId(), track.getDialogueText());
        }
        for (var line : lines.selectList(Wrappers.<VocalActingScoreEntity>query().eq("project_id", project)
                .eq("episode_id", episode).eq("shot_id", shot.getId()))) {
            add(dialogue, line.getSpeakerCharacterId(), line.getDialogueText());
        }
        characters.addAll(dialogue.keySet());
        if (characters.isEmpty() || filter != null && !characters.contains(filter)) {
            return;
        }
        var residual = unassigned(shot.getDialogue(), dialogue);
        var props = assets(project, shot.getPropIds());
        var pack = packs.selectOne(Wrappers.<ShotReferencePackEntity>query()
                .eq("project_id", project).eq("shot_id", shot.getId()).eq("readiness_passed", 1));
        var selectedProps = new HashMap<Long, String>();
        if (pack != null) {
            for (var slot : json.read(pack.getSelectedSlotBindingsJson(), JsonNode.class)) {
                if ("PROP".equals(slot.path("targetKind").asText())) {
                    selectedProps.put(slot.required("targetId").asLong(), slot.required("mediaId").asText());
                }
            }
        }
        var source = Phase2aManagedMediaHelper.shotVideoReference(shot);
        String media = MediaReference.managed(source) ? MediaReference.id(source) : null;
        var report = reports.selectOne(Wrappers.<VlmCriticReportEntity>query().eq("project_id", project)
                .eq("target_kind", TargetKinds.SHOT).eq("target_id", shot.getId())
                .eq(media != null, "media_resource_id", media).orderByDesc("id").last("LIMIT 1"));
        var rig = rigs.selectOne(Wrappers.<BibleSceneRigEntity>query().eq("project_id", project)
                .eq("scene_id", shot.getStoryboardSceneId()).eq("episode_number", number));
        for (long character : characters) {
            if (filter != null && filter != character) {
                continue;
            }
            var e = evidence.computeIfAbsent(character, unused -> new Evidence());
            e.shots.add(shot.getId());
            if (report != null && report.getCharacterConsistencyScore() != null) {
                e.identity.accept(Phase4bSafeZoneAndRetentionHelper.clamp01(1 - report.getCharacterConsistencyScore() / 100.0));
            }
            var binding = cast.selectOne(Wrappers.<VoiceCastBindingEntity>query().eq("project_id", project)
                    .eq("character_asset_id", character));
            for (var row : audio) {
                if (binding != null && Objects.equals(character, row.getCharacterAssetId())) {
                    boolean matches = binding.getVoiceCode().equals(row.getVoiceCode());
                    e.voice.accept(matches ? 1 : 0);
                    if (!matches) {
                        e.risks.add("VOICE_DRIFT");
                    }
                }
            }
            var text = new ArrayList<>(dialogue.getOrDefault(character, List.of()));
            if (!dialogue.containsKey(character) || characters.size() == 1) {
                text.addAll(residual);
            }
            if (report != null && report.getViolatedDimensionsJson() != null && binding != null
                    && dialogue.containsKey(character)
                    && Arrays.asList(json.read(report.getViolatedDimensionsJson(), String[].class)).contains("timbre")) {
                e.voice.accept(0);
                e.risks.add("VOICE_DRIFT");
            }
            checkFacts(project, number, order, character, text, e);
            var variant = variant(project, number, character, rig);
            if (variant != null) {
                if (variant.getPropAssetIdsJson() != null) {
                    for (long prop : json.read(variant.getPropAssetIdsJson(), Long[].class)) {
                        boolean matched = props.contains(prop);
                        if (selectedProps.containsKey(prop)) {
                            var anchor = anchors.selectOne(Wrappers.<VisualAnchorMatrixEntity>query().eq("project_id", project)
                                    .eq("target_kind", "PROP").eq("target_id", prop).eq("gate_passed", 1));
                            matched &= anchor != null && selectedProps.get(prop).equals(anchor.getPropDetailMediaId());
                        }
                        e.prop.accept(matched ? 1 : 0);
                        if (!matched) {
                            e.risks.add("PROP_MISMATCH");
                        }
                    }
                }
                var matrix = anchors.selectOne(Wrappers.<VisualAnchorMatrixEntity>query().eq("project_id", project)
                        .eq("target_kind", "CHARACTER_VARIANT").eq("target_id", variant.getId()).eq("gate_passed", 1));
                String candidate = media == null && report != null ? report.getMediaResourceId() : media;
                if (matrix != null && matrix.getFrontMediaId() != null && candidate != null) {
                    e.palette.accept(compare.applyAsDouble(matrix.getFrontMediaId(), candidate));
                }
            }
        }
    }

    private BibleCharacterVariantEntity variant(long project, int number, long character, BibleSceneRigEntity rig) {
        var query = Wrappers.<BibleCharacterVariantEntity>query().eq("project_id", project)
                .eq("character_asset_id", character).eq("active", 1).le("from_episode", number)
                .and(q -> q.isNull("to_episode").or().ge("to_episode", number));
        if (rig != null && rig.getCharacterVariantMapJson() != null) {
            var code = json.read(rig.getCharacterVariantMapJson(), Map.class).get(String.valueOf(character));
            query.eq(code != null, "variant_code", code);
        }
        return variants.selectOne(query.orderByDesc("from_episode", "from_scene", "id").last("LIMIT 1"));
    }

    // 汇总台词可能重复分轨内容。按最长原句优先认领，同一句在音轨和表演谱出现多次也只扣除一次。
    static List<String> unassigned(String summary, Map<Long, List<String>> dialogue) {
        if (summary == null || summary.isBlank()) {
            return List.of();
        }
        var fragments = new ArrayList<>(List.of(summary));
        var claimed = dialogue.values().stream().flatMap(List::stream).map(String::strip).distinct()
                .sorted(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder())).toList();
        for (var line : claimed) {
            for (int i = 0; i < fragments.size(); i++) {
                var fragment = fragments.get(i);
                int at = fragment.indexOf(line);
                if (at >= 0) {
                    fragments.set(i, fragment.substring(0, at));
                    fragments.add(i + 1, fragment.substring(at + line.length()));
                    break;
                }
            }
        }
        return fragments.stream().filter(fragment -> !fragment.isBlank()).toList();
    }

    private void add(Map<Long, List<String>> dialogue, Long speaker, String line) {
        if (speaker != null && line != null && !line.isBlank()) {
            dialogue.computeIfAbsent(speaker, unused -> new ArrayList<>()).add(line);
        }
    }

    private void checkFacts(long project, int number, Integer order, long character, List<String> lines, Evidence evidence) {
        for (var state : facts.selectList(Wrappers.<EpistemicFactStateEntity>query().eq("project_id", project)
                .eq("character_asset_id", character))) {
            boolean locked = "UNKNOWN".equals(state.getKnowledgeMode()) || "KNOWS_TRUTH".equals(state.getKnowledgeMode())
                    && (state.getKnownFromEpisode() > number || state.getKnownFromEpisode() == number
                    && order != null && order < state.getKnownFromBeatOrder());
            if (!locked || state.getLeakKeywordsJson() == null) {
                continue;
            }
            for (String keyword : json.read(state.getLeakKeywordsJson(), String[].class)) {
                if (!keyword.isBlank() && lines.stream().anyMatch(line ->
                        line.toLowerCase(Locale.ROOT).contains(keyword.toLowerCase(Locale.ROOT)))) {
                    evidence.risks.add("EPISTEMIC_LEAK");
                }
            }
        }
    }
}
