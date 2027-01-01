package com.stonewu.fusion.service.supervision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.media.MediaResourceEntity;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.director.DirectorAudit;
import com.stonewu.fusion.service.ai.ProviderBaseUrl;
import com.stonewu.fusion.service.ai.comfyui.client.ComfyUiNativeClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.*;

class Wave8CockpitTests {
    @ParameterizedTest
    @ValueSource(strings = {"藥_食 同 源", "保健 功 效", "醫，療宣稱", "治_癒疾病", "降 血 壓", "違禁詞", "调\u200b理内_分泌"})
    void obfuscationCannotRemoveRequiredReview(String value) {
        assertThat(HealthReviewBoundary.matches(value, "")).isTrue();
    }

    @Test
    void productionRejectsLocalEvenOnAllowlistedSubnetAndMissingCloudAddress() {
        var client = new ComfyUiNativeClient(new ObjectMapper());
        var api = ApiConfig.builder().platform("comfyui").build();
        assertThat(ProviderBaseUrl.http(api)).isEmpty();
        assertThatThrownBy(() -> client.resolveBaseUrl(api)).isInstanceOf(BusinessException.class);
        api.setApiUrl("http://172.20.0.1:8188");
        api.setOutboundPolicy(OutboundPolicy.configured("172.20.0.0/16", "172.20.0.1:8188", false));
        assertThatThrownBy(() -> client.resolveBaseUrl(api)).isInstanceOf(OutboundPolicy.Denied.class);
        api.setOutboundPolicy(OutboundPolicy.configured("172.20.0.0/16", "", false, true));
        assertThatThrownBy(() -> client.resolveBaseUrl(api)).isInstanceOf(OutboundPolicy.Denied.class);
        api.setOutboundPolicy(OutboundPolicy.configured("", "172.20.0.1:8188", false, true));
        assertThat(client.resolveBaseUrl(api)).isEqualTo("http://172.20.0.1:8188");
    }

    @Test
    void frameRatiosAreDurationWeightedAndMissingMediaIsNeverCloud() {
        var files = new HashMap<String, MediaResourceEntity>();
        var shots = new ArrayList<StoryboardItem>();
        for (int i = 1; i <= 3; i++) {
            var file = new MediaResourceEntity();
            file.setId("file" + i);
            file.setRequestId(i == 1 ? "p3b-25d-1" : "video-2");
            file.setMediaKind("VIDEO");
            if (i < 3) {
                files.put(file.getId(), file);
            }
            shots.add(StoryboardItem.builder().videoUrl(file.getId()).duration(BigDecimal.valueOf(i)).build());
        }
        assertThat(SeasonCockpit.modality(shots, files, Set.of("file2"))).isEqualTo(
                new SeasonCockpit.Modality(1, 1, 1, 2, 1, 2.0 / 3, 1.0 / 3));
    }

    @Test
    void directorClockExcludesIdleTimeAndIncludesTheThreshold() {
        var now = LocalDateTime.now();
        var history = new ArrayList<DirectorAudit>();
        for (int minute : List.of(0, 10, 460, 480)) {
            var event = new DirectorAudit();
            event.setActorId(1L);
            event.setOperation(history.size() % 2 == 0 ? "ACTIVE_START" : "ACTIVE_STOP");
            event.setCreatedAt(now.plusMinutes(minute));
            history.add(event);
        }
        assertThat(SeasonAudit.timing(history, 1_800_000, now))
                .isEqualTo(new SeasonAudit.Timing(28_800_000L, 1_800_000L, true, true));
        history.getLast().setCreatedAt(now.plusMinutes(481));
        assertThat(SeasonAudit.timing(history, 1_800_000, now))
                .isEqualTo(new SeasonAudit.Timing(28_860_000L, 1_860_000L, false, false));
    }
}
