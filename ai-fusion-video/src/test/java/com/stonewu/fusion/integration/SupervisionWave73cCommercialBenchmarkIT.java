package com.stonewu.fusion.integration;

import java.time.Duration;
import org.awaitility.Awaitility;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import com.stonewu.fusion.service.supervision.SubtitleOcrVerifier;
import com.stonewu.fusion.service.supervision.AsrTranscriptVerifier;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.BusinessIntent;
import com.stonewu.fusion.mapper.supervision.BusinessIntentMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.ProviderBilling;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService.AdvanceStageRequest;
import org.junit.jupiter.api.Test;
import org.assertj.core.api.ThrowableAssert;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.HashSet;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.*;

class SupervisionWave73cCommercialBenchmarkIT extends Wave72cCommercialSupport {
    @MockitoSpyBean AsrTranscriptVerifier speech;
    @MockitoSpyBean SubtitleOcrVerifier captions;

    @Autowired ProviderBilling billing;
    @Autowired BusinessIntentMapper intents;
    @Autowired DeliverySnapshotService delivery;
    @Autowired ProductionRunRuntimeService runs;

    @Test
    void oneHundredIndependentIntentsAndOneAudition() throws Exception {
        speechRoutes();
        try (var client = new Wave71bClient.Jdk(port, credential)) {
            var j = new Wave71bJourney(client);
            j.prepare(frame, wave);
            speech(j, 28);
        }
        for (int index = 0; index < 35; index++) {
            for (boolean video : new boolean[]{true, false}) {
                String intent = (video ? "video-" : "image-") + index;
                String credentialValue = mcpCredentials.issue("all", new CanvasActor(actorId, null), intent,
                        McpProjectCredentials.READ_WRITE, 3600).token();
                try (var client = new Wave71bClient.Jdk(port, credentialValue)) {
                    var j = new Wave71bJourney(client);
                    String key = submit(j, intent, video);
                    // 回单由订单序号和模态决定，不引用动态预占价格。
                    int actual = (video ? 16 : 10) + index % 3 - 1;
                    invoices.put(key, actual);
                    var row = charges.find(key);
                    var api = configs.getById(models.selectById(video ? videoModel : imageModel).getApiConfigId());
                    if (index == 0 && video) {
                        int before = lookups.get();
                        timeoutKey = key;
                        verifyHold(j, key, () -> billing.verify(api, "{\"submissionBilling\":true}", key, true), actual);
                        assertThat(lookups.get()).isGreaterThan(before);
                    } else {
                        billing.verify(api, "{\"submissionBilling\":true}", key, false);
                        assertThat(charges.find(key).getStatus()).isEqualTo("SETTLED");
                        audit(key, video ? "VIDEO" : "IMAGE", actual, row.getQuoteUpperBound());
                    }
                    // 视频编排的模型调用另有预占，既不能漏计，也不能混入已实扣的媒体款。
                    // 媒体完成和并行编排回执可以交错，在有界窗口内等待全部原始对账断言同时成立。
                    Awaitility.await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                        var inference = charges.recent(row.getProjectId(), null).stream()
                                .filter(order -> !key.equals(order.getSubmissionKey())).toList();
                        if (video) {
                            assertThat(inference).isNotEmpty();
                        } else {
                            assertThat(inference).isEmpty();
                        }
                        assertThat(inference).allSatisfy(order -> {
                            assertThat(order.getModality()).isEqualTo("LLM");
                            assertThat(order.getStatus()).isEqualTo(ChargeLedgerService.ACCRUED);
                            assertThat(order.getActualUnits()).isNull();
                            assertThat(order.getAccruedUnits()).isOne();
                            assertThat(order.getProviderRequestId()).isNotBlank();
                        });
                        assertThat(budgets.getBudgetStatus(row.getProjectId()).consumedUnits())
                                .isEqualTo(actual + inference.size());
                    });
                }
            }
        }
        assertThat(videoSubmits.get()).isEqualTo(35);
        assertThat(orders).hasSize(101);
        assertThat(submissionKeys).containsExactlyInAnyOrderElementsOf(orders);
        summarize();
    }

    private String submit(Wave71bJourney j, String intent, boolean video) throws Exception {
        var tickets = j.prepare(frame, wave);
        if (!video) {
            String key = j.write("storyboard_frame_generate", Map.of("shotId", j.shot, "businessIntentKey", intent,
                    "expectedVersion", version(j), "purpose", "ANIMATIC_GUIDE_FRAME", "frameType", "first",
                    "imageModelId", imageModel, "productionRunId", j.run, "runEpoch", 1)).required("jobId").asText();
            assertThat(j.event("MEDIA_GENERATION_TERMINAL").required("mediaResourceIds").size()).isOne();
            return key;
        }
        for (var ticket : tickets) {
            sign(j.project, ticket);
        }
        expectedShot = j.shot;
        j.write("work_submit", Map.of("tool", "fusion_storyboard_video_generate", "businessIntentKey", intent,
                "arguments", Map.of("shotId", j.shot, "sceneId", j.scene, "orchestrationModelId", textModel,
                        "productionRunId", j.run, "runEpoch", 1)));
        assertThat(j.event("DISPATCH_PLAN_SETTLED").required("status").asText()).isEqualTo("ACCEPTED");
        assertThat(j.event("MEDIA_GENERATION_TERMINAL").required("terminalStatus").asText()).isEqualTo("SUCCEEDED");
        assertThat(j.event("MEDIA_GENERATION_TERMINAL").required("stage").asText()).isEqualTo("WRITEBACK");
        return charges.recent(Long.parseLong(j.project), null).getFirst().getSubmissionKey();
    }

    private void verifyHold(Wave71bJourney j, String key, Runnable timeout, int actual) throws Exception {
        long project = Long.parseLong(j.project);
        long episode = Long.parseLong(j.episode);
        long run = Long.parseLong(j.run);
        reviewDelivery(j.project, j.episode, j.run);
        RenderAwait.recognizeFixture(speech, captions, "再见");
        String media = publishMaster(j.project, j.episode, j.write("episode_master_render", Map.of("episodeId", j.episode, "width", 640, "height", 360,
                "fps", 24)).required("job")).required("masteredVideoMediaId").asText();
        assertThat(media).isNotBlank();
        var ticket = delivery.release(project, episode, media, null).ticket();
        var approval = new AdvanceStageRequest("FINAL_REVIEW_DELIVERY", "APPROVE", "reviewer", null, 1L);
        timeout.run();
        assertThat(charges.find(key).getStatus()).isEqualTo(ChargeLedgerService.UNKNOWN);
        frozen(() -> runs.advanceStage(project, run, approval, actorId, true));
        frozen(() -> delivery.release(project, episode, media, ticket));
        frozen(() -> delivery.publish(project, episode, ticket, null, media));
        frozen(() -> charges.settle(project, key, bill(key, actual)));
        timeoutKey = null;
        audit(key, "VIDEO", actual, 10);
        assertThat(charges.find(key).getReviewedBy()).isEqualTo(actorId);
        assertThat(delivery.release(project, episode, media, ticket).ticket()).isEqualTo(ticket);
        assertThat(runs.advanceStage(project, run, approval, actorId, true).status()).isEqualTo("COMPLETED");
    }

    private void frozen(ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOf(SupervisionException.class)
                .extracting("code", "errorCode").containsExactly(409, ChargeLedgerService.UNKNOWN);
    }

    static final class Totals {
        int count;
        long estimate;
        long actual;
        long absolute;

        void add(int quote, int debit) {
            count++;
            estimate += quote;
            actual += debit;
            absolute += Math.abs(quote - debit);
        }

        void report(String name) {
            System.out.printf("W73C LEDGER sandbox %s count=%d estimate=%d actual=%d absolute=%d error=%.8f%%%n",
                    name, count, estimate, actual, absolute, 100d * absolute / actual);
        }
    }

    private void summarize() {
        var accepted = intents.selectList(Wrappers.<BusinessIntent>lambdaQuery().eq(BusinessIntent::getStatus, "ACCEPTED"));
        assertThat(accepted).hasSize(100).extracting(BusinessIntent::getBusinessIntentKey).doesNotHaveDuplicates();
        var bills = new HashSet<String>();
        var groups = new TreeMap<String, Totals>();
        var total = new Totals();
        for (var key : orders) {
            var row = charges.find(key);
            assertThat(row.getStatus()).isEqualTo("SETTLED");
            assertThat(bills.add(row.getExternalBillingId())).isTrue();
            if (key.equals(audition)) {
                continue;
            }
            groups.computeIfAbsent(row.getModality(), ignored -> new Totals())
                    .add(row.getQuoteUpperBound(), row.getActualUnits());
            total.add(row.getQuoteUpperBound(), row.getActualUnits());
        }
        groups.forEach((name, data) -> data.report(name));
        total.report("ALL");
        assertThat(groups.get("VIDEO").count).isEqualTo(35);
        assertThat(groups.get("IMAGE").count).isEqualTo(35);
        assertThat(groups.get("AUDIO").count).isEqualTo(30);
        assertThat(total.actual).isPositive();
        assertThat(total.absolute * 10).isLessThanOrEqualTo(total.actual);
    }
}
