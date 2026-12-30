package com.stonewu.fusion.service.supervision.season;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonBatchRunEntity;
import com.stonewu.fusion.mapper.supervision.phase2b.EventOutboxMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonBatchRunMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class SeasonChanges {
    private final ReactiveEventOutboxService events;
    private final EventOutboxMapper outbox;
    private final SeasonBatchRunMapper batches;
    private final CanvasJson json;

    void emit(SeasonBatchRunEntity batch, Map<String, Object> delta) {
        events.publishEvent(batch.getProjectId(), batch.getProductionRunId(), Phase2bEventTypes.RUN_STAGE_UPDATED,
                "seasonBatch", batch.getId(), delta);
    }

    public ObjectNode read(long project, long run, long cursor, int limit, int wait) {
        MediaIoBoundary.requireOutsideTransaction();
        if (cursor < 0 || limit < 1 || limit > 100 || wait < 0 || wait > 15) {
            throw SupervisionException.invalid("请检查游标、条数与等待秒数");
        }
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(wait);
        var batch = batches.selectOne(Wrappers.<SeasonBatchRunEntity>lambdaQuery()
                .eq(SeasonBatchRunEntity::getProjectId, project).eq(SeasonBatchRunEntity::getProductionRunId, run)
                .isNotNull(SeasonBatchRunEntity::getPlanHash));
        if (batch == null) {
            throw SupervisionException.notFound("季计划不存在");
        }
        long collectUntil = 0;
        while (true) {
            var page = outbox.selectList(Wrappers.<EventOutboxEntity>lambdaQuery()
                    .eq(EventOutboxEntity::getProjectId, project).eq(EventOutboxEntity::getAggregateKind, "seasonBatch")
                    .eq(EventOutboxEntity::getAggregateId, batch.getId()).gt(EventOutboxEntity::getId, cursor)
                    .orderByAsc(EventOutboxEntity::getId).last("LIMIT " + (limit + 1)));
            long left = until - System.nanoTime();
            if (!page.isEmpty() && collectUntil == 0) {
                collectUntil = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
            }
            if (page.size() >= limit || collectUntil != 0 && System.nanoTime() >= collectUntil
                    || left <= 0 || !"RUNNING".equals(batch.getStatus())) {
                var deltas = page.stream().limit(limit).map(e ->
                        json.read(e.getPayloadJson(), ObjectNode.class).put("cursor", e.getId())).toList();
                return json.object(Map.of("deltas", deltas, "hasMore", page.size() > limit,
                        "nextCursor", deltas.isEmpty() ? cursor : deltas.getLast().get("cursor").longValue(),
                        "status", batches.selectById(batch.getId()).getStatus()));
            }
            try {
                TimeUnit.NANOSECONDS.sleep(Math.min(TimeUnit.MILLISECONDS.toNanos(250), left));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw SupervisionException.invalid("等待已中断，请沿用上次游标");
            }
        }
    }
}
