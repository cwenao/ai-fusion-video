package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.supervision.ShotExecutionCompiler.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.*;

class ShotExecutionCompilerTests {
    @Test
    void unknownChannelsMustNotLoseMandatoryConstraints() {
        assertThat(ShotExecutionCompiler.requireTransport("agnes")).isEqualTo(Transport.NATIVE_AND_TEXT);
        assertThat(ShotExecutionCompiler.requireTransport("gemini")).isEqualTo(Transport.STRUCTURED_TEXT);
        assertThatThrownBy(() -> ShotExecutionCompiler.requireTransport("comfyui"))
                .isInstanceOfSatisfying(SupervisionException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("MANDATORY_CONSTRAINT_UNSUPPORTED"));
        var compiled = new Compilation(1, 2, List.of("PROP_DETAIL"), List.of(),
                List.of(new Constraint("GRAVITY", "杯子悬浮"), new Constraint("RULE", "穿模")), "a", "b", "c", "d");
        assertThat(compiled.negative()).contains("GRAVITY 杯子悬浮", "RULE 穿模");
    }

    @Test
    void missingAudioCannotEraseSpokenRequirements() {
        assertThat(ModalityCheckPlan.plan(false, false, null).required()).containsExactly("VISUAL");
        assertThat(ModalityCheckPlan.plan(true, false, null).required()).containsExactly("VISUAL", "SUBTITLE");
        assertThat(ModalityCheckPlan.plan(true, false, "再见").required())
                .contains("AUDIO", "TRANSCRIPTION", "LIPSYNC", "TIMBRE", "VOCAL_DYNAMICS");
    }
}
