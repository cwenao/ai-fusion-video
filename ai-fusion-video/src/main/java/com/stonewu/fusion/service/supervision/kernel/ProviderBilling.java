package com.stonewu.fusion.service.supervision.kernel;

import com.stonewu.fusion.service.generation.job.RemoteGenerationJob;
import com.stonewu.fusion.service.generation.job.RemoteGenerationResult;
import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Response;
import com.stonewu.fusion.service.ai.ProviderBaseUrl;
import java.util.function.BooleanSupplier;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.service.ai.proxy.AiProxySupport;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.transport.GenerationHttpClients;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.HttpUrl;
import okhttp3.Request;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** 供应商明确支持提交键协议时，提交和查单共用同源地址与稳定作业号。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProviderBilling {
    private static final ThreadLocal<Submission> CURRENT = new ThreadLocal<>();
    private final ChargeLedgerService charges;
    private final CanvasJson json;

    private record Submission(HttpUrl api, String key, AtomicReference<String> nativeId) {
    }

    public static void received(Response response) {
        var current = CURRENT.get();
        if (current == null || !current.key().equals(response.request().header("X-Fusion-Submission-Key"))) {
            return;
        }
        for (String header : new String[]{"x-request-id", "request-id", "x-trace-id", "x-goog-request-id"}) {
            if (response.header(header) != null) {
                current.nativeId().compareAndSet(null, response.header(header));
                return;
            }
        }
    }

    public void terminal(RemoteGenerationJob job) {
        var row = charges.find(job.id());
        if (row == null || job.result().state() != RemoteGenerationResult.State.SUCCEEDED) {
            return;
        }
        var outputs = job.result().outputs();
        int count = outputs.size();
        var durations = outputs.stream().map(RemoteGenerationResult.Output::durationSeconds).toList();
        BigDecimal quantity = BigDecimal.valueOf(count);
        if (row.getSpecKey() != null && row.getSpecKey().endsWith("/second")) {
            quantity = durations.stream().anyMatch(s -> s == null || s <= 0) ? null
                    : BigDecimal.valueOf(durations.stream().mapToLong(Integer::longValue).sum());
        }
        String id = job.providerTaskId() == null ? row.getProviderRequestId() : job.providerTaskId();
        charges.observe(job.id(), id, Map.of("count", count, "durationSeconds", durations,
                "size", job.input().path("size").asText(), "resolution", job.input().path("resolution").asText()), quantity);
    }

    public <T> T submitTracked(ApiConfig api, String key, Supplier<T> action) {
        var id = new AtomicReference<String>();
        var result = submit(api, key, action, id);
        if (id.get() != null) {
            charges.identify(key, id.get());
        }
        return result;
    }

    public static Request identify(Request request) {
        var current = CURRENT.get();
        if (current == null || !"POST".equals(request.method())
                || !request.url().host().equals(current.api().host())
                || request.url().port() != current.api().port()
                || !request.url().scheme().equals(current.api().scheme())) {
            return request;
        }
        return request.newBuilder().header("X-Fusion-Submission-Key", current.key()).build();
    }

    public static <T> T submit(ApiConfig api, String key, Supplier<T> action) {
        return submit(api, key, action, new AtomicReference<>());
    }

    private static <T> T submit(ApiConfig api, String key, Supplier<T> action, AtomicReference<String> id) {
        GenerationHttpClients.requireNoTransaction();
        var previous = CURRENT.get();
        // 没有 HTTP 账单源的通道仍执行其原生提交，并隔离外层的提交键。
        var origin = ProviderBaseUrl.http(api);
        if (origin.isPresent()) {
            CURRENT.set(new Submission(origin.get(), key, id));
        } else {
            CURRENT.remove();
        }
        try {
            return action.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    public void verify(ApiConfig api, String config, String key, boolean uncertain) {
        GenerationHttpClients.requireNoTransaction();
        var row = charges.find(key);
        if (row == null || !("SUBMITTING".equals(row.getStatus()) || "ACCEPTED".equals(row.getStatus())
                || ChargeLedgerService.ACCRUED.equals(row.getStatus()))) {
            return;
        }
        try {
            if (config != null && json.read(config, JsonNode.class).path("submissionBilling").asBoolean()) {
                var bill = lookup(api, key);
                if (bill != null) {
                    charges.settle(row.getProjectId(), key, bill);
                    return;
                }
            }
        } catch (IOException | RuntimeException failure) {
            log.warn("提交查单未确认，作业 {}，原因 {}", key, failure.getClass().getSimpleName());
        }
        if (uncertain) {
            charges.freezeUnknown(key);
        }
    }

    void confirm(long project, String key, ChargeLedgerService.Bill bill) {
        charges.settle(project, key, bill);
    }

    public ChargeLedgerService.Bill lookup(ApiConfig api, String key) throws IOException {
        GenerationHttpClients.requireNoTransaction();
        var origin = ProviderBaseUrl.http(api);
        if (origin.isEmpty()) {
            return null;
        }
        var url = origin.get().newBuilder().addPathSegments("billing/submissions")
                .addPathSegment(key).build();
        var request = new Request.Builder().url(url).header("Authorization", "Bearer " + api.getApiKey()).build();
        var client = GenerationHttpClients.singleRequestBuilder().callTimeout(5, TimeUnit.SECONDS).build();
        try (var response = AiProxySupport.okHttpClient(client, api).newCall(request).execute()) {
            if (response.code() != 200 || response.body() == null) {
                return null;
            }
            var body = response.peekBody(16385);
            if (body.contentLength() > 16384) {
                return null;
            }
            var data = json.read(body.string(), JsonNode.class);
            var units = data.path("actualUnits");
            if (!key.equals(data.path("submissionKey").textValue()) || !units.isIntegralNumber()
                    || !units.canConvertToInt() || !data.path("terminal").isBoolean() || !data.path("terminal").asBoolean()) {
                return null;
            }
            return new ChargeLedgerService.Bill(data.path("externalBillingId").textValue(), units.intValue(),
                    data.path("terminalState").textValue());
        }
    }

    /** 撤单只表达意图。通道故障时继续查询原任务，任何回执均不在这里冲销资金。 */
    public boolean requestCancel(String key, boolean requested, BooleanSupplier cancel) {
        GenerationHttpClients.requireNoTransaction();
        if (!requested && !charges.superseded(key)) {
            return false;
        }
        try {
            return cancel.getAsBoolean();
        } catch (RuntimeException failure) {
            log.warn("撤单未确认，继续查原任务，作业 {}，原因 {}", key, failure.getClass().getSimpleName());
            return false;
        }
    }
}
