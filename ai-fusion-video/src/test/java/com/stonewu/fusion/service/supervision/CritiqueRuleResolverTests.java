package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.entity.supervision.director.CritiqueRule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CritiqueRuleResolverTests {
    private final CritiqueRuleResolver resolver = new CritiqueRuleResolver();

    private CritiqueRule rule(long id, String tier, int weight, String text) {
        var rule = new CritiqueRule();
        rule.setId(id);
        rule.setPriorityTier(tier);
        rule.setPriorityWeight(weight);
        rule.setConstraintText(text);
        rule.setConflictGroupKey("LIGHT");
        return rule;
    }

    @Test
    void tierOutranksWeightAndOnlyTopTiesWithDifferentInstructionsRequireArbitration() {
        var style = rule(1, "STYLE_PREFERENCE", 100, "蓝光");
        var canon = rule(2, "CANON_FACT", 1, "暖光");
        var hard = rule(4, "HARD_COMPLIANCE", -1, "禁闪光");
        assertThat(resolver.resolve(List.of(style, canon)).effective()).containsExactly(canon);
        assertThat(resolver.resolve(List.of(style, hard, canon)).effective()).containsExactly(hard);
        var other = rule(3, "HARD_COMPLIANCE", -1, "闪光");
        var unresolved = resolver.resolve(List.of(hard, style, other));
        assertThat(unresolved.conflicts()).containsExactly(List.of(other, hard));
        assertThat(unresolved.effective()).isEmpty();
        other.setConstraintText("禁闪光");
        assertThat(resolver.resolve(List.of(hard, other)).effective()).containsExactly(other, hard);
        other.setPriorityWeight(2);
        assertThat(resolver.resolve(List.of(hard, other)).effective()).containsExactly(other);
        style.setConflictGroupKey(null);
        assertThat(resolver.resolve(List.of(style, hard, other)).effective()).containsExactly(other, style);
    }
}
