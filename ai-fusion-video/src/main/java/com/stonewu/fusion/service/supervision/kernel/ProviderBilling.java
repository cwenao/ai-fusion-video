package com.stonewu.fusion.service.supervision.kernel;

import com.stonewu.fusion.service.ai.ProviderAuthorization;
import com.stonewu.fusion.service.generation.job.RemoteGenerationJob;
import com.stonewu.fusion.service.generation.job.RemoteGenerationResult;
import java.math.BigDecimal;
import java.util.Map;
import java.util.List;
import com.stonewu.fusion.service.generation.job.GenerationSubmission;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.MediaResourceQueries;
import com.stonewu.fusion.service.media.model.MediaFacts;
import org.springframework.beans.factory.annotation.Autowired;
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

    @Autowired
    private MediaResourceQueries media;

    public void terminal(RemoteGenerationJob job, GenerationSubmission submission,
                         List<RemoteGenerationResult.Output> outputs) {
        var row = charges.find(job.id());
        if (row == null || row.getRateCardSnapshotJson() == null) {
            return;
        }
        // 某些协议用请求时长填充输出对象，不能将其视为原生实测用量。
        var facts = outputs.stream().map(output -> media.get(MediaReference.id(output.media()),
                submission.context().actor()).content()).toList();
        var durations = facts.stream().map(MediaFacts::durationMs).toList();
        BigDecimal quantity = BigDecimal.valueOf(facts.size());
        if (row.getSpecKey().endsWith("/second")) {
            quantity = durations.stream().anyMatch(s -> s == null || s <= 0) ? null
                    : BigDecimal.valueOf(durations.stream().mapToLong(Long::longValue).sum(), 3);
        }
        String id = job.providerTaskId() == null ? row.getProviderRequestId() : job.providerTaskId();
        charges.observe(job.id(), id, Map.of("count", facts.size(), "durationMs", durations,
                "width", facts.stream().map(MediaFacts::width).toList(),
                "height", facts.stream().map(MediaFacts::height).toList()), quantity);
    }

    public static void nativeId(String id) {
        var current = CURRENT.get();
        if (current != null && id != null && !id.isBlank()) {
            current.nativeId().set(id);
        }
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
        var request = new Request.Builder().url(url).header("Authorization", ProviderAuthorization.bearer(api)).build();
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
