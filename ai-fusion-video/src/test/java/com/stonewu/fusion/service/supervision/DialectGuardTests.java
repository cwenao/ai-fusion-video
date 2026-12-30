package com.stonewu.fusion.service.supervision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DialectGuardTests {
    @Test
    void guardsSurviveEveryDialectAndPaidCompilation() {
        var router = new ModelTierCapabilityRouterService(null, null, null, null, null, null, null, null,
                null, null, null, new CanvasJson(new ObjectMapper()));
        var directive = new ShotExecutionCompiler.Constraint("RULE_1", "保持暖光", 1L, List.of());
        var compiler = new ShotExecutionCompiler.Compilation(1, 1, List.of(), List.of(),
                List.of(directive, directive), "", "", "", "", false);
        assertThat(compiler.apply(compiler.apply("原稿"))).containsOnlyOnce("保持暖光");
        assertThat(compiler.apply("原稿\n导演约束：保持暖光")).containsOnlyOnce("保持暖光");
        String guard = "冷光水墨，禁止偏色";
        for (var dialect : ModelTierCapabilityRouterService.VALID_DIALECTS) {
            String body = router.compileModelDialect(dialect, null, null, Map.of("styleAndNegativeGuards", guard),
                    Map.of("subjectMediaIds", List.of("a", "b")), 3.5, "SLOW_PUSH_IN");
            assertThat(body).as(dialect).containsOnlyOnce(guard);
        }
    }
}
