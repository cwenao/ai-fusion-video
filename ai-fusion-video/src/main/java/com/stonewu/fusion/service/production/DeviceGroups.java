package com.stonewu.fusion.service.production;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.execution.ExecutionRecoveryDecisionEntity;
import com.stonewu.fusion.entity.system.SystemConfig;
import com.stonewu.fusion.entity.generation.RemoteGenerationJobEntity;
import com.stonewu.fusion.mapper.production.DeviceGroupMapper.Place;
import com.stonewu.fusion.mapper.production.DeviceGroupMapper.Turn;
import com.stonewu.fusion.mapper.execution.ExecutionCoordinationMapper;
import com.stonewu.fusion.mapper.execution.ExecutionRecoveryDecisionMapper;
import com.stonewu.fusion.mapper.production.DeviceGroupMapper;
import com.stonewu.fusion.mapper.system.SystemConfigMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.system.SystemConfigService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.function.Function;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/** 两条领取路径都已持有 generation dispatch 行锁。沿用原作业持久许可和 owner/epoch。 */
@Component
public class DeviceGroups {
    private final DeviceGroupMapper mapper;
    private final Map<Long, String> byApi;
    private final Map<String, List<Long>> groups;

    private final SystemConfigMapper config;
    private final CanvasJson json;
    private final ExecutionCoordinationMapper coordination;
    private final ExecutionRecoveryDecisionMapper decisions;

    public DeviceGroups(DeviceGroupMapper mapper, Environment env, SystemConfigMapper config,
                        CanvasJson json, ExecutionCoordinationMapper coordination,
                        ExecutionRecoveryDecisionMapper decisions) {
        this.decisions = decisions;
        this.mapper = mapper;
        this.config = config;
        this.json = json;
        this.coordination = coordination;
        this.byApi = Binder.get(env).bind("app.production.device-groups", Bindable.mapOf(Long.class, String.class))
                .orElse(Map.of());
        byApi.forEach((api, group) -> {
            if (api < 1 || !group.matches("[A-Za-z0-9_-]{1,64}")) {
                throw new IllegalArgumentException("设备组需要正整数 API 编号和有效组名");
            }
        });
        this.groups = byApi.keySet().stream().collect(Collectors.groupingBy(byApi::get));
    }

