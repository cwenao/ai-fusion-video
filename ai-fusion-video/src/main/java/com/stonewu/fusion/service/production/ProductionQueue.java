package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.mapper.generation.VideoItemMapper;
import com.stonewu.fusion.mapper.system.UserMapper;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.generation.job.GenerationJobRepository;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.production.Artwork.Result;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.CancellationException;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.PROJECT;
import static com.stonewu.fusion.service.editor.EditorProtocol.denied;

@Component
@RequiredArgsConstructor
public class ProductionQueue {
    @Autowired
    private DeliverySnapshotService snapshots;

    private final ProductionStore db;
    private final ResourceReadRepository resources;
    private final UserMapper users;
    private final ChargeLedgerService charges;
    private final GenerationJobRepository jobs;
    private final VideoItemMapper videos;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ProductionEntry claim() {
        var row = db.entries.next();
        if (row == null) {
            return null;
        }
        db.entries.claim(row.getId());
        var claimed = db.entries.selectById(row.getId());
        if (OfflineJobs.KINDS.contains(claimed.getKindCode()) && claimed.getStateCode().equals("QUEUED")) {
            db.move(claimed, "RUNNING");
        }
        return claimed;
    }

    static Scope scope(ProductionEntry row) {
        return new Scope(row.getProjectId(), new CanvasActor(row.getActorId(), row.getTeamId()), null, null, null);
    }

    public void renew(ProductionEntry row) {
        var s = scope(row);
        // 已受理的生成任务在暂停写入后仍回原候选，发送新请求由 beforeSend 单独拦截。
        if (row.getSubmissionId() != null) {
            db.access.project(s, false);
        } else {
            var project = db.access.project(s, true);
            if (!project.getEpoch().equals(row.getProjectEpoch())) {
                throw denied();
            }
            if (OfflineJobs.KINDS.contains(row.getKindCode())) {
                String editor = switch (row.getKindCode()) {
                    case RegionTracking.KIND, H3References.KIND -> "fusion.cuts";
                    case OfflineJobs.INPAINT -> "fusion.art";
                    case OfflineJobs.KIND -> db.read(row, OfflineJobs.Frozen.class).input().tool() == LocalModelCatalog.Tool.STEM
                            ? "fusion.sound" : "fusion.art";
                    default -> throw denied();
                };
                db.access.installed(project, editor, "analysis.request");
            }
        }
        if (row.getKindCode().equals("EXPORT") || row.getKindCode().equals(PrevisMaterials.KIND)) {
            db.access.manager(s);
        }
        if (db.entries.renew(row) != 1) {
            throw new CancellationException();
        }
    }

