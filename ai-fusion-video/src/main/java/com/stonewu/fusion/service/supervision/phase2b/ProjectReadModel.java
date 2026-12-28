package com.stonewu.fusion.service.supervision.phase2b;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionRunEntity;
import com.stonewu.fusion.mapper.supervision.phase2b.EventConsumerCursorMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.job.GenerationSnapshots;
import com.stonewu.fusion.service.supervision.FormalAdmissionService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.kernel.EpisodeScheduleCircuitBreakerService.Plan;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class ProjectReadModel {
    public static final List<String> PATHS = List.of("runs/snapshots", "admission/gaps",
            "budget-schedule/ledger", "events/cursors", "lineage-canon/summary");
    private final EventConsumerCursorMapper queries;
    private final ProductionRunMapper runs;
    private final RunEpochService epochs;
    private final FormalAdmissionService admission;
    private final GenerationSnapshots snapshots;
    private final CanvasJson json;

    public Map<String, Object> read(long project, String kind, Long run, long cursor, int limit) {
        if (!PATHS.contains(kind) || cursor < 0 || limit < 1 || limit > 100) {
            throw SupervisionException.invalid("资源路径或分页参数无效");
        }
        if (run != null && !runs.exists(Wrappers.<ProductionRunEntity>lambdaQuery()
                .eq(ProductionRunEntity::getProjectId, project).eq(ProductionRunEntity::getId, run))) {
            throw SupervisionException.notFound("批次不存在");
        }
        var result = new LinkedHashMap<String, Object>();
        result.put("projectId", Long.toString(project));
        if (kind.equals("admission/gaps")) {
            var ids = queries.shots(project, cursor, limit + 1);
            result.put("items", ids.stream().limit(limit).map(id -> admission.check(project, id)).toList());
            if (ids.size() > limit) {
                result.put("nextCursor", ids.get(limit - 1).toString());
            }
            return result;
        }
        var rows = queries.page(project, kind, run, cursor, limit + 1);
        long end = boundary(rows, limit);
        if (kind.equals("lineage-canon/summary")) {
            var canon = queries.page(project, "canon", null, cursor, limit + 1);
            var edges = queries.page(project, "edges", null, cursor, limit + 1);
            end = Math.min(end, Math.min(boundary(canon, limit), boundary(edges, limit)));
            result.put("edges", through(edges, end));
            result.put("canon", through(canon, end));
        }
        result.put("items", through(rows, end));
        if (end != Long.MAX_VALUE) {
            result.put("nextCursor", Long.toString(end));
        }
        if (kind.equals("runs/snapshots")) {
            result.put("watermarkEventId", queries.latest(project));
            result.put("generations", snapshots.list(project, run));
        }
        if (kind.equals("events/cursors")) {
            result.put("retentionMinEventId", queries.oldest(project));
            result.put("latestEventId", queries.latest(project));
        }
        if (kind.equals("budget-schedule/ledger")) {
            result.put("totals", queries.totals(project, run));
            var selected = runs.selectOne(Wrappers.<ProductionRunEntity>lambdaQuery()
                    .eq(ProductionRunEntity::getProjectId, project).eq(run != null, ProductionRunEntity::getId, run)
                    .isNotNull(ProductionRunEntity::getScheduleJson).orderByDesc(ProductionRunEntity::getId).last("LIMIT 1"));
            if (selected != null) {
                result.put("scheduleRunId", selected.getId().toString());
                var plan = json.read(selected.getScheduleJson(), Plan.class);
                result.put("deadline", plan.deadline());
                result.put("confidence", plan.confidence());
                result.put("forecast", epochs.forecast(project, selected.getId()));
            }
        }
        return result;
    }

    private long boundary(List<Map<String, Object>> rows, int limit) {
        return rows.size() > limit ? ((Number) rows.get(limit - 1).get("id")).longValue() : Long.MAX_VALUE;
    }

    private List<Map<String, Object>> through(List<Map<String, Object>> rows, long end) {
        return rows.stream().filter(row -> ((Number) row.get("id")).longValue() <= end).map(row -> {
            row.replaceAll((key, value) -> value != null && ("id".equals(key) || key.endsWith("Id"))
                    ? value.toString() : value);
            return row;
        }).toList();
    }

    public Map<String, Object> rebuild(long project) {
        long high = queries.latest(project);
        return Map.of("rebuiltCursorId", high, "watermarkEventId", high,
                "generations", snapshots.list(project, null), "runs", queries.page(project, "current", null, 0, Integer.MAX_VALUE),
                "admission", queries.shots(project, 0, Integer.MAX_VALUE).stream()
                        .map(id -> admission.check(project, id)).toList(),
                "ledger", queries.page(project, "budget-schedule/ledger", null, 0, Integer.MAX_VALUE),
                "totals", queries.totals(project, null),
                "inbox", queries.page(project, "inbox", null, 0, Integer.MAX_VALUE));
    }
}
