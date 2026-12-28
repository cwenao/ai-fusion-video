package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.supervision.director.CritiqueRuleObservation;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.director.CritiqueRuleMapper;
import com.stonewu.fusion.mapper.supervision.director.CritiqueRuleObservationMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@RequiredArgsConstructor
public class CritiqueObservations {
    private final CritiqueRuleObservationMapper observations;
    private final CritiqueRuleMapper rules;
    private final StoryboardItemMapper shots;
    private final CanvasJson json;

    public record Stats(long compliantCount, long evaluatedCount, long unverifiedCount, Double complianceRate,
                        List<CritiqueRuleObservation> violations) {
    }

    @Transactional(readOnly = true)
    public Stats stats(long project, long rule, Long episode, Long character) {
        var row = rules.selectById(rule);
        if (row == null || row.getProjectId() != project) {
            throw SupervisionException.notFound("规则不存在");
        }
        var counts = observations.counts(project, rule, episode, character);
        var details = observations.selectList(Wrappers.<CritiqueRuleObservation>lambdaQuery()
                .eq(CritiqueRuleObservation::getProjectId, project).eq(CritiqueRuleObservation::getRuleId, rule)
                .eq(episode != null, CritiqueRuleObservation::getEpisodeId, episode)
                .eq(character != null, CritiqueRuleObservation::getCharacterId, character)
                .eq(CritiqueRuleObservation::getVerdict, "VIOLATED").orderByDesc(CritiqueRuleObservation::getId));
        return new Stats(counts.compliantCount(), counts.evaluatedCount(), counts.unverifiedCount(),
                counts.evaluatedCount() == 0 ? null : (double) counts.compliantCount() / counts.evaluatedCount(), details);
    }

    void asset(ShotExecutionCompiler.AssetPlan plan, long item) {
        for (var scope : plan.scopes()) {
            var rule = scope.rule();
            add(rule.getProjectId(), rule.getId(), scope.episode(), scope.shot(),
                    ShotExecutionCompiler.assetIds(rule.getCharacterIdsJson()).contains(item) ? item : null,
                    "ASSET", plan.digest(), "UNVERIFIED", null);
        }
    }

    @Transactional
    public void record(ShotExecutionCompiler.Compilation compiled, String kind, String digest, Map<String, Object> metrics) {
        var rules = compiled.constraints().stream().filter(c -> c.ruleId() != null).toList();
        if (rules.isEmpty()) {
            return;
        }
        var shot = shots.selectById(compiled.shot());
        var cast = ShotExecutionCompiler.assetIds(shot.getCharacterIds());
        var data = json.object(metrics);
        int windows = Math.max(1, data.path("windows").size());
        for (var rule : rules) {
            var failures = new ArrayList<JsonNode>();
            int pass = 0;
            for (var check : data.path("tabooChecks")) {
                if (rule.code().equals(check.path("code").asText()) && rule.label().equals(check.path("label").asText())) {
                    if ("FAIL".equals(check.path("verdict").asText())) {
                        failures.add(check);
                    } else if ("PASS".equals(check.path("verdict").asText())) {
                        pass++;
                    }
                }
            }
            String verdict = !failures.isEmpty() ? "VIOLATED" : pass == windows ? "COMPLIANT" : "UNVERIFIED";
            List<Long> characters = rule.characters().isEmpty() ? Collections.singletonList(null)
                    : rule.characters().stream().filter(cast::contains).toList();
            for (var character : characters) {
                add(compiled.project(), rule.ruleId(), shot.getStoryboardEpisodeId(), compiled.shot(), character,
                        kind, digest, verdict, failures.isEmpty() ? null : json.write(failures));
            }
        }
    }

    private void add(long project, long rule, Long episode, Long shot, Long character, String kind,
                     String digest, String verdict, String detail) {
        var row = new CritiqueRuleObservation();
        row.setProjectId(project);
        row.setRuleId(rule);
        row.setEpisodeId(episode);
        row.setCharacterId(character);
        row.setShotId(shot);
        row.setTargetKind(kind);
        row.setCompileDigest(digest);
        row.setVerdict(verdict);
        row.setViolationDetail(detail);
        observations.insert(row);
    }
}
