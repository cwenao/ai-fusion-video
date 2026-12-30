package com.stonewu.fusion.service.supervision.kernel;

import org.springframework.transaction.annotation.Propagation;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.EpisodeBudgetBucket;
import com.stonewu.fusion.entity.supervision.ProjectBudgetEntity;
import com.stonewu.fusion.mapper.execution.ExecutionCoordinationMapper;
import com.stonewu.fusion.mapper.supervision.EpisodeBudgetBucketMapper;
import com.stonewu.fusion.mapper.supervision.GlobalBudgetPolicyMapper;
import com.stonewu.fusion.mapper.supervision.ProjectBudgetMapper;
import com.stonewu.fusion.service.supervision.SupervisionException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class EpisodeBudgets {
    private final EpisodeBudgetBucketMapper wallets;
    private final ProjectBudgetMapper projects;
    private final GlobalBudgetPolicyMapper global;
    private final ExecutionCoordinationMapper coordination;

    public void adjustGlobal(long delta) {
        if (delta != 0 && global.selectById(1L) != null && global.adjust(delta) != 1) {
            throw new SupervisionException(409, "GLOBAL_BUDGET_EXCEEDED", "全局预算不足，请调整划拨", Map.of());
        }
    }

    public static SupervisionException exceeded() {
        return new SupervisionException(409, "BUDGET_EXCEEDED", "分集或项目余额不足，请调整划拨", Map.of());
    }

    // 冷路径按绝对额度划拨，重放不会累加。预占、未知单和实扣余额均不可回收。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void allocate(long project, Map<Integer, Integer> limits) {
        allocateLocked(lockProject(project), limits);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public ProjectBudgetEntity lockProject(long project) {
        coordination.lockGenerationDispatch();
        projects.ensurePool(project);
        return projects.selectByProjectIdForUpdate(project);
    }

    // 调拨与建季共用同一入口锁序。已有批次须在项目预算之后、分集钱包之前锁定。
    @Transactional(propagation = Propagation.MANDATORY)
    public void allocateLocked(ProjectBudgetEntity pool, Map<Integer, Integer> limits) {
        long project = pool.getProjectId();
        var old = wallets.selectList(Wrappers.<EpisodeBudgetBucket>lambdaQuery()
                .eq(EpisodeBudgetBucket::getProjectId, project).orderByAsc(EpisodeBudgetBucket::getId)
                .last("FOR UPDATE"));
        long delta = 0;
        if (limits.values().stream().anyMatch(Objects::isNull)) {
            throw SupervisionException.invalid("请填写分集额度");
        }
        var changes = new TreeMap<>(limits);
        for (var row : old) {
            var next = changes.remove(row.getEpisodeNumber());
            if (next != null) {
                if (next < row.getConsumedUnits()) {
                    throw exceeded();
                }
                delta += next - Math.max(row.getAllocatedUnits(), row.getConsumedUnits());
                row.setAllocatedUnits(next);
                wallets.updateById(row);
            }
        }
        for (var entry : changes.entrySet()) {
            if (entry.getKey() <= 0 || entry.getValue() < 0) {
                throw SupervisionException.invalid("请检查集号与预算额度");
            }
            var row = new EpisodeBudgetBucket();
            row.setProjectId(project);
            row.setEpisodeNumber(entry.getKey());
            row.setAllocatedUnits(entry.getValue());
            wallets.insert(row);
            delta += entry.getValue();
        }
        requireCapacity(pool, pool.getMaxComputeUnits());
        adjustGlobal(delta);
    }

    public void requireCapacity(ProjectBudgetEntity pool, int max) {
        long allocated = wallets.allocated(pool.getProjectId());
        if (allocated > 0 && allocated + pool.getConsumedUnits() > max) {
            throw exceeded();
        }
    }

    public long allocated(long project) {
        return wallets.allocated(project);
    }

    public int spent(long project) {
        return wallets.spent(project);
    }

    public Long resolve(long project, Long run, List<Long> shots) {
        Long byRun = run == null ? null : wallets.forRun(project, run);
        if (shots.isEmpty()) {
            return byRun;
        }
        var ids = shots.stream().map(id -> wallets.forShot(project, id)).distinct().toList();
        if (ids.size() != 1 || byRun != null && !Objects.equals(ids.getFirst(), byRun)) {
            throw SupervisionException.invalid("请按分集分别提交生成任务");
        }
        return ids.getFirst();
    }

    public EpisodeBudgetBucket lock(long project, long id) {
        var row = wallets.selectOne(Wrappers.<EpisodeBudgetBucket>lambdaQuery()
                .eq(EpisodeBudgetBucket::getId, id).eq(EpisodeBudgetBucket::getProjectId, project).last("FOR UPDATE"));
        if (row == null) {
            throw exceeded();
        }
        return row;
    }

    public void requireSolvent(ProjectBudgetEntity pool) {
        if (wallets.overdrawn(pool.getProjectId(), (long) pool.getMaxComputeUnits() - pool.getConsumedUnits())
                || globalOverdrawn()) {
            throw exceeded();
        }
    }

    private boolean globalOverdrawn() {
        var policy = global.selectById(1L);
        return policy != null && policy.getCommittedUnits() > policy.getMaxUnits();
    }

    // 预占不能增加透支。迟到实扣后仍可释放此前未派出的预占。
    public void write(EpisodeBudgetBucket row, int total) {
        if (total < 0 || total > Math.max(row.getAllocatedUnits(), row.getConsumedUnits())) {
            throw exceeded();
        }
        postBucket(row, total);
    }

    // 划拨内核销不写全局行。超出划拨的部分已发生，按差额计入全局，补足划拨时不再重复占用。
    boolean postBucket(EpisodeBudgetBucket row, int total) {
        int limit = row.getAllocatedUnits();
        long delta = (long) Math.max(limit, total) - Math.max(limit, row.getConsumedUnits());
        row.setConsumedUnits(total);
        wallets.updateById(row);
        return postGlobal(delta) || total > limit;
    }

    boolean postGlobal(long delta) {
        if (delta == 0 || global.postActual(delta) == 0) {
            return false;
        }
        return delta > 0 && globalOverdrawn();
    }

    public void lockAll(long project) {
        projects.selectByProjectIdForUpdate(project);
        wallets.selectList(Wrappers.<EpisodeBudgetBucket>lambdaQuery().eq(EpisodeBudgetBucket::getProjectId, project)
                .orderByAsc(EpisodeBudgetBucket::getId).last("FOR UPDATE"));
    }
}
