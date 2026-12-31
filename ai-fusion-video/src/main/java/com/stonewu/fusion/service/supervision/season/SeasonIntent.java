package com.stonewu.fusion.service.supervision.season;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.supervision.EpisodeBudgetBucket;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonBatchRunEntity;
import com.stonewu.fusion.mapper.script.ScriptMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.supervision.EpisodeBudgetBucketMapper;
import com.stonewu.fusion.mapper.supervision.GlobalBudgetPolicyMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonBatchRunMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.kernel.EpisodeBudgets;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService.CreateOrGetRunRequest;
import com.stonewu.fusion.service.supervision.phase3b.*;
import com.stonewu.fusion.service.supervision.phase3b.SeasonBatchDagAndCircuitBreakerService.CreateBatchRequest;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.*;

@Service
@RequiredArgsConstructor
public class SeasonIntent {
    private final SeasonBatchRunMapper batches;
    private final ScriptMapper scripts;
    private final StoryboardMapper boards;
    private final AutonomyPolicyAndScreeningService policies;
    private final ModelTierCapabilityRouterService models;
    private final Phase3bOwnershipHelper ownership;
    private final EpisodeBudgets wallets;
    private final EpisodeBudgetBucketMapper buckets;
    private final GlobalBudgetPolicyMapper global;
    private final BudgetObservabilityService budgets;
    private final SeasonBatchDagAndCircuitBreakerService dag;
    private final ProductionRunRuntimeService runs;
    private final CanvasJson json;
    private final SeasonChanges changes;
    private final SeasonShotPlans shotPlans;
    private final ObjectProvider<SeasonProvider> provider;

    public record Request(long scriptRef, String policyRef, int cap, String deadline, String idempotencyKey) {
        long expires() {
            try {
                return Instant.parse(deadline).getEpochSecond();
            } catch (DateTimeParseException invalid) {
                throw SupervisionException.invalid("请提供含时区的截止时间");
            }
        }
    }

    record Context(ExecutionPrincipal principal, Request request, Map<Integer, String> episodeDigests,
                   Map<String, Long> modelIds, Set<Long> localShots) {
    }

    record Quote(long total, Map<Integer, Integer> allocations, Map<Integer, Long> estimates) {
    }

    record Plan(String planHash, Quote quote, List<String> blockers, long cursor, Context context) {
    }

    public ObjectNode check(long project, ExecutionPrincipal principal, Request request) {
        var plan = plan(project, principal, request);
        return json.object(Map.of("planHash", plan.planHash(), "quote", plan.quote(),
                "blockers", plan.blockers(), "cursor", plan.cursor()));
    }

