package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.service.canvas.CanvasJson;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

@Service
@RequiredArgsConstructor
public class ComplianceLexicon implements L1ComplianceCheck {
    private static final Pattern SEPARATORS = Pattern.compile("[\\s\\u200B-\\u200D\\uFEFF]+", Pattern.UNICODE_CHARACTER_CLASS);
    private final ComplianceRulePackMapper packs;
    private final CommercialProfileMapper profiles;
    private final ComplianceAudit audit;
    private final CanvasJson json;

    public enum Condition {
        ALWAYS, COMMERCIAL_AD, PURCHASE_LINK, AD_OR_LINK
    }

    public enum Type {
        EXACT, REGEX, DOSAGE, COMPARISON, EFFICACY
    }

    public record Rule(String code, Type type, String pattern, Condition when) {
        Pattern compile() {
            if (code == null || !code.matches("[A-Za-z0-9_-]{1,96}") || type == null || when == null
                    || pattern == null || pattern.isBlank() || pattern.length() > 512) {
                throw SupervisionException.invalid("请核对规则编号、类型、条件和匹配内容");
            }
            try {
                return Pattern.compile(pattern, type == Type.EXACT ? Pattern.LITERAL : 0);
            } catch (PatternSyntaxException error) {
                throw SupervisionException.invalid("规则表达式无效");
            }
        }
    }

    public CommercialProfile profile(long project) {
        return profiles.selectOne(Wrappers.<CommercialProfile>query().eq("project_id", project));
    }

    public ComplianceRulePack active(long project) {
        var profile = profile(project);
        if (profile == null) {
            return null;
        }
        var pack = packs.selectOne(Wrappers.<ComplianceRulePack>query()
                .eq(!profile.getPlatformPack(), "project_id", project).isNull(profile.getPlatformPack(), "project_id")
                .eq("domain_code", profile.getDomainCode()).eq("pack_code", profile.getPackCode()).eq("status", "ACTIVE"));
        if (pack == null || pack.getEffectiveDate().isAfter(LocalDate.now())) {
            throw blocked("COMPLIANCE_RULE_PACK_REQUIRED");
        }
        return pack;
    }

    public static SupervisionException blocked(String code) {
        return new SupervisionException(409, code, "请核对合规审查记录与发布内容", Map.of());
    }

    @Override
    public List<String> violations(long project, String dialogue) {
        return scan(project, active(project), "L1", "PROJECT", project, Collections.singletonList(dialogue));
    }

    public void require(long project, String point, String kind, long id, Object value) {
        var pack = active(project);
        if (pack != null && !scan(project, pack, point, kind, id, text(value)).isEmpty()) {
            throw blocked("COMPLIANCE_LEXICON_BLOCKED");
        }
    }

    public List<String> text(Object input) {
        var lines = new ArrayList<String>();
        collect(json.read(json.write(input), JsonNode.class), lines);
        return lines;
    }

    private void collect(JsonNode node, List<String> lines) {
        if (node.isTextual()) {
            lines.add(node.textValue());
        } else {
            node.forEach(value -> collect(value, lines));
        }
    }

    public List<String> copy(DeliverySnapshot row) {
        var body = json.read(row.getShotTargetsJson(), JsonNode.class);
        var lines = text(body.required("episode"));
        for (var target : body.required("targets")) {
            var shot = target.required("shot");
            for (var key : List.of("content", "dialogue", "subtitle", "narration")) {
                if (shot.hasNonNull(key)) {
                    lines.add(shot.get(key).asText());
                }
            }
        }
        for (var cut : body.required("timeline")) {
            if (cut.path(5).isTextual()) {
                lines.addAll(text(json.read(cut.get(5).asText(), JsonNode.class)));
            }
        }
        var dialogue = json.read(row.getDialogueVerbatimJson(), JsonNode.class);
        lines.addAll(text(dialogue.required("verbatim")));
        for (var key : List.of("dialogueText", "transcript", "transcription", "recognizedText", "recognizedSubtitle", "ocr", "ocrText", "text")) {
            lines.addAll(dialogue.findValuesAsText(key));
            lines.addAll(body.required("manifest").findValuesAsText(key));
            lines.addAll(body.path("evidence").findValuesAsText(key));
        }
        return lines;
    }

