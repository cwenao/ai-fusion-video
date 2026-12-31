package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.supervision.SubtitleOcrVerifier.Reading;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static com.stonewu.fusion.service.supervision.DeliveryQuality.*;
import static org.assertj.core.api.Assertions.assertThat;

class DialogueQualityTests {
    @Test
    void inclusiveThresholdsAndNormalization() {
        String original = "甲乙丙丁戊己庚辛壬癸一二三四五六七八九十";
        var speech = Optional.of("四三二一戊己庚辛壬癸一二三四五六七八九十");
        assertThat(dialogue(original, speech, new Reading("一二三丁戊己庚辛壬癸一二三四五六七八九十", .70)))
                .isEqualTo(PASS);
        assertThat(dialogue(original, speech, new Reading(speech.get(), 1))).isEqualTo(HARD_RED_SUBTITLE_DEFECT);
        assertThat(dialogue(original, Optional.of("四三二一甲己庚辛壬癸一二三四五六七八九十"), new Reading(original, 1)))
                .isEqualTo(HARD_RED_IDENTITY_OR_VOICE_MISMATCH);
        assertThat(dialogue("Ａ，𠮷！", Optional.of("a𠮷"), new Reading("a 𠮷", .7))).isEqualTo(PASS);
        assertThat(dialogue("𠮷在家", Optional.of("吉在家"), new Reading("𠮷在家", 1)))
                .isEqualTo(HARD_RED_IDENTITY_OR_VOICE_MISMATCH);
    }

    @Test
    void shortErrorsMissingEvidenceAndClippingCannotPass() {
        var speech = Optional.of("请开门");
        var text = new Reading("请开门", 1);
        assertThat(dialogue("请开门", speech, new Reading("请关门", 1))).isEqualTo(HARD_RED_SUBTITLE_DEFECT);
        assertThat(dialogue("请开门", Optional.of("，。"), text)).isEqualTo(HARD_RED_IDENTITY_OR_VOICE_MISMATCH);
        assertThat(dialogue("请开门", speech, new Reading("", -1))).isEqualTo(QC_UNVERIFIED_DEGRADED);
        assertThat(dialogue("请开门", speech, new Reading("", 0))).isEqualTo(HARD_RED_SUBTITLE_DEFECT);
        assertThat(dialogue("请开门", speech, new Reading("请开门", .699))).isEqualTo(HARD_RED_SUBTITLE_DEFECT);
        assertThat(dialogue("请开门", Optional.empty(), text)).isEqualTo(QC_UNVERIFIED_DEGRADED);
        assertThat(dialogue("我们在山门前等你", Optional.of("我们在山门前等你"), new Reading("我们在山门前等", 1)))
                .isEqualTo(HARD_RED_SUBTITLE_DEFECT);
    }
}
