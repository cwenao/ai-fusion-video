package com.stonewu.fusion.service.supervision.phase5b;

import com.stonewu.fusion.dto.supervision.phase5b.Phase5b.Shot;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.service.supervision.SupervisionException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class Phase5bSupervisionServicesTests {
    @Test
    void seasonEndExtendsOpenScopesAndTranslatesLocalSpansWithoutLosingPlannedEpisodes() {
        var first = StoryboardEpisode.builder().episodeNumber(1).build();
        var transfer = new SeriesInheritance.Transfer(1, 2, 3, 12, first, 2, Map.of(), id -> id);
        assertThat(transfer.inheritedEnd(7, 12)).isEqualTo(9999);
        assertThat(transfer.inheritedEnd(7, 9999)).isEqualTo(9999);
        assertThat(transfer.inheritedEnd(7, 10)).isEqualTo(4);
        assertThat(transfer.inheritedEnd(7, 7)).isEqualTo(2);
    }

    @Test
    void assetsInLegacyPropListsMustHaveAnOwnedDestinationRegardlessOfCase() {
        var bindings = Map.of("ASSET:15", "ASSET:27");
        assertThat(SeasonCanon.remapProp("asset:15", bindings)).isEqualTo("ASSET:27");
        assertThat(SeasonCanon.remapProp(" AsSeT:15 ", bindings)).isEqualTo("ASSET:27");
        assertThat(SeasonCanon.remapProp("Key A", bindings)).isEqualTo("Key A");
        assertThatThrownBy(() -> SeasonCanon.remapProp("asset:9", bindings))
                .isInstanceOfSatisfying(SupervisionException.class, error -> assertThat(error.getCode()).isEqualTo(403));
        assertThatThrownBy(() -> SeasonCanon.remapProp("asset:0", bindings)).isInstanceOf(SupervisionException.class);
    }

    @Test
    void invalidOwnerCannotEnterEitherStudioNamespace() {
        for (int type : List.of(0, 3)) {
            assertThatThrownBy(() -> new Phase5bOwnershipHelper.StudioOwner(type, 1))
                    .isInstanceOfSatisfying(SupervisionException.class, error -> assertThat(error.getCode()).isEqualTo(403));
        }
        assertThatThrownBy(() -> new Phase5bOwnershipHelper.StudioOwner(2, 0)).isInstanceOf(SupervisionException.class);
    }

    @Test
    void preservesFullHeroEvenWhenItFollowsTooManyCuts() {
        var regular = new Shot(1, "video", 0, 3200, "AMBER", List.of(), false, "a", "source", "generated", "dependencies");
        var hero = new Shot(2, "video", 0, 89000, "AMBER", List.of(), true, "b", "source", "generated", "dependencies");
        var plan = TriageMedia.reelPlan(List.of(regular, regular, hero));
        assertThat(plan).containsExactly(new TriageMedia.Clip(0, 0, 1000), new TriageMedia.Clip(2, 0, 89000));
        var extra = new Shot(3, "video", 0, 1001, "AMBER", List.of(), true, "c", "source", "generated", "dependencies");
        assertThatThrownBy(() -> TriageMedia.reelPlan(List.of(hero, extra)))
                .isInstanceOfSatisfying(SupervisionException.class, failure -> {
                    assertThat(failure.getCode()).isEqualTo(409);
                    assertThat(failure.getMessage()).contains("主戏总长超过 90 秒");
                });
    }

    @Test
    void takesActualPreviousTailAndShortIncomingShot() {
        var a = new Shot(4, "a", 1, 3667, "GREEN", List.of(), false, "a", "source", "generated", "dependencies");
        var b = new Shot(5, "b", 1, 700, "AMBER", List.of(), false, "b", "source", "generated", "dependencies");
        assertThat(TriageMedia.reelPlan(List.of(a, b))).containsExactly(
                new TriageMedia.Clip(0, 2667, 1000), new TriageMedia.Clip(1, 0, 700));
    }

    @Test
    void rejectsInvalidRegionsIncludingNonfiniteAndSubpixelValuesLostAtStoragePrecision() {
        for (var box : List.of(List.of(.9, .1, .2, .3), List.of(.1, .3, .4, .8), List.of(.0, .0, .0, .1),
                List.of(.0, .0, .1, .000001), List.of(Double.NaN, .0, .3, .2),
                List.of(.1, .0, Double.POSITIVE_INFINITY, .2))) {
            assertThatThrownBy(() -> AttentionTriageAndCanvasRedlineService.region(box))
                    .isInstanceOfSatisfying(SupervisionException.class, failure -> {
                        assertThat(failure.getCode()).isEqualTo(400);
                        assertThat(failure.getErrorCode()).isEqualTo("BAD_REQUEST");
                    });
        }
        assertThat(AttentionTriageAndCanvasRedlineService.region(List.of(.0, .5, 1.0, .5)).width())
                .isEqualByComparingTo("1");
    }
}
