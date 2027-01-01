package com.stonewu.fusion.service.supervision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.config.ConfigSecurityConfiguration;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.service.ai.ApiConfigService;
import com.stonewu.fusion.service.ai.proxy.AiProxySupport;
import com.stonewu.fusion.service.media.MediaReference;
import org.springframework.mock.env.MockEnvironment;
import java.time.Duration;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import com.stonewu.fusion.entity.media.MediaResourceEntity;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.director.DirectorAudit;
import com.stonewu.fusion.service.ai.ProviderBaseUrl;
import com.stonewu.fusion.service.ai.comfyui.client.ComfyUiNativeClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.*;

class Wave8CockpitTests {
    @ParameterizedTest
    @ValueSource(strings = {"藥_食 同 源", "保健 功 效", "醫，療宣稱", "治_癒疾病", "降 血 壓", "違禁詞",
            "臨牀療効", "中葯", "降血醣", "髙血圧", "增彊免疫力", "功傚", "治❤️疗", "治\uFE0F疗", "治\u0301疗",
            "調理內分泌", "薬効", "功効", "降血圧", "高血圧", "薬品", "療効", "特効薬", "預防癌癥", "増強免疫力", "调\u200b理内_分泌"})
    void obfuscationCannotRemoveRequiredReview(String value) {
        assertThat(HealthReviewBoundary.matches(value, "")).isTrue();
    }

    @Test
    void ordinaryTextWithMarksDoesNotTriggerReview() {
        assertThat(HealthReviewBoundary.matches("治水记❤️ 第三集 Café 沿河漫步", "")).isFalse();
    }

    @Test
    void enterpriseWithoutPackRejectsApprovalEvenWhenNoHealthTermsMatched() {
        var review = new HealthReviewBoundary.Status(HealthReviewBoundary.Track.ENTERPRISE_COMPLIANCE,
                false, null, false, "NOT_REQUIRED", 0, "digest", null, null,
                List.of("SHOWRUNNER", "COMPLIANCE"), "content", null, true);
        assertThatThrownBy(() -> review.requireApproval(8L))
                .extracting("code", "errorCode").containsExactly(409, "COMPLIANCE_RULE_PACK_REQUIRED");
    }

    @ParameterizedTest
    @CsvSource({"養顏,养颜", "顔色,颜色", "祛溼,祛湿", "複方,复方", "衞生,卫生", "発育,发育",
            "縴維,纤维", "髒污,脏污", "躰質,体质"})
    void variantFormsAlsoMatchConfiguredReviewTerms(String spelling, String configured) {
        assertThat(HealthReviewBoundary.matches(spelling, configured)).isTrue();
    }