    public String group(long api) {
        return byApi.get(api);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean blockedGeneration(String submission) {
        return !byApi.isEmpty() && occupied(mapper.api(submission));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean occupied(long api) {
        var group = byApi.get(api);
        return group != null && (mapper.occupied(groups.get(group)) || held(recent(group, 1)));
    }

    // 只调整同一设备组内尚未发出的项目任务。轮询、接管、取消、转存及未编组任务的位置保持不变。
    // 同一个项目在其他项目等待期间已发单，下一次参与排序时从最近一次提交时刻重新计算等待。
    @Transactional(propagation = Propagation.MANDATORY)
    public List<RemoteGenerationJobEntity> prioritize(List<RemoteGenerationJobEntity> candidates) {
        if (byApi.isEmpty() || candidates.size() < 2) {
            return candidates;
        }
        var ids = candidates.stream().filter(job -> job.getProjectId() != null && !job.getPermitHeld()
                        && !job.getCancelRequested() && "READY".equals(job.getState()) && "NEW".equals(job.getPhase()))
                .map(RemoteGenerationJobEntity::getId).toList();
        if (ids.size() < 2) {
            return candidates;
        }
        var places = mapper.places(ids).stream().filter(row -> group(row.apiId()) != null)
                .collect(Collectors.toMap(Place::id, Function.identity()));
        var positions = new HashMap<String, List<Integer>>();
        for (int i = 0; i < candidates.size(); i++) {
            var place = places.get(candidates.get(i).getId());
            if (place != null) {
                positions.computeIfAbsent(group(place.apiId()), key -> new ArrayList<>()).add(i);
            }
        }
        var ordered = new ArrayList<>(candidates);
        positions.forEach((group, slots) -> {
            var rows = slots.stream().map(candidates::get).map(job -> places.get(job.getId())).toList();
            var projects = rows.stream().map(Place::projectId).distinct().toList();
            if (projects.size() > 1) {
                var earliest = rows.stream().map(Place::queued).min(Comparator.naturalOrder()).orElseThrow();
                var turns = mapper.turns(groups.get(group), projects, earliest);
                var sorted = fairOrder(rows, turns);
                var jobs = slots.stream().map(candidates::get)
                        .collect(Collectors.toMap(RemoteGenerationJobEntity::getId, Function.identity()));
                for (int i = 0; i < slots.size(); i++) {
                    ordered.set(slots.get(i), jobs.get(sorted.get(i).id()));
                }
            }
        });
        return ordered;
    }

    static List<Place> fairOrder(List<Place> rows, List<Turn> turns) {
        var sent = turns.stream().collect(Collectors.toMap(Turn::projectId, Turn::sent));
        return rows.stream().sorted(Comparator.comparing((Place row) -> {
            var last = sent.get(row.projectId());
            return last != null && last.isAfter(row.queued()) ? last : row.queued();
        }).thenComparing(Place::queued)).toList();
    }

    public record Decision(@NotNull @Pattern(regexp = "[a-zA-Z0-9_-]{1,64}") String group,
                           @NotNull @Pattern(regexp = "[a-f0-9-]{36}") String requestId,
                           @NotNull @Pattern(regexp = "0|[1-9][0-9]{0,18}") String expected,
                           @NotNull Boolean hold, @NotBlank @Size(max = 500) String reason) {
    }

    record Event(Decision decision, long admin, String at, List<Long> apis) {
    }

    private List<Long> endpoints(String name) {
        var apis = groups.get(name);
        if (apis == null) {
            throw new BusinessException(400, "设备组已变更，请刷新");
        }
        return apis.stream().sorted().toList();
    }

    private String prefix(String group) {
        return SystemConfigService.DEVICE_EVENT_PREFIX + json.hash(group) + ":";
    }

    private List<SystemConfig> recent(String group, int count) {
        return config.selectList(Wrappers.<SystemConfig>lambdaQuery()
                .likeRight(SystemConfig::getConfigKey, prefix(group))
                .orderByDesc(SystemConfig::getId).last("LIMIT " + count));
    }

    private Event event(SystemConfig row) {
        return json.read(row.getConfigValue(), Event.class);
    }

    private boolean held(List<SystemConfig> events) {
        return !events.isEmpty() && event(events.getFirst()).decision().hold();
    }

    private String version(List<SystemConfig> events) {
        return events.isEmpty() ? "0" : events.getFirst().getId().toString();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Object board(String group, int page) {
        if (page < 1 || page > Integer.MAX_VALUE / 20) {
            throw new BusinessException(400, "设备队列页码无效");
        }
        var summary = new TreeMap<String, Boolean>();
        groups.forEach((key, apis) -> summary.put(key, mapper.occupied(apis) || held(recent(key, 1))));
        if (group.isEmpty()) {
            return Map.of("groups", summary);
        }
        var apis = endpoints(group);
        var events = recent(group, 10);
        var rows = mapper.queue(apis, (page - 1) * 20);
        return Map.of("groups", summary, "group", group, "apis", apis, "version", version(events),
                "external", held(events), "jobs", rows.stream().limit(20).toList(), "hasMore", rows.size() > 20,
                "events", events.stream().map(this::event).toList(), "confirmations", mapper.confirmations(group));
    }

    public record Evidence(@NotNull @Pattern(regexp = "[a-zA-Z0-9_-]{1,64}") String group,
                           @NotNull @Pattern(regexp = "GENERATION|COMFY_TEST") String kind,
                           @NotNull @Pattern(regexp = "[a-f0-9-]{36}") String jobId,
                           @NotNull @Pattern(regexp = "[a-f0-9-]{36}") String requestId,
                           @NotNull @PositiveOrZero Long revision, String attempt, String remote,
                           @NotBlank @Size(max = 500) String reason) {
    }

    public record Confirmation(String id, String jobId, long revision) {
    }

    // 只核实指定尝试不再占用物理设备。保留原任务未知状态和回片核对能力，不构造回执或替用户重试。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Confirmation confirm(long admin, Evidence input) {
        var apis = endpoints(input.group());
        coordination.lockGenerationDispatch();
        var digest = json.hash(List.of("device.confirm", input));
        var prior = decisions.lockRequest(admin, input.requestId());
        if (prior != null) {
            if (!digest.equals(prior.getRequestHash())) {
                throw new BusinessException(409, "该请求编号已用于其他操作");
            }
            return json.read(prior.getReceiptJson(), Confirmation.class);
        }
        var attempt = mapper.lockUncertain(input.kind(), input.jobId());
        if (attempt == null || !apis.contains(attempt.apiId()) || input.revision() != attempt.revision()
                || !Objects.equals(input.attempt(), attempt.attempt()) || !Objects.equals(input.remote(), attempt.remote())) {
            throw new BusinessException(409, "任务或远端尝试已变化，请刷新核对");
        }
        var id = UUID.randomUUID().toString();
        var receipt = new Confirmation(id, input.jobId(), input.revision());
        decisions.record(ExecutionRecoveryDecisionEntity.builder().id(id).adminUserId(admin).requestId(input.requestId())
                .requestHash(digest).executionKind("DEVICE_" + input.kind()).jobId(input.jobId())
                .expectedRevision(input.revision()).actorUserId(attempt.actor()).actorTeamId(attempt.team())
                .projectId(attempt.project()).factsJson(json.write(Map.of("group", input.group(), "attempt", attempt)))
                .note(input.reason()).receiptJson(json.write(receipt)).build());
        return receipt;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void reserveRecheck(String id, long revision, long api) {
        if (group(api) != null && mapper.confirmed(id, revision) && occupied(api)) {
            throw new BusinessException(409, "设备组已被其他任务占用，请稍后再核对回片");
        }
    }

    // 外部占用由管理员单独登记。与任务领取共用同一行锁，只影响新许可，绝不改动远端回执和任务状态。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Object decide(long admin, Decision input) {
        var apis = endpoints(input.group());
        coordination.lockGenerationDispatch();
        String key = prefix(input.group()) + input.requestId();
        var prior = config.selectOne(Wrappers.<SystemConfig>lambdaQuery().eq(SystemConfig::getConfigKey, key));
        if (prior != null) {
            var stored = event(prior);
            if (stored.admin() != admin || !stored.decision().equals(input)) {
                throw new BusinessException(409, "该请求编号已用于其他操作");
            }
            return Map.of("version", prior.getId().toString());
        }
        var last = recent(input.group(), 1);
        if (!version(last).equals(input.expected()) || held(last) == input.hold()) {
            throw new BusinessException(409, "外部占用已变化，请刷新后核对");
        }
        var event = new Event(input, admin, coordination.now().toInstant(ZoneOffset.UTC).toString(), apis);
        var row = SystemConfig.builder().configKey(key).configValue(json.write(event)).remark("设备组外部占用记录").build();
        config.insert(row);
        return Map.of("version", row.getId().toString());
    }
}
