package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.generation.AudioTask;
import com.stonewu.fusion.mapper.generation.AudioTaskMapper;
import com.stonewu.fusion.service.generation.audio.AudioTaskData;
import com.stonewu.fusion.service.generation.audio.AudioTaskService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

abstract class Wave8AudioSupport extends SupervisionWave72Support {
    @Autowired AudioTaskService audio;
    @Autowired AudioTaskMapper tasks;
    @Autowired ChargeLedgerService ledger;

    AudioTask sample(long api, String code, String format, String text) throws Exception {
        var model = AiModel.builder().apiConfigId(api).name(code).code(code).modelType(4).status(1)
                .config(mapper.writeValueAsString(Map.of("outputFormat", format, "language", "zh-CN"))).build();
        if ("拒绝".equals(text)) {
            model = models.selectOne(Wrappers.<AiModel>lambdaQuery().eq(AiModel::getApiConfigId, api)
                    .eq(AiModel::getCode, code));
        } else {
            models.insert(model);
        }
        var input = new AudioTaskData.Input(text, List.of(), "narrator", new BigDecimal("1.2"), "happy", null, null);
        var job = audio.create(new AudioTaskData.Create(model.getId(), UUID.randomUUID().toString(), input,
                f.project(), null, null), actor);
        boolean failed = "拒绝".equals(text);
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            var task = tasks.selectById(job.id());
            assertThat(task.getState()).as(task.getErrorMessage()).isEqualTo(failed ? "FAILED" : "COMPLETED");
            if (!failed) {
                assertThat(task.getResultJson()).contains("media://");
                assertThat(ledger.find(job.id()).getStatus()).isEqualTo(ChargeLedgerService.ACCRUED);
                assertThat(ledger.find(job.id()).getRawUsageJson()).contains("usage_characters");
            }
        });
        return tasks.selectById(job.id());
    }
}