    // 与安装变更、撤权和显式取消使用同一项目锁。只在状态提交时持锁，运行中的心跳不占用项目锁。
    private void lockPublication(ProductionEntry row) {
        // 媒体确认也要锁定用户，与分集合成统一按用户、项目、作业顺序加锁。
        if (users.lockEnabled(row.getActorId()) == null) {
            throw denied();
        }
        resources.require(PROJECT, row.getProjectId(), true);
        renew(row);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void admitOffline(ProductionEntry row, Source source, String kind) {
        lockPublication(row);
        db.verify(scope(row), source, kind);
        // 持有本作业行锁到入库状态提交。显式取消与进入不可取消阶段只会有一方成功。
        if (row.getStateCode().equals("RUNNING")) {
            var claimed = db.entries.selectById(row.getId());
            db.move(claimed, "INGESTING");
            row.setStateCode(claimed.getStateCode());
            row.setStateVer(claimed.getStateVer());
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MediaResource retainCandidate(ProductionEntry row, Supplier<MediaResource> register) {
        lockPublication(row);
        var file = register.get();
        var candidate = Source.from(file);
        db.verify(scope(row), candidate, "IMAGE");
        db.pin(row, candidate, 2);
        var partial = db.json.write(new Result(null, null, candidate));
        if (db.entries.update(null, Wrappers.<ProductionEntry>lambdaUpdate()
                .eq(ProductionEntry::getId, row.getId()).eq(ProductionEntry::getLeaseEpoch, row.getLeaseEpoch())
                .eq(ProductionEntry::getStateVer, row.getStateVer()).eq(ProductionEntry::getStateCode, "INGESTING")
                .isNull(ProductionEntry::getResultJson).set(ProductionEntry::getResultJson, partial)) != 1) {
            throw new CancellationException();
        }
        return file;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void tracked(ProductionEntry row, Object suggestion) {
        lockPublication(row);
        db.verify(scope(row), db.read(row, RegionTracking.Work.class).source(), "VIDEO");
        settle(row, "READY", db.json.write(suggestion), false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void noDetection(ProductionEntry row) {
        lockPublication(row);
        settle(row, "NO_DETECTION", null, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Source source(ProductionEntry row) {
        charges.lockDispatch();
        renew(row);
        if (row.getSubmissionId() == null) {
            return db.read(row, ProductionPlans.Take.class).original();
        }
        var job = jobs.jobs(row.getSubmissionId()).getFirst();
        if (job.state().equals("SUCCEEDED")) {
            var item = videos.selectById(job.itemId());
            if (charges.isolate(job.id(), item.getVideoUrl())) {
                settle(row, "LATE_RESULT", null, false);
                return null;
            }
            var file = db.media.forUpdate(MediaReference.id(item.getVideoUrl()), scope(row).actor());
            if (!row.getProjectId().equals(file.projectId())) {
                throw denied();
            }
            return Source.from(file);
        }
        String state = switch (job.state()) {
            case "FAILED" -> job.received() ? "INGEST_FAILED" : "FAILED";
            case "PARTIAL_FAILED" -> "FAILED";
            case "CANCELLED" -> job.received() ? "LATE_RESULT" : "CANCELLED";
            case "UNKNOWN_SUBMISSION", "NEEDS_REVIEW" -> job.state();
            default -> {
                if (job.cancelRequested()) {
                    yield "CANCEL_REQUESTED";
                }
                if ("INGESTING".equals(job.phase())) {
                    yield "TRANSFERRING";
                }
                yield "NEW".equals(job.phase()) ? "QUEUED" : "RUNNING";
            }
        };
        boolean poll = switch (state) {
            case "FAILED", "CANCELLED", "LATE_RESULT" -> false;
            default -> true;
        };
        settle(row, state, null, poll);
        return null;
    }

    // 只接收已完成探测和落盘的结果。租约、媒体就绪、保护引用和作业就绪同时提交。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MediaResource publish(ProductionEntry row, Supplier<MediaResource> register,
                                 String kind, Function<Source, Object> result) {
        charges.lockDispatch();
        lockPublication(row);
        var file = register.get();
        if ("EXPORT".equals(row.getKindCode())) {
            var delivery = db.read(row, ProductionTimelines.Delivery.class);
            if (!snapshots.validateArtifact(row.getProjectId(), Long.parseLong(row.getSubjectId()), delivery.ticket(),
                    delivery.request().manifestDigest(), file.id())) {
                settle(row, "LATE_RESULT", null, false);
                return file;
            }
        }
        var source = Source.from(file);
        bind(row, result.apply(source), source, kind);
        return file;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void finish(ProductionEntry row, Object result, Source source, String kind) {
        lockPublication(row);
        bind(row, result, source, kind);
    }

    private void bind(ProductionEntry row, Object result, Source source, String kind) {
        db.verify(scope(row), source, kind);
        if (!row.getKindCode().equals("TAKE") || db.read(row, ProductionPlans.Take.class).original() == null) {
            db.pin(row, source, 1);
        }
        if (result instanceof Artwork.Result art && art.candidate() != null) {
            db.verify(scope(row), art.candidate(), "IMAGE");
        }
        settle(row, "READY", db.json.write(result), false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void noSoftEdge(ProductionEntry row) {
        renew(row);
        settle(row, "NO_SOFT_EDGE", null, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void fail(ProductionEntry row) {
        // 上游明确失败由 source 结算。只有登记片和已有生成提交允许在原任务上重跑分析。
        boolean analysis = (row.getKindCode().equals("TAKE") || row.getKindCode().equals("SEGMENT"))
                && db.read(row, ProductionPlans.Take.class).repair() == null;
        var retained = row.getKindCode().equals(OfflineJobs.INPAINT)
                ? db.entries.selectById(row.getId()).getResultJson() : null;
        settle(row, analysis ? "ANALYSIS_FAILED" : "FAILED", retained, false);
    }

    private void settle(ProductionEntry row, String state, String result, boolean poll) {
        if (db.entries.settle(row, state, result, poll) != 1) {
            throw new CancellationException();
        }
        if (!row.getStateCode().equals(state)) {
            row.setStateVer(row.getStateVer() + 1);
            db.emit(row);
        }
    }
}