    enum AuditMode {
        RECORD, READ_ONLY
    }

    public List<String> scan(long project, ComplianceRulePack pack, String point, String kind, long id, List<String> lines) {
        return scan(project, pack, point, kind, id, lines, AuditMode.RECORD);
    }

    List<String> scan(long project, ComplianceRulePack pack, String point, String kind, long id,
                      List<String> lines, AuditMode mode) {
        if (pack == null) {
            return List.of();
        }
        var rules = json.read(pack.getRulesJson(), new TypeReference<List<Rule>>() {
        });
        boolean link = json.read(pack.getPageContextJson(), JsonNode.class).path("purchaseLink").asBoolean();
        var enabled = new LinkedHashMap<String, Pattern>();
        for (var rule : rules) {
            boolean applies = switch (rule.when()) {
                case ALWAYS -> true;
                case PURCHASE_LINK -> link;
                case COMMERCIAL_AD -> pack.getCommercialAd();
                case AD_OR_LINK -> link || pack.getCommercialAd();
            };
            if (applies) {
                enabled.put(rule.code(), rule.compile());
            }
        }
        var entries = new ArrayList<ComplianceAuditLog>();
        var hits = new LinkedHashSet<String>();
        int index = 0;
        for (var raw : lines) {
            if (raw == null) {
                continue;
            }
            // 先按完整输入单元匹配，跨行命中仍保存未删改的原文。逐句记录保留原始语境。
            String compact = SEPARATORS.matcher(raw).replaceAll("");
            if (!compact.equals(raw) && !compact.isEmpty()) {
                for (var rule : enabled.entrySet()) {
                    var matcher = rule.getValue().matcher(compact);
                    if (matcher.find()) {
                        entries.add(entry(project, pack, point, kind, id, index, raw, rule.getKey(), matcher.group()));
                        hits.add(rule.getKey());
                    }
                }
            }
            for (var line : raw.split("(?<=[。！？!?\\n])")) {
                if (line.isBlank()) {
                    continue;
                }
                int before = entries.size();
                for (var rule : enabled.entrySet()) {
                    var matcher = rule.getValue().matcher(line);
                    while (matcher.find()) {
                        entries.add(entry(project, pack, point, kind, id, index, line, rule.getKey(), matcher.group()));
                        hits.add(rule.getKey());
                    }
                }
                if (before == entries.size()) {
                    entries.add(entry(project, pack, point, kind, id, index, line, null, null));
                }
                if (entries.size() >= 500) {
                    if (mode == AuditMode.RECORD) {
                        audit.append(entries);
                    }
                    entries.clear();
                }
                index++;
            }
        }
        if (mode == AuditMode.RECORD && !entries.isEmpty()) {
            audit.append(entries);
        }
        return List.copyOf(hits);
    }

    public void policy(long project, long episode, ComplianceRulePack pack, String code, boolean passed) {
        audit.append(List.of(entry(project, pack, "NOTICE", "EPISODE", episode, 0, code,
                passed ? null : code, passed ? null : "MISSING")));
    }

    private ComplianceAuditLog entry(long project, ComplianceRulePack pack, String point, String kind, long id,
                                     int index, String line, String code, String term) {
        var row = new ComplianceAuditLog();
        row.setProjectId(project);
        row.setPackCode(pack.getPackCode());
        row.setRuleGitCommitSha(pack.getRuleGitCommitSha());
        row.setPackVersion(pack.getVersion());
        row.setCheckpoint(point);
        row.setTargetKind(kind);
        row.setTargetId(id);
        row.setLineIdx(index);
        row.setVerbatimText(line);
        row.setMatchedRuleCode(code);
        row.setMatchedTerm(term);
        row.setBlocked(code != null);
        return row;
    }
}
