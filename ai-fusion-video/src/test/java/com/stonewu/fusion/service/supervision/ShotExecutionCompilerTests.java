package com.stonewu.fusion.service.supervision;

import cn.hutool.json.JSONObject;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.service.generation.video.strategy.newapi.NewApiVideoProtocolContext;
import com.stonewu.fusion.service.generation.video.strategy.newapi.NewApiVideoProtocolSupport;
import com.stonewu.fusion.service.generation.video.strategy.dashscope.Wan30VideoStrategy;
import com.stonewu.fusion.service.generation.transport.GenerationConstraints;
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
                List.of(new Constraint("GRAVITY", "杯子悬浮"), new Constraint("RULE", "穿模")), "a", "b", "c", "d", true);
        assertThatThrownBy(() -> compiled.apply(null)).isInstanceOf(SupervisionException.class);
        assertThatThrownBy(() -> ShotExecutionCompiler.requireImageTransport("comfyui"))
                .isInstanceOfSatisfying(SupervisionException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("MANDATORY_CONSTRAINT_UNSUPPORTED"));
        assertThat(compiled.negative()).contains("GRAVITY 杯子悬浮", "RULE 穿模");
    }

    @Test
    void nativeNegativeFieldPreservesConfiguredAndMandatoryClausesAndSingleSlotRejectsOverflow() {
        var config = new JSONObject().set("negativePrompt", "过曝");
        var model = AiModel.builder().code("test").config(config.toString()).build();
        var task = VideoTask.builder().prompt("镜头一\n【强制禁止画面】\n杯子悬浮").build();
        var support = new NewApiVideoProtocolSupport();
        var request = new NewApiVideoProtocolContext(model, null, task, config, null);
        var body = support.buildGenericSubmitBody(request);
        assertThat(body.getByPath("metadata.negative_prompt", String.class)).contains("过曝", "杯子悬浮");
        assertThat(Wan30VideoStrategy.buildRequest(task, model).getByPath("input.negative_prompt", String.class))
                .contains("过曝", "杯子悬浮");
        task.setReferenceImageUrls("[\"prop\"]");
        task.setFirstFrameImageUrl("frame");
        assertThatThrownBy(() -> support.buildGenericSubmitBody(request)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> GenerationConstraints.singleImage(null, List.of("front", "prop")))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void missingAudioCannotEraseSpokenRequirements() {
        assertThat(ModalityCheckPlan.plan(false, false, null).required()).containsExactly("VISUAL");
        assertThat(ModalityCheckPlan.plan(true, false, null).required()).containsExactly("VISUAL", "SUBTITLE");
        assertThat(ModalityCheckPlan.plan(true, false, "再见").required())
                .contains("AUDIO", "TRANSCRIPTION", "LIPSYNC", "TIMBRE", "VOCAL_DYNAMICS");
    }
}
