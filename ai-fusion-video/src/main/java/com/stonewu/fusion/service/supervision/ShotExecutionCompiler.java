package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.entity.supervision.phase2a.VoiceCastBindingEntity;
import com.stonewu.fusion.entity.supervision.phase4a.*;
import com.stonewu.fusion.entity.supervision.phase3a.PerformanceDialogueTrackEntity;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.mapper.supervision.phase2a.VoiceCastBindingMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.PerformanceDialogueTrackMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.*;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.audio.AudioTaskData;
import com.stonewu.fusion.service.media.MediaReference;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
@RequiredArgsConstructor
public class ShotExecutionCompiler {
    private final ShotReferencePackMapper packs;
    private final VisualAnchorMatrixMapper anchors;
    private final VoiceCastBindingMapper casts;
    private final PerformanceDialogueTrackMapper tracks;
    private final VocalActingScoreMapper scores;
    private final MediaResourceMapper resources;
    private final StoryboardItemMapper shots;
    private final PhysicalTabooMapper taboos;
    private final ShotExecutionCompileMapper records;
    private final CritiqueRulePromotionService rules;
    private final CanvasJson json;

    public record Constraint(String code, String label) {
    }

    public record Compilation(long project, long shot, List<String> images, List<VoiceCastBindingEntity> voices,
                              List<Constraint> constraints, String refPackDigest, String voiceBindingDigest,
                              String tabooConstraintDigest, String compiledDigest) {
        public String negative() {
            return constraints.isEmpty() ? "" : "\n【强制禁止画面】\n" + String.join("\n", constraints.stream()
                    .map(c -> c.code() + " " + c.label()).toList());
        }
    }

    public enum Transport {
        NATIVE_AND_TEXT, STRUCTURED_TEXT, UNSUPPORTED
    }

    public static Transport requireTransport(String protocol) {
        var transport = switch (protocol) {
            case "agnes" -> Transport.NATIVE_AND_TEXT;
            case "openai", "newapi", "agnes_25", "kling", "jimeng", "sora", "gemini", "vertex_ai", "volcengine", "dashscope", "dashscope_wan3",
                    "minimax_h3", "youkou", "apixo", "infistar_video", "metaso_video", "google_flow" -> Transport.STRUCTURED_TEXT;
            case null, default -> Transport.UNSUPPORTED;
        };
        if (transport == Transport.UNSUPPORTED) {
            throw new SupervisionException(409, "MANDATORY_CONSTRAINT_UNSUPPORTED",
                    "当前渠道无法承载强制禁忌，请更换模型", Map.of());
        }
        return transport;
    }

    private String content(long project, String id, String kind) {
        var row = resources.selectById(id);
        if (row == null || !Objects.equals(row.getProjectId(), project) || !"READY".equals(row.getState())
                || !kind.equalsIgnoreCase(row.getMediaKind()) || row.getContentHash() == null) {
            throw SupervisionException.invalid("参考素材未就绪，请重新核对");
        }
        return row.getContentHash();
    }

