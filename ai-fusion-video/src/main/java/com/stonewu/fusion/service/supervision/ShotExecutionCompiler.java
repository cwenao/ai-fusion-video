package com.stonewu.fusion.service.supervision;

import cn.hutool.json.JSONUtil;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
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
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import org.springframework.transaction.annotation.Transactional;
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
    private final AssetItemMapper assetItems;
    private final PhysicalTabooMapper taboos;
    private final ShotExecutionCompileMapper records;
    private final CritiqueRulePromotionService rules;
    private final CanvasJson json;
    private final CritiqueObservations observations;
    private final ChargeLedgerService charges;

    public record Constraint(String code, String label, Long ruleId, List<Long> characters) {
        public Constraint(String code, String label) {
            this(code, label, null, List.of());
        }
    }

    public List<Constraint> directives(long project, long shot) {
        return rules.effective(project, shot).stream().map(rule -> new Constraint("RULE_" + rule.getId(),
                CritiqueRuleResolver.instruction(rule), rule.getId(),
                List.copyOf(assetIds(rule.getCharacterIdsJson())))).toList();
    }

    public record AssetPlan(List<CritiqueRulePromotionService.AssetScope> scopes, String digest) {
        public String apply(String prompt) {
            if (scopes.isEmpty()) {
                return prompt;
            }
            if (prompt == null || prompt.isBlank()) {
                throw SupervisionException.invalid("请填写资产提示词");
            }
            return prompt + "\n【导演约束】\n" + String.join("\n", scopes.stream()
                    .map(s -> CritiqueRuleResolver.instruction(s.rule())).distinct().toList());
        }
    }

    public AssetPlan asset(long project, long item) {
        var scopes = rules.forAsset(project, item);
        return new AssetPlan(scopes, json.hash(List.of(project, item, scopes)));
    }

    public void recordAsset(AssetPlan plan, long item) {
        observations.asset(plan, item);
    }

    @Transactional
    public void review(long project, long shot, String expectedDigest, String purpose, Map<String, Object> metrics) {
        charges.lockDispatch();
        var current = compile(project, shot, false);
        if (!current.compiledDigest().equals(expectedDigest)) {
            throw ApprovalDependencyDigestService.stale();
        }
        observations.record(current, purpose, expectedDigest, metrics);
    }

    public record Compilation(long project, long shot, List<String> images, List<VoiceCastBindingEntity> voices,
                              List<Constraint> constraints, String refPackDigest, String voiceBindingDigest,
                              String tabooConstraintDigest, String compiledDigest, boolean physicalTabooRegistered) {
        public String apply(String prompt) {
            if (constraints.isEmpty()) {
                return prompt;
            }
            if (prompt == null || prompt.isBlank()) {
                throw SupervisionException.invalid("请填写生成提示词");
            }
            var rules = instructions().stream().distinct().filter(rule -> !prompt.contains(rule)).toList();
            return prompt + (rules.isEmpty() ? "" : "\n【导演约束】\n" + String.join("\n", rules)) + negative();
        }

        public List<String> instructions() {
            return constraints.stream().filter(c -> c.ruleId() != null).map(Constraint::label).toList();
        }

        public String negative() {
            var physical = constraints.stream().filter(c -> c.ruleId() == null).toList();
            return physical.isEmpty() ? "" : "\n【强制禁止画面】\n" + String.join("\n", physical.stream()
                    .map(c -> c.code() + " " + c.label()).toList());
        }
    }

    public enum Transport {
        NATIVE_AND_TEXT, STRUCTURED_TEXT, UNSUPPORTED
    }

    static Transport transport(String protocol) {
        return switch (protocol) {
            case "agnes", "dashscope", "dashscope_wan3", "newapi", "sora", "kling", "jimeng" -> Transport.NATIVE_AND_TEXT;
            case "openai", "agnes_25", "gemini", "vertex_ai", "volcengine",
                    "minimax_h3", "youkou", "apixo", "infistar_video", "metaso_video", "google_flow" -> Transport.STRUCTURED_TEXT;
            case null, default -> Transport.UNSUPPORTED;
        };
    }

    public static Transport requireTransport(String protocol) {
        var transport = transport(protocol);
        if (transport == Transport.UNSUPPORTED) {
            throw new SupervisionException(409, "MANDATORY_CONSTRAINT_UNSUPPORTED",
                    "当前渠道无法承载强制禁忌，请更换模型", Map.of());
        }
        return transport;
    }

    public static Transport requireImageTransport(String protocol) {
        return switch (protocol) {
            case "dashscope" -> Transport.NATIVE_AND_TEXT;
            case "openai", "agnes", "gemini", "vertex_ai", "volcengine", "google_flow", "minimax_h3_image",
                    "apixo", "youkou" -> Transport.STRUCTURED_TEXT;
            case null, default -> throw new SupervisionException(409, "MANDATORY_CONSTRAINT_UNSUPPORTED",
                    "当前图片渠道无法承载强制禁忌，请更换模型", Map.of());
        };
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
        if (speakers.isEmpty()) {
            var item = shots.selectById(shot);
            for (long character : assetIds(item.getCharacterIds())) {
                var part = assetItems.selectById(character);
                if (part == null) {
                    throw SupervisionException.invalid("出场角色已变化，请重新绑定");
                }
                speakers.add(part.getAssetId());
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
        boolean physicalTabooRegistered = !constraints.isEmpty();
        constraints.addAll(directives(project, shot));
        String ref = json.hash(Arrays.asList(pack, images));
        String voice = json.hash(List.of(voices, samples));
        String taboo = json.hash(constraints);
        return new Compilation(project, shot, List.copyOf(images.keySet()), voices, List.copyOf(constraints),
                ref, voice, taboo, json.hash(List.of(project, shot, ref, voice, taboo)), physicalTabooRegistered);
    }

    static SortedSet<Long> assetIds(String raw) {
        var values = new TreeSet<Long>();
        if (raw != null && !raw.isBlank()) {
            for (var id : JSONUtil.parseArray(raw)) {
                values.add(Long.parseLong(id.toString()));
            }
        }
        return values;
    }

    public String family(long shot) {
        StoryboardItem item = shots.selectById(shot);
        var characters = assetIds(item.getCharacterIds());
        if (!characters.isEmpty()) {
            return json.hash(List.of("character", characters));
        }
        var props = assetIds(item.getPropIds());
        if (!props.isEmpty()) {
            return json.hash(List.of("prop", props));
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
        observations.record(c, purpose, row.getCompiledDigest(), Map.of());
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
            return new AudioTaskData.Input(text, List.of(), requested, null, null, null, c.compiledDigest(), c.instructions());
        }
        var selected = c.voices();
        if (selected.size() > 1) {
            selected = selected.stream().filter(voice -> voice.getVoiceCode().equals(requested)).toList();
        }
        if (selected.size() != 1) {
            throw SupervisionException.invalid("请为镜头指定唯一对白角色");
        }
        var v = selected.getFirst();
        return new AudioTaskData.Input(text, List.of(), v.getVoiceCode(), v.getSpeechRate(), v.getDefaultEmotion(),
                v.getSampleMediaId(), c.compiledDigest(), c.instructions());
    }
}
