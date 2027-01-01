package com.stonewu.fusion.service.generation.audio;

import cn.hutool.json.JSONObject;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.service.ai.google.GoogleNativeApi;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.service.supervision.kernel.ProviderBilling;
import okhttp3.Request;
import okhttp3.RequestBody;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class DialogueProviderAddressTests {
    private String header(String url) {
        var request = new Request.Builder().url(url).post(RequestBody.create(new byte[0])).build();
        return ProviderBilling.identify(request).header("X-Fusion-Submission-Key");
    }

    @ParameterizedTest
    @CsvSource({
            "openai_compatible,https://api.openai.com",
            "openai,https://api.openai.com",
            "gemini,https://generativelanguage.googleapis.com",
            "dashscope,https://dashscope.aliyuncs.com",
            "volcengine,https://ark.cn-beijing.volces.com",
            "newapi,https://docs.newapi.ai",
            "comfyui,http://localhost:8188"
    })
    void platformDefaultSendsOnceAndIdentifiesOnlySameOrigin(String platform, String base) {
        var api = ApiConfig.builder().platform(platform)
                .apiUrl("comfyui".equals(platform) ? base : null).build();
        var calls = new AtomicInteger();
        var key = UUID.randomUUID().toString();
        ProviderBilling.submit(api, key, () -> {
            assertThat(header(base + "/generate")).isEqualTo(key);
            assertThat(header("https://other.invalid/submit")).isNull();
            return calls.incrementAndGet();
        });
        assertThat(calls.get()).isOne();
        assertThat(header(base + "/generate")).isNull();
    }

    @Test
    void preparesOfficialSpeechBeforeBillingWithoutExternalCall() {
        var api = ApiConfig.builder().platform("openai_compatible").apiKey(UUID.randomUUID().toString()).build();
        var model = AiModel.builder().modelType(4).code("tts-1").build();
        var provider = new OpenAiCompatibleDialogueTtsProvider(new CanvasJson(new ObjectMapper()));
        var input = new AudioTaskData.Input("试听", List.of(), "alloy");
        assertThat(provider.prepare(api, model, input, List.of(), new JSONObject())).isNotNull();
        assertThat(OpenAiCompatibleDialogueTtsProvider.speechUrl(api).toString())
                .isEqualTo("https://api.openai.com/v1/audio/speech");
        api.setApiUrl("https://gateway.invalid/custom/v1/");
        assertThat(OpenAiCompatibleDialogueTtsProvider.speechUrl(api).toString())
                .isEqualTo("https://gateway.invalid/custom/v1/audio/speech");
    }

    @Test
    void missingOrInvalidBillingOriginCannotPreventNativeDispatch() throws Exception {
        var billing = new ProviderBilling(null, null);
        for (var address : new String[]{null, "   ", "http://", "https://bad.invalid:99999", "local-node"}) {
            var api = ApiConfig.builder().platform("custom").apiUrl(address).build();
            assertThat(ProviderBilling.submit(api, "job", () -> "sent")).isEqualTo("sent");
            assertThat(billing.lookup(api, "job")).isNull();
        }
    }

    @Test
    void vertexRegionCannotBreakSubmissionOrInheritOuterHeader() throws Exception {
        var vertex = ApiConfig.builder().platform("vertex_ai").apiUrl("us-west1").appId("project").build();
        String endpoint = new GoogleNativeApi().modelUrl(vertex, "gemini-2.5-flash", "generateContent");
        assertThat(endpoint).startsWith("https://us-west1-aiplatform.googleapis.com/");
        var outer = ApiConfig.builder().platform("openai").apiUrl("https://custom.invalid").build();
        var calls = new AtomicInteger();
        var restored = ProviderBilling.submit(outer, "outer", () -> {
            ProviderBilling.submit(vertex, "inner", () -> {
                assertThat(header("https://custom.invalid/submit")).isNull();
                assertThat(header(endpoint)).isNull();
                return calls.incrementAndGet();
            });
            return header("https://custom.invalid/submit");
        });
        assertThat(restored).isEqualTo("outer");
        assertThat(calls.get()).isOne();
        assertThat(new ProviderBilling(null, null).lookup(vertex, "inner")).isNull();
    }
}
