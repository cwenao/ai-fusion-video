package com.stonewu.fusion.service.supervision.phase5a;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.*;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase5a.EpisodeScriptIrEntity;
import com.stonewu.fusion.service.supervision.SupervisionException;

import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Phase5aSupervisionServicesTests {
    @Test
    void hitStopAndTriageUseTheGeneratedClipWhenPresentAndOtherwiseTheBoundVideo() {
        var shot = StoryboardItem.builder().generatedVideoUrl("media://generated").build();
        assertThat(Phase2aManagedMediaHelper.shotVideoReference(shot)).isEqualTo("media://generated");
        shot.setVideoUrl("media://bound");
        assertThat(Phase2aManagedMediaHelper.shotVideoReference(shot)).isEqualTo("media://generated");
        shot.setGeneratedVideoUrl("  ");
        assertThat(Phase2aManagedMediaHelper.shotVideoReference(shot)).isEqualTo("media://bound");
        shot.setGeneratedVideoUrl(null);
        assertThat(Phase2aManagedMediaHelper.shotVideoReference(shot)).isEqualTo("media://bound");
    }

    @Test
    void budgetsDeduplicateAcrossBlocksWhileUnshootableProseAndStaticSpeechStillBlock() {
        var asset = new AssetDeclaration("prop", "剑");
        var line = new Block("A", "DIALOGUE", 2L, null, List.of(asset, new AssetDeclaration("scene", "桥")),
                null, "内心绝望", 1000, null, null);
        var ir = new EpisodeScriptIrEntity();
        var report = ScriptPhysics.assess(new Compile(1L, null, 3.5, 0, 0, 0, List.of(line, line, line, line)),
                ir, Set.of("scene:桥"));
        assertThat(ir.getGateStatus()).isEqualTo("BLOCKED");
        assertThat(ir.getOpening3sHasVisualOrConflict()).isFalse();
        assertThat(ir.getMaxConsecutiveStaticDialogueBlocks()).isEqualTo(4);
        assertThat(ir.getEstimatedSpeechSec()).isEqualTo(4);
        assertThat(report.draft()).containsExactly(asset);
        assertThat(report.codes()).hasSize(4);
        assertThat(report.violations()).anyMatch(v -> v.contains("复用 1"));
    }

    @Test
    void rejectsNonFiniteAndOutOfRangePhysicalInputs() {
        for (double bad : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -1, 0}) {
            assertThatThrownBy(() -> ScriptPhysics.assess(new Compile(1L, null, bad, 0, 0, 0, List.of()),
                    new EpisodeScriptIrEntity(), Set.of())).isInstanceOfSatisfying(SupervisionException.class,
                    e -> assertThat(e.getMessage()).contains("目标时长"));
        }
        for (var invalid : List.of(new TimeRemap(.449, 2.0, "TWOS", 100), new TimeRemap(.61, 2.0, "TWOS", 100),
                new TimeRemap(.5, Double.NaN, "TWOS", 100), new TimeRemap(.5, 2.41, "TWOS", 100),
                new TimeRemap(.5, 1.79, "TWOS", 100), new TimeRemap(.5, 2.0, "ONES", 100),
                new TimeRemap(.5, 2.0, "TWOS", 79), new TimeRemap(.5, 2.0, "TWOS", 161))) {
            assertThatThrownBy(() -> KinematicActionAndHitStopService.validate(invalid))
                    .isInstanceOfSatisfying(SupervisionException.class, e -> assertThat(e.getCode()).isEqualTo(400));
        }
        KinematicActionAndHitStopService.validate(new TimeRemap(.45, 1.8, "TWOS", 80));
        KinematicActionAndHitStopService.validate(new TimeRemap(.60, 2.4, "THREES", 160));
    }

    @Test
    void wrapAroundAndExplicitBridgesPermitDirectionChangesButCannotHideLostMomentum() {
        var wind = new Motion(1L, "WIND_UP", 0.0, 350.0, 4.0, null, "拔剑");
        var dash = new Motion(2L, "DASH", 20.0, 0.0, 9.0, null, "突进");
        var clash = new Motion(3L, "CLASH", 180.0, 25.0, 0.0, null, "格挡");
        assertThat(KinematicActionAndHitStopService.evaluate(List.of(wind, dash, clash)))
                .extracting(Violation::reason).containsExactly("动势反向", "突进动量归零");
        for (String bridge : List.of("WHIP_PAN_BRIDGE", "IMPACT_CLASH_REVERSAL")) {
            var fixed = new Motion(3L, "CLASH", 180.0, 25.0, 5.0, bridge, "格挡");
            assertThat(KinematicActionAndHitStopService.evaluate(List.of(wind, dash, fixed))).isEmpty();
        }
    }

    @Test
    void deltaRetainsExplicitClearsAndOmitsUnchangedLongFields() {
        var mapper = new ObjectMapper();
        var before = mapper.createObjectNode().put("prompt", "长文".repeat(1000)).put("note", "修订");
        var after = before.deepCopy().putNull("note");
        var patch = ReviewEvidenceCompiler.diff(Map.of("SHOT:1", before), Map.of("SHOT:1", after));
        assertThat(patch.get("SHOT:1")).isEqualTo(mapper.createObjectNode().putNull("note"));
    }

    @Test
    void rewriteIsDeterministicAndDoesNotNormalizeWhitespace() {
        String source = "  挥剑斩击，吐血，刺杀\n";
        String copy = ProviderHealthWindow.sanitize(source);
        assertThat(copy).isEqualTo("  剑气光弧迸射，朱红剑意激荡，寒芒突进\n");
        assertThat(ProviderHealthWindow.sanitize(copy)).isEqualTo(copy);
        assertThat(ProviderHealthWindow.sha256(source)).isNotEqualTo(ProviderHealthWindow.sha256(source.trim()));
    }
}
