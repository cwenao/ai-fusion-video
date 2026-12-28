package com.stonewu.fusion.service.supervision;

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
        var sparse = measure(new Counts("写实", 20, 10, 0, 0, "UNTRUSTED_LOCKED", 3, 1, 0, 0), "v2");
        assertThat(sparse.reviewMode()).isEqualTo("HUMAN_REQUIRED");
        var identical = measure(new Counts("写实", 20, 10, 0, 0, "UNTRUSTED_LOCKED", 20, 10, 0, 0), "v2");
        assertThat(identical.reviewMode()).isEqualTo("HUMAN_REQUIRED");
        var covered = measure(new Counts("写实", 20, 10, 0, 0, "UNTRUSTED_LOCKED", 4, 2, 0, 0), "v2");
        assertThat(covered.reviewMode()).isEqualTo("AUTO_ELIGIBLE");
        assertThat(covered.holdoutCoverage()).isEqualTo(0.2);
        assertThat(covered.holdoutFpUpper95()).isGreaterThan(covered.fpUpper95());
        assertThat(holdout("00000005abcdef")).isTrue();
        assertThat(holdout("00000006abcdef")).isFalse();
    }
}