    private Plan plan(long project, ExecutionPrincipal principal, Request request) {
        var blockers = new ArrayList<String>();
        if (request.expires() <= batches.databaseSeconds()) {
            blockers.add("截止时间已过，请延长排期");
        }
        var script = scripts.selectById(request.scriptRef());
        if (script == null || !Objects.equals(script.getProjectId(), project)) {
            throw SupervisionException.notFound("请选择当前项目的剧本");
        }
        var policy = policies.getPolicy(project);
        if (!policy.enabled() || !policy.profileMode().equals(request.policyRef())
                && !request.policyRef().equals(Objects.toString(policy.id(), ""))) {
            blockers.add("请启用并选择当前项目的自治策略");
        }
        var profiles = models.listProfiles(project).stream().filter(p -> p.enabled())
                .sorted(Comparator.comparing(p -> p.id())).toList();
        if (profiles.isEmpty()) {
            blockers.add("请配置可用的生成模型");
        }
        var episodes = ownership.findProjectStoryboardEpisodes(project);
        var costs = budgets.snapshot(project);
        var estimates = new TreeMap<Integer, Long>();
        var digests = new TreeMap<Integer, String>();
        var allocations = new TreeMap<Integer, Integer>();
        var inputs = new TreeMap<Long, SeasonShotPlans.Input>();
        var localShots = new TreeSet<Long>();
        int shots = 0;
        for (var episode : episodes) {
            int number = episode.getEpisodeNumber();
            if (number <= 0 || estimates.containsKey(number)
                    || !Objects.equals(boards.selectById(episode.getStoryboardId()).getScriptId(), request.scriptRef())) {
                blockers.add("请核对剧本关联及重复集号 " + number);
                continue;
            }
            blockers.addAll(provider.getObject().storyBlockers(project, request.scriptRef(), episode));
            var items = ownership.findProjectStoryboardItemsByEpisode(project, episode.getId());
            if (items.isEmpty()) {
                blockers.add("请补充分镜，第 " + number + " 集");
            }
            shots += items.size();
            digests.put(number, json.hash(List.of(episode, items)));
            inputs.putAll(shotPlans.load(project, items));
            long estimate = 0;
            for (var shot : items) {
                var input = inputs.get(shot.getId());
                String location = "第 " + number + " 集镜头 " + shot.getId() + " ";
                input.problems().forEach(problem -> blockers.add(location + problem));
                if (shot.getStoryboardSceneId() == null) {
                    blockers.add(location + "请关联场次");
                }
                if (shot.getDuration() == null || shot.getDuration().signum() <= 0) {
                    blockers.add(location + "请填写大于零的时长");
                }
                if (input.first() == null) {
                    estimate += costs.imageUnitCost();
                    if (shot.getFirstFramePrompt() == null || shot.getFirstFramePrompt().isBlank()) {
                        blockers.add(location + "请补齐首帧提示词");
                    }
                }
                if (input.local()) {
                    localShots.add(shot.getId());
                } else {
                    // 正式拍摄总是重新提交云视频，已有成片不能抵扣本次费用。
                    estimate += costs.videoUnitCost();
                    if (input.last() == null) {
                        estimate += costs.imageUnitCost();
                        if (shot.getLastFramePrompt() == null || shot.getLastFramePrompt().isBlank()) {
                            blockers.add(location + "请补齐尾帧提示词");
                        }
                    }
                }
                if (shot.getDialogue() != null && !shot.getDialogue().isBlank()) {
                    estimate += 2L * costs.audioQuoteUpperBound();
                }
            }
            estimates.put(number, estimate);
            int allocation = request.cap() / episodes.size()
                    + (allocations.size() < request.cap() % episodes.size() ? 1 : 0);
            allocations.put(number, allocation);
            if (allocation < estimate) {
                blockers.add("第 " + number + " 集预算超限，预计 " + estimate + "，可用 " + allocation + "，请调整预算或镜头路由");
            }
        }
        if (!localShots.isEmpty() && profiles.stream().noneMatch(p -> SeasonShotPlans.STATIC.equals(p.generationMode()))) {
            blockers.add("静态运镜镜头 " + localShots + " 缺少可用的 B 档模型画像，请启用 STATIC_25D_MOTION 或改用云视频");
        }
        if (episodes.size() > 100) {
            blockers.add("请将每批集数控制在 100 集内");
        }
        if (shots < 5) {
            blockers.add("请至少提供五个定调镜头");
        }
        var existing = buckets.selectList(Wrappers.<EpisodeBudgetBucket>lambdaQuery()
                .eq(EpisodeBudgetBucket::getProjectId, project).orderByAsc(EpisodeBudgetBucket::getId));
        long delta = request.cap();
        for (var row : existing) {
            var amount = allocations.get(row.getEpisodeNumber());
            if (amount != null) {
                delta -= row.getAllocatedUnits();
                if (amount - row.getConsumedUnits() < estimates.get(row.getEpisodeNumber())) {
                    blockers.add("第 " + row.getEpisodeNumber() + " 集已占用额度，请调整划拨");
                }
            }
        }
        var fleet = global.selectById(1L);
        if (wallets.allocated(project) + delta > (long) costs.remainingUnits() + wallets.spent(project)
                || fleet != null && fleet.getCommittedUnits() + delta > fleet.getMaxUnits()) {
            blockers.add("可划拨额度不足，请调整项目或全局预算");
        }
        var modelIds = provider.getObject().models();
        var vision = provider.getObject().visionVersion();
        if (vision == null) {
            blockers.add("请配置视觉质检模型");
        }
        if (!modelIds.keySet().containsAll(Set.of("IMAGE", "TTS", "VIDEO", "CHAT"))) {
            blockers.add("请配置默认图像、语音、视频与对话模型");
        }
        var context = new Context(principal, request, digests, modelIds, localShots);
        var quote = new Quote(estimates.values().stream().mapToLong(Long::longValue).sum(), allocations, estimates);
        var hash = json.hash(Arrays.asList(project, context, script, policy, profiles, inputs, quote, existing,
                costs.maxComputeUnits(), costs.consumedUnits(), fleet, vision));
        return new Plan(hash, quote, blockers, 0, context);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ObjectNode start(long project, ExecutionPrincipal principal, Request request, String planHash) {
        wallets.lockProject(project);
        String code = "season-" + json.hash(request.idempotencyKey());
        String intent = json.hash(List.of(request, principal, planHash));
        var existing = batches.selectOne(Wrappers.<SeasonBatchRunEntity>lambdaQuery()
                .eq(SeasonBatchRunEntity::getProjectId, project).eq(SeasonBatchRunEntity::getBatchCode, code));
        if (existing != null) {
            if (!intent.equals(existing.getIntentHash())) {
                throw new SupervisionException(409, "IDEMPOTENCY_CONFLICT", "请求参数已变更，请更换幂等键", Map.of());
            }
            return receipt(existing);
        }
        var plan = plan(project, principal, request);
        if (!plan.planHash().equals(planHash) || !plan.blockers().isEmpty()) {
            throw new SupervisionException(409, "PLAN_STALE", "请重新预检季计划",
                    Map.of("planHash", plan.planHash(), "blockers", plan.blockers()));
        }
        var numbers = List.copyOf(plan.quote().allocations().keySet());
        var batch = dag.createAndStartBatch(project, new CreateBatchRequest(code, "整季自主编排", numbers,
                10, request.cap(), policies.getPolicy(project).profileMode(), Map.of(), null));
        var run = runs.createOrGetRun(project, new CreateOrGetRunRequest("season-" + UUID.randomUUID(),
                "S" + batch.id(), null, null), principal.userId());
        var row = batches.selectById(batch.id());
        row.setProductionRunId(run.id());
        row.setPlanHash(planHash);
        row.setIntentJson(json.write(plan.context()));
        row.setIntentHash(intent);
        row.setDeadlineEpoch(request.expires());
        batches.updateById(row);
        changes.emit(row, Map.of("status", "RUNNING", "runId", run.id().toString()));
        return receipt(row);
    }

    private ObjectNode receipt(SeasonBatchRunEntity row) {
        return json.object(Map.of("runId", row.getProductionRunId().toString(), "batchId", row.getId().toString(),
                "cursor", 0, "planHash", row.getPlanHash()));
    }
}