    @Test
    void longReviewTextPreservesAllConfiguredVariants() {
        var source = "文".repeat(200000) + "體衛養劑療醫處補壓調氣營護臟腸濕癒復證証廣稱產標準減纖齡鬱脫髮專";
        assertTimeout(Duration.ofSeconds(1), () -> {
            assertThat(HealthReviewBoundary.matches(source, "体卫养剂疗医处补压调气营护脏肠湿愈复证证广称产标准减纤龄郁脱发专")).isTrue();
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void sandboxIsExclusiveToNativeComfyRequests(boolean enabled) {
        var env = new MockEnvironment().withProperty("fusion.comfyui-sandbox", Boolean.toString(enabled))
                .withProperty("afv.security.ssrf.allowlisted-hosts", "172.20.0.1:8188");
        var beans = new ConfigSecurityConfiguration();
        var global = beans.outboundPolicy(env);
        var service = new ApiConfigService(null, null, new CredentialCipher("", false), global,
                beans.comfyUiOutbound(env), null, null, null);
        String url = "http://172.20.0.1:8188";
        assertThatThrownBy(() -> global.resolve(url)).isInstanceOf(OutboundPolicy.Denied.class);
        for (String platform : List.of("openai", "sonilo", "openai_compatible")) {
            var api = ApiConfig.builder().platform(platform).apiUrl(url).build();
            assertThatThrownBy(() -> service.validateConnection(api)).isInstanceOf(OutboundPolicy.Denied.class);
            assertThatThrownBy(() -> service.decode(api).getOutboundPolicy().resolve(url))
                    .isInstanceOf(OutboundPolicy.Denied.class);
        }
        var api = ApiConfig.builder().platform("comfyui").apiUrl(url).build();
        var client = new ComfyUiNativeClient(new ObjectMapper());
        if (enabled) {
            service.validateConnection(api);
            assertThat(client.resolveBaseUrl(service.decode(api))).isEqualTo(url);
        } else {
            assertThatThrownBy(() -> service.validateConnection(api)).isInstanceOf(OutboundPolicy.Denied.class);
            assertThatThrownBy(() -> client.resolveBaseUrl(service.decode(api))).isInstanceOf(OutboundPolicy.Denied.class);
        }
        assertThatThrownBy(() -> api.getOutboundPolicy().resolve(url)).isInstanceOf(OutboundPolicy.Denied.class);
        var proxy = api.toBuilder().proxyType("http").proxyHost("172.20.0.1").proxyPort(8188).build();
        assertThatThrownBy(() -> service.validateConnection(proxy)).isInstanceOf(OutboundPolicy.Denied.class);
        assertThatThrownBy(() -> AiProxySupport.javaProxyOrNull(proxy)).isInstanceOf(OutboundPolicy.Denied.class);
        for (String alias : List.of("[::ffff:172.20.0.1]:8188", "[::ffff:ac14:1]:8188", "172.20.0.1:08188")) {
            api.setApiUrl("http://" + alias);
            assertThatThrownBy(() -> service.validateConnection(api)).isInstanceOf(OutboundPolicy.Denied.class);
            assertThatThrownBy(() -> client.resolveBaseUrl(service.decode(api))).isInstanceOf(OutboundPolicy.Denied.class);
        }
    }

    @Test
    void cloudVideoUsesStableIdOnBothSides() {
        String id = UUID.randomUUID().toString();
        var file = new MediaResourceEntity();
        file.setId(id);
        file.setMediaKind("VIDEO");
        for (boolean prefixOnShot : List.of(true, false)) {
            var shot = StoryboardItem.builder().videoUrl(prefixOnShot ? MediaReference.of(id) : id)
                    .duration(BigDecimal.ONE).build();
            var stats = SeasonCockpit.modality(List.of(shot), Map.of(id, file), Set.of(prefixOnShot ? id : MediaReference.of(id)));
            assertThat(stats.unverifiedShots()).isZero();
            assertThat(stats.cloudVideoShots()).isOne();
        }
    }

    @Test
    void productionRejectsLocalEvenOnAllowlistedSubnetAndMissingCloudAddress() {
        var client = new ComfyUiNativeClient(new ObjectMapper());
        var api = ApiConfig.builder().platform("comfyui").build();
        assertThat(ProviderBaseUrl.http(api)).isEmpty();
        assertThatThrownBy(() -> client.resolveBaseUrl(api)).isInstanceOf(BusinessException.class);
        api.setApiUrl("http://172.20.0.1:8188");
        api.setComfyUiPolicy(OutboundPolicy.configured("172.20.0.0/16", "172.20.0.1:8188", false));
        assertThatThrownBy(() -> client.resolveBaseUrl(api)).isInstanceOf(OutboundPolicy.Denied.class);
        api.setComfyUiPolicy(OutboundPolicy.configured("172.20.0.0/16", "", false, true));
        assertThatThrownBy(() -> client.resolveBaseUrl(api)).isInstanceOf(OutboundPolicy.Denied.class);
        api.setComfyUiPolicy(OutboundPolicy.configured("", "172.20.0.1:8188", false, true));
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