    public Compilation compile(long project, long shot, boolean formal) {
        var pack = packs.selectOne(Wrappers.<ShotReferencePackEntity>query().eq("project_id", project).eq("shot_id", shot));
        var images = new LinkedHashMap<String, String>();
        if (pack != null && Integer.valueOf(1).equals(pack.getReadinessPassed())) {
            var slots = json.read(pack.getSelectedSlotBindingsJson(), JsonNode.class);
            if (!slots.isArray() || slots.isEmpty()) {
                throw SupervisionException.invalid("参考包缺少核定槽位");
            }
            for (var slot : slots) {
                String kind = slot.required("targetKind").asText();
                var a = anchors.selectOne(Wrappers.<VisualAnchorMatrixEntity>query().eq("project_id", project).eq("target_kind", kind)
                        .eq("target_id", slot.required("targetId").asLong()));
                if (a == null || !Integer.valueOf(1).equals(a.getGatePassed())) {
                    throw SupervisionException.invalid("请重新审定参考图");
                }
                String expected = switch (slot.path("slotKind").asText(kind)) {
                    case "FRONT" -> a.getFrontMediaId();
                    case "SIDE_3Q" -> a.getSide3qMediaId();
                    case "BACK" -> a.getBackMediaId();
                    case "EXPRESSION_GRID" -> a.getExpressionGridMediaId();
                    case "PROP", "PROP_DETAIL" -> a.getPropDetailMediaId();
                    default -> null;
                };
                if (expected == null || !expected.equals(slot.path("mediaId").asText())) {
                    throw SupervisionException.invalid("参考包与锚点不一致，请重新装配");
                }
                images.put(expected, content(project, expected, "IMAGE"));
            }
        } else if (formal) {
            throw SupervisionException.invalid("请先审定镜头参考包");
        }
        var speakers = new TreeSet<Long>();
        var track = tracks.selectOne(Wrappers.<PerformanceDialogueTrackEntity>query().eq("project_id", project).eq("shot_id", shot));
        if (track != null && track.getCharacterAssetId() != null) {
            speakers.add(track.getCharacterAssetId());
        }
        for (var line : scores.selectList(Wrappers.<VocalActingScoreEntity>query().eq("project_id", project).eq("shot_id", shot))) {
            if (line.getSpeakerCharacterId() != null) {
                speakers.add(line.getSpeakerCharacterId());
            }
        }
        var voices = casts.selectList(Wrappers.<VoiceCastBindingEntity>query().eq("project_id", project)
                .orderByAsc("character_asset_id")).stream()
                .filter(v -> speakers.isEmpty() || speakers.contains(v.getCharacterAssetId())).toList();
        var samples = new TreeMap<String, String>();
        for (var voice : voices) {
            if (voice.getSampleMediaId() != null) {
                samples.put(voice.getSampleMediaId(), content(project, voice.getSampleMediaId(), "AUDIO"));
            }
        }
        var constraints = new ArrayList<Constraint>();
        for (var item : taboos.selectList(Wrappers.<PhysicalTaboo>query().eq("project_id", project)
                .and(q -> q.isNull("shot_id").or().eq("shot_id", shot)).orderByAsc("id"))) {
            constraints.add(new Constraint(item.getCode(), item.getLabel()));
        }
        for (String rule : rules.constraints(project, shot)) {
            constraints.add(new Constraint("RULE_" + json.hash(rule).substring(0, 16), rule));
        }
        String ref = json.hash(Arrays.asList(pack, images));
        String voice = json.hash(List.of(voices, samples));
        String taboo = json.hash(constraints);
        return new Compilation(project, shot, List.copyOf(images.keySet()), voices, List.copyOf(constraints),
                ref, voice, taboo, json.hash(List.of(project, shot, ref, voice, taboo)));
    }

    public String family(long shot) {
        StoryboardItem item = shots.selectById(shot);
        if (item.getCharacterIds() != null && !item.getCharacterIds().isBlank()) {
            var ids = json.read(item.getCharacterIds(), JsonNode.class);
            if (!ids.isEmpty()) {
                return json.hash(List.of("character", ids.get(0)));
            }
        }
        return item.getStoryboardSceneId() == null ? json.hash(List.of("shot", shot))
                : json.hash(List.of("scene", item.getStoryboardSceneId()));
    }

    public void record(Compilation c, String purpose, Object request) {
        var row = new ShotExecutionCompile();
        row.setProjectId(c.project());
        row.setShotId(c.shot());
        row.setPurpose(purpose);
        String requestDigest = json.hash(request);
        row.setCompiledDigest(json.hash(List.of(c.compiledDigest(), purpose, requestDigest)));
        row.setRefPackDigest(c.refPackDigest());
        row.setVoiceBindingDigest(c.voiceBindingDigest());
        row.setTabooConstraintDigest(c.tabooConstraintDigest());
        row.setEffectiveConstraintsJson(json.write(json.object(c).put("requestDigest", requestDigest)));
        records.insert(row);
    }

    public String references(String original, List<Compilation> compiled) {
        var images = new LinkedHashSet<String>();
        if (original != null && !original.isBlank()) {
            json.read(original, JsonNode.class).forEach(v -> images.add(v.asText()));
        }
        compiled.forEach(c -> c.images().forEach(id -> images.add(MediaReference.of(id))));
        return images.isEmpty() ? original : json.write(images);
    }

    public AudioTaskData.Input voice(Compilation c, String text, String requested) {
        if (c.voices().isEmpty()) {
            return new AudioTaskData.Input(text, List.of(), requested, null, null, null, c.compiledDigest());
        }
        if (c.voices().size() != 1) {
            throw SupervisionException.invalid("请为镜头指定唯一对白角色");
        }
        var v = c.voices().getFirst();
        return new AudioTaskData.Input(text, List.of(), v.getVoiceCode(), v.getSpeechRate(), v.getDefaultEmotion(),
                v.getSampleMediaId(), c.compiledDigest());
    }
}
