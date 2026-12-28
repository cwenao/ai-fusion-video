package com.stonewu.fusion.service.supervision;

import java.util.List;
import com.stonewu.fusion.mapper.supervision.BlindLabelMapper.Families;
import com.stonewu.fusion.mapper.supervision.BlindLabelMapper.Counts;
import org.junit.jupiter.api.Test;

import static com.stonewu.fusion.service.supervision.BlindLabelCalibrationService.*;
import static org.assertj.core.api.Assertions.*;

class BlindLabelClopperPearsonTests {
    @Test
    void exactBinomialUpperTailIncludesBothBoundaryCases() {
        assertThat(upper95(0, 0)).isNull();
        assertThat(upper95(10, 10)).isOne();
        assertThat(upper95(0, 20)).isCloseTo(0.139108340668265, within(1e-13));
        assertThat(upper95(1, 10)).isCloseTo(0.394163302436505, within(1e-13));
        assertThat(upper95(5, 10)).isCloseTo(0.777558898991871, within(1e-13));
    }

    @Test
    void perfectPointEstimateCannotUnlockSparseOrOneFamilyStrata() {
        var sparse = measure(new Counts("写实", 20, 10, 0, 0, "UNTRUSTED_LOCKED", 3, 1, 0, 0), "v2", new Families(2, 2));
        assertThat(sparse.reviewMode()).isEqualTo("HUMAN_REQUIRED");
        var identical = measure(new Counts("写实", 20, 10, 0, 0, "UNTRUSTED_LOCKED", 20, 10, 0, 0), "v2", new Families(2, 2));
        assertThat(identical.reviewMode()).isEqualTo("HUMAN_REQUIRED");
        var two = measure(new Counts("写实", 20, 10, 0, 0, "UNTRUSTED_LOCKED", 4, 2, 0, 0), "v2", new Families(2, 2));
        assertThat(two.holdoutFpUpper95()).isGreaterThan(0.77);
        assertThat(two.reviewMode()).isEqualTo("HUMAN_REQUIRED");
        var empty = measure(new Counts("写实", 0, 0, 0, 0, "UNTRUSTED_LOCKED", 0, 0, 0, 0), "v2", new Families(0, 0));
        assertThat(empty.holdoutCoverage()).isZero();
        var marginal = new Counts("写实", 24, 12, 0, 0, "UNTRUSTED_LOCKED", 16, 8, 0, 0);
        assertThat(measure(marginal, "v2", new Families(4, 4)).reviewMode()).isEqualTo("HUMAN_REQUIRED");
        var good = new Counts("写实", 24, 12, 0, 0, "UNTRUSTED_LOCKED", 18, 9, 0, 0);
        for (var families : List.of(new Families(1, 9), new Families(9, 1))) {
            assertThat(measure(good, "v2", families).reviewMode()).isEqualTo("HUMAN_REQUIRED");
        }
        var covered = measure(good, "v2", new Families(6, 18));
        assertThat(covered.reviewMode()).isEqualTo("AUTO_ELIGIBLE");
        assertThat(covered.holdoutCoverage()).isEqualTo(0.75);
        assertThat(covered.holdoutFpUpper95()).isGreaterThan(covered.fpUpper95());
        assertThat(holdout("00000005abcdef")).isTrue();
        assertThat(holdout("00000006abcdef")).isFalse();
    }
}
