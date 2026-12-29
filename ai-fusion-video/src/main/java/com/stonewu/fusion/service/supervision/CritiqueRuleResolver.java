package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.entity.supervision.director.CritiqueRule;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class CritiqueRuleResolver {
    public enum Tier {
        STYLE_PREFERENCE, CANON_FACT, HARD_COMPLIANCE
    }

    // 历史规则没有声明互斥域，保留全部约束和原有的稳定顺序。
    private static final Comparator<CritiqueRule> PRIORITY = Comparator
            .comparing((CritiqueRule r) -> r.getPriorityTier() == null
                    ? Tier.STYLE_PREFERENCE : Tier.valueOf(r.getPriorityTier()))
            .thenComparingInt(r -> Objects.requireNonNullElse(r.getPriorityWeight(), 0)).reversed();
    static final Comparator<CritiqueRule> ORDER = PRIORITY.thenComparing(CritiqueRule::getId);

    record Resolution(List<CritiqueRule> effective, List<List<CritiqueRule>> conflicts) {
    }

    Resolution resolve(List<CritiqueRule> applicable) {
        var groups = new LinkedHashMap<String, List<CritiqueRule>>();
        var effective = new ArrayList<CritiqueRule>();
        var conflicts = new ArrayList<List<CritiqueRule>>();
        for (var rule : applicable.stream().sorted(ORDER).toList()) {
            if (rule.getConflictGroupKey() == null) {
                effective.add(rule);
                continue;
            }
            var group = groups.computeIfAbsent(rule.getConflictGroupKey(), key -> new ArrayList<>());
            if (group.isEmpty() || PRIORITY.compare(rule, group.getFirst()) == 0) {
                group.add(rule);
            }
        }
        for (var top : groups.values()) {
            if (top.stream().map(r -> r.getConstraintText().strip()).distinct().count() > 1) {
                conflicts.add(top);
            } else {
                effective.addAll(top);
            }
        }
        effective.sort(ORDER);
        return new Resolution(effective, conflicts);
    }

    static String instruction(CritiqueRule rule) {
        return rule.getConstraintText() + " 正例：" + rule.getPositiveExamplesJson() + " 反例：" + rule.getNegativeExamplesJson();
    }
}
