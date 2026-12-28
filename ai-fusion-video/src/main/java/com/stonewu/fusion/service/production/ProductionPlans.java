package com.stonewu.fusion.service.production;

import com.stonewu.fusion.entity.generation.VideoTask;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.stonewu.fusion.service.editor.EditorProtocol;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.service.generation.job.GenerationJobCommands;
import com.stonewu.fusion.service.generation.job.GenerationJobRepository;
import com.stonewu.fusion.service.generation.job.GenerationSubmissionService;
import com.stonewu.fusion.service.generation.review.GenerationContentReview;
import com.stonewu.fusion.service.generation.review.GenerationReviewAdmission;
import com.stonewu.fusion.service.generation.review.GenerationReviewModels;
import com.stonewu.fusion.service.generation.job.GenerationSubmission;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.ZoneOffset;
import java.util.*;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;
import static com.stonewu.fusion.service.production.ProductionProtocol.*;
import static com.stonewu.fusion.service.production.ProductionStore.*;

@Component
@RequiredArgsConstructor
public class ProductionPlans {
    @Autowired
    private ArtifactProvenance provenance;
    @Autowired
    private ChargeLedgerService charges;

    private final ProductionStore db;
    private final ProductionScenes scenes;
    private final ProductionInbox inbox;
    private final ProductionStages stages;
    private final H3Workflows workflows;
    private final GenerationSubmissionService submissions;
    private final GenerationReviewAdmission reviews;
    private final GenerationReviewModels reviewModels;
    private final GenerationJobCommands jobs;
    private final GenerationJobRepository generation;
    private final TakeRepairs repairs;
    private final StudioAgents agents;
    private final H3References references;

    record Frozen(ProductionScenes.Scene scene, PlanRequest request, List<ObjectNode> ports,
                  String reviewDigest, List<String> warnings, Map<String, String> releases,
                  @JsonInclude(JsonInclude.Include.NON_NULL) String boardApproval,
                  @JsonInclude(JsonInclude.Include.NON_NULL) PrevisReferences.Link previs,
                  Map<Long, String> signedRoutes) {
        // 批次和镜头签名只取自已确认的冻结快照，执行方不得在消费时替换。
        void bindTargets(VideoTask task) {
            var versions = new LinkedHashMap<Long, Integer>();
            for (var shot : request.shots()) {
                versions.put(positiveId(shot.shot().id()), shot.shot().version());
            }
            if (request.productionRunId() != null) {
                task.setProductionRunId(positiveId(request.productionRunId()));
                task.setRunEpoch(request.runEpoch());
            }
            task.setProductionShots(versions);
            task.setSignedRoutes(signedRoutes);
        }
    }

    record Take(Version plan, ProductionScenes.Scene scene, Source original, String publicTaskId,
                TakeRepairs.Plan repair, Segment segment,
                @JsonInclude(JsonInclude.Include.NON_NULL) PrevisReferences.Link previs) {
    }

    public Object previsOptions(Scope s, Version scene, String before) {
        db.access.project(s, true);
        return db.previs.options(s, scenes.snapshot(s, scene), before);
    }

    public Object capabilities(Scope s) {
        db.access.project(s, true);
        return Map.of("models", workflows.catalog());
    }

    public Object reviewOptions(Scope s) {
        db.access.project(s, true);
        return Map.of("items", reviewModels.options(GenerationKind.VIDEO).stream()
                .map(item -> Map.of("value", Long.toString(item.id()), "label", item.name())).toList());
    }

    private GenerationContentReview.Selection review(Scope s, PlanRequest request) {
        if (request.reviewModelId() == null) {
            return null;
        }
        var settings = db.json.object(Map.of("场次版本", request.scene(), "生成时长秒", request.durationSeconds(),
                "画幅", request.aspectRatio(), "声音意图", request.soundIntent()));
        var segment = request.segment();
        if (segment == null) {
            var intervals = settings.putArray("计划镜头毫秒区间");
            request.shots().forEach(shot -> intervals.add(db.json.object(shot)));
        } else {
            settings.put("原片替换入帧", segment.start()).put("原片替换出帧不含", segment.end());
            settings.set("分段版本", db.json.object(segment.cutMap()));
        }
        return new GenerationContentReview.Selection(positiveId(request.reviewModelId()), null, null,
                new GenerationContentReview.TakeScope(s.project(), settings));
    }

    // 受管的动作与视图素材不能借用另一场或另一修订的审批记录。
    private void checkMaterials(Scope s, PlanRequest request, PrevisReferences.Link previs) {
        var media = request.inputs().stream().map(input -> input.media().mediaId()).toList();
        for (var entry : db.entries.approvedReferences(s.project(), media)) {
            var output = db.json.read(entry.getResultJson(), Source.class);
            var required = H3References.link(db, entry, output);
            if (required != null && !required.equals(previs)
                    || request.inputs().stream().noneMatch(input -> output.equals(input.media()))) {
                throw conflict("请关联参考素材对应的共享锁时预演修订，或重新选择素材");
            }
        }
    }

    // 只向工作流传一个已入库文件。裁区是这个文件的制作来源，并非要求工作流再次裁剪。
    private void freezeImages(Scope s, List<Input> inputs, List<ObjectNode> ports) {
        var images = inputs.stream().filter(item -> item.kind().equals("IMAGE"))
                .map(item -> item.media().mediaId()).distinct().toList();
        var choices = inbox.appearances(s, images);
        var origins = new HashMap<String, Artwork.Origin>();
        for (var job : db.entries.artInputs(s.project(), images)) {
            if (job.slot() != 1 || !"PUBLISHED".equals(job.state())) {
                throw conflict("请先核对美术导出并发布造型，再选择已发布的图片");
            }
            if (job.origin() == null) {
                throw conflict("此图片缺少裁区记录，请从原工程重新导出并发布");
            }
            var origin = db.json.read(job.origin(), Artwork.Origin.class);
            if (!job.digest().equals(db.json.hash(origin)) || origins.put(job.mediaId(), origin) != null) {
                throw conflict("图片来源不一致，请核对发布记录");
            }
        }
        for (var input : inputs) {
            String id = input.media().mediaId();
            var origin = origins.get(id);
            var port = ports.get(input.order() - 1);
            if (origin != null) {
                if (!origin.output().equals(input.media()) || input.assetItem() == null
                        || !origin.itemId().equals(input.assetItem().id())) {
                    throw conflict("请选择与美术发布记录一致的造型");
                }
                port.set("origin", db.json.object(origin));
            }
            var item = input.assetItem();
            if (item != null) {
                var selected = choices.getOrDefault(id, List.of()).stream()
                        .filter(row -> row.itemId().equals(item.id()) && row.itemVersion() == item.version())
                        .findFirst().orElseThrow(() -> conflict("请重新选择与图片一致的造型版本"));
                port.set("appearance", db.json.object(selected));
            }
        }
    }

    private Frozen check(Scope s, PlanRequest request, H3Workflows.Active active,
                         Map<Integer, H3References.Frames> measures) {
        var scene = scenes.snapshot(s, request.scene());
        if (!scene.scriptRevisionId().equals(request.scriptRevisionId()) || !scene.shots().equals(request.shots())) {
            throw conflict("场次或镜头发生变化，请重新核对");
        }
        var targets = request.segment() == null ? scene.digests().keySet()
                : repairs.checkSegment(s, scene, request, true);
        var releases = SelectionStages.gate(db, s, targets, false);
        if (request.segment() == null && scene.shots().getLast().endMs() != request.durationSeconds() * 1000) {
            throw invalid("各镜头总时长须与整场生成时长一致");
        }
        var previs = db.previs.freeze(s, scene, request.previsRevisionId());
        checkMaterials(s, request, previs);
        for (var input : request.inputs()) {
            db.verify(s, input.media(), input.kind());
        }
        var ports = workflows.ports(active, request, measures);
        freezeImages(s, request.inputs(), ports);
        workflows.task(s.project(), active, request);
        var review = reviews.freeze(review(s, request), GenerationKind.VIDEO, request.prompt(), true, s.project(), s.actor());
        var warnings = new ArrayList<String>();
        if (request.segment() != null) {
            warnings.add("只生成本段候选。试剪时需核对回片尺寸、帧率和取用范围，保留原片声音");
        }
        if (ports.stream().anyMatch(p -> p.has("effectiveFrames"))) {
            warnings.add("视频参考从第 0 帧开始取用，请核对各槽位的有效范围和关键动作");
        }
        return new Frozen(scene, request, ports, db.json.hash(review), warnings, releases, stages.board(s), previs,
                submissions.routeDigests(s.project(), request.shots().stream()
                        .map(shot -> positiveId(shot.shot().id())).toList()));
    }

    public Object plan(Scope s, PlanRequest input) {
        db.access.project(s, true);
        var replay = db.commands.replay(s, "h3.plan", input);
        if (replay.isPresent()) {
            return replay.get();
        }
        var measures = input.inputs().stream().anyMatch(item -> item.kind().equals("VIDEO"))
                ? references.inspect(s, input) : Map.<Integer, H3References.Frames>of();
        return db.commands.write(s, "h3.plan", input, () -> db.access.project(s, true), () -> previewPlan(s, input, measures));
    }

    public Object retrySegment(Scope s, Version failed) {
        return db.commands.write(s, "segment.retry", failed, () -> db.access.project(s, true), () -> {
            var row = db.current(s, "SEGMENT", failed);
            var take = db.read(row, Take.class);
            var original = db.get(s, "PLAN", take.plan().id());
            var previous = db.read(original, Frozen.class);
            var request = previous.request().retry(failed);
            var result = db.json.object(previewPlan(s, request, measurements(previous)));
            result.set("request", db.json.object(request));
            return result;
        });
    }

    private Map<Integer, H3References.Frames> measurements(Frozen plan) {
        var measured = new HashMap<Integer, H3References.Frames>();
        for (var port : plan.ports()) {
            if (port.has("measurement")) {
                measured.put(port.required("slot").asInt(),
                        db.json.read(port.get("measurement").toString(), H3References.Frames.class));
            }
        }
        return measured;
    }

    private Object previewPlan(Scope s, PlanRequest input, Map<Integer, H3References.Frames> measures) {
        var frozen = check(s, input, workflows.resolve(positiveId(input.workflow().modelId())), measures);
        var row = db.draft(s, "PLAN", input.scene().id(), "PREVIEW", frozen);
        row.setExpiresAt(now().plusMinutes(10));
        row.setResultJson(db.json.write(Map.of("receipt", id())));
        db.insert(row);
        input.inputs().forEach(i -> db.pin(row, i.media(), i.order()));
        return preview(row, frozen);
    }

    private Object preview(ProductionEntry row, Frozen frozen) {
        var result = db.json.object(Map.of("plan", new Version(row.getId(), row.getSequenceNo()), "snapshotDigest", row.getDigest(),
                "previewReceipt", db.json.read(row.getResultJson(), ObjectNode.class).required("receipt").asText(),
                "expiresAt", row.getExpiresAt().toInstant(ZoneOffset.UTC).toString(),
                "compiledPrompt", frozen.request().prompt(), "portMap", frozen.ports(),
                "warnings", frozen.warnings(), "billableUnits", 1));
        if (frozen.previs() != null) {
            result.set("previs", db.json.object(frozen.previs()));
        }
        return result;
    }

    static String status(ProductionEntry row) {
        String state = row.getStateCode();
        return Set.of("PREVIEW", "AUTHORIZED").contains(state) && !row.getExpiresAt().isAfter(now()) ? "EXPIRED" : state;
    }

    private ProductionEntry owned(Scope s, String id) {
        db.access.project(s, true);
        var row = db.get(s, "PLAN", id);
        if (row.getActorId() != s.user() || !Objects.equals(row.getTeamId(), s.actor().teamId())) {
            throw denied();
        }
        return row;
    }

    public Object status(Scope s, String id) {
        return Map.of("state", status(owned(s, id)));
    }

    public Object resume(Scope s, String id) {
        var row = owned(s, id);
        if (!Set.of("PREVIEW", "AUTHORIZED").contains(status(row))) {
            throw conflict("此计划已过期或已提交，请重新预检");
        }
        var frozen = db.read(row, Frozen.class);
        var result = db.json.object(preview(row, frozen));
        result.set("request", db.json.object(frozen.request()));
        if (row.getStateCode().equals("AUTHORIZED")) {
            if (delegate(row) == null) {
                result.put("grantId", row.getGrantId());
            } else {
                result.put("delegateCredentialId", delegate(row));
            }
        }
        return result;
    }

    private ProductionEntry require(Scope s, Version version, String digest, String state) {
        var row = db.get(s, "PLAN", version.id());
        if (row.getActorId() != s.user() || !Objects.equals(row.getTeamId(), s.actor().teamId())) {
            throw denied();
        }
        if (!row.getStateCode().equals(state) || !row.getSequenceNo().equals(version.version())
                || !row.getDigest().equals(digest) || !row.getExpiresAt().isAfter(now())
                || !row.getProjectEpoch().equals(db.access.project(s, true).getEpoch())) {
            throw conflict("预检或授权已失效，请重新预检");
        }
        return row;
    }

    private H3Workflows.Active recheck(Scope s, ProductionEntry row, Frozen frozen) {
        var active = workflows.resolve(positiveId(frozen.request().workflow().modelId()));
        if (!db.json.hash(check(s, frozen.request(), active, measurements(frozen))).equals(row.getDigest())) {
            throw conflict("生成参数已发生变化，请重新预检");
        }
        return active;
    }

    private void verifyApproval(Scope s, ProductionEntry plan, Frozen frozen) {
        var approval = db.json.read(plan.getResultJson(), ObjectNode.class).path("stageApproval").textValue();
        if (!Objects.equals(approval, stages.planApproval(s, plan, frozen))) {
            throw conflict("计划已重新审核，请重新预检和授权");
        }
    }

    private String delegate(ProductionEntry row) {
        return db.json.read(row.getResultJson(), ObjectNode.class).path("delegateCredentialId").textValue();
    }

    private void requireActor(Scope s, String credential) {
        db.access.project(s, true);
        if (credential != null) {
            agents.credential(s, credential);
        }
    }

    public Object confirm(Scope s, Preview input) {
        var credential = input.delegateCredentialId();
        return db.commands.write(s, "h3.confirm", input, () -> requireActor(s, credential), () -> {
            var row = require(s, input.plan(), input.snapshotDigest(), "PREVIEW");
            var frozen = db.read(row, Frozen.class);
            if (!db.json.read(row.getResultJson(), ObjectNode.class).required("receipt").asText().equals(input.previewReceipt())
                    || !input.acknowledgeWarnings() && !frozen.warnings().isEmpty()) {
                throw invalid("请核对预检回执和注意事项");
            }
            recheck(s, row, frozen);
            String approval = stages.planApproval(s, row, frozen);
            if (approval != null) {
                var approved = db.json.read(row.getResultJson(), ObjectNode.class);
                row.setResultJson(db.json.write(approved.put("stageApproval", approval)));
            }
            row.setGrantId(id());
            if (credential != null) {
                var details = db.json.read(row.getResultJson(), ObjectNode.class);
                row.setResultJson(db.json.write(details.put("delegateCredentialId", credential)));
                db.move(row, "AUTHORIZED");
                return Map.of("plan", input.plan(), "snapshotDigest", row.getDigest(), "delegateCredentialId", credential,
                        "expiresAt", row.getExpiresAt().toInstant(ZoneOffset.UTC).toString());
            }
            db.move(row, "AUTHORIZED");
            return Map.of("plan", input.plan(), "snapshotDigest", row.getDigest(), "grantId", row.getGrantId(),
                    "expiresAt", row.getExpiresAt().toInstant(ZoneOffset.UTC).toString());
        });
    }

    public Object revoke(Scope s, Version input) {
        return db.commands.write(s, "h3.revoke", input, () -> db.access.project(s, true), () -> {
            var row = db.get(s, "PLAN", input.id());
            if (!row.getSequenceNo().equals(input.version()) || !"AUTHORIZED".equals(row.getStateCode())
                    || row.getActorId() != s.user() || !Objects.equals(row.getTeamId(), s.actor().teamId())) {
                throw conflict("授权已变更，请核对当前计划");
            }
            db.move(row, "REVOKED");
            return receipt(row);
        });
    }

    public Object submit(Scope s, Submit input) {
        return consume(s, input.plan(), input.snapshotDigest(), input.grantId(), null, input);
    }

    public Object execute(Scope s, Version plan, String digest, String credentialId) {
        return consume(s, plan, digest, null, credentialId, List.of(plan, digest, credentialId));
    }

    private Object consume(Scope s, Version plan, String digest, String grant, String credential, Object intent) {
        return db.commands.write(s, "h3.take", intent, () -> requireActor(s, credential), () -> {
            var row = require(s, plan, digest, "AUTHORIZED");
            if (!Objects.equals(delegate(row), credential)
                    || credential == null && !row.getGrantId().equals(grant)) {
                throw denied();
            }
            var frozen = db.read(row, Frozen.class);
            // 确认真实委托身份后，先复核整场。任何一镜不满足开拍要求都不能消费整场授权。
            submissions.requireProductionRoutes(s.project(), frozen.request().shots().stream()
                    .map(shot -> positiveId(shot.shot().id())).toList(), frozen.signedRoutes());
            var active = recheck(s, row, frozen);
            verifyApproval(s, row, frozen);
            db.move(row, "CONSUMED");
            var task = workflows.task(s.project(), active, frozen.request());
            frozen.bindTargets(task);
            var result = submissions.videoFrozen(task, "production:" + row.getId(),
                    ResourceCommandContext.user(s.actor(), null), null, active.model(), active.apiHash(),
                    review(s, frozen.request()));
            if (!db.json.hash(result.contentReview()).equals(frozen.reviewDigest())) {
                throw conflict("审查模型或审查内容已变化，请重新预检");
            }
            var segment = frozen.request().segment();
            if (segment != null && segment.retryOf() != null) {
                db.move(db.current(s, "SEGMENT", segment.retryOf()), "RETRIED");
            }
            var take = db.draft(s, segment == null ? "TAKE" : "SEGMENT",
                    segment == null ? row.getSubjectId() : segment.takeId(), "QUEUED",
                    new Take(plan, frozen.scene(), null, result.publicTaskId(), null, segment, frozen.previs()));
            take.setSubmissionId(result.id());
            take.setLeaseUntil(now());
            return inbox.run(s, db.insert(take));
        });
    }

    // 仅在准备发出新请求时核验，不影响已受理结果的查询和入库。
    public void beforeSend(GenerationSubmission submission) {
        var row = db.entries.selectOne(Wrappers.<ProductionEntry>lambdaQuery()
                .eq(ProductionEntry::getSubmissionId, submission.id()));
        if (row == null) {
            db.editPolicy.requireGenerationEnabled(submission.projectId(), submission.kind());
            return;
        }
        var s = ProductionQueue.scope(row);
        if (submission.userId() != s.user() || !Objects.equals(submission.teamId(), s.actor().teamId())
                || !Objects.equals(submission.projectId(), row.getProjectId())
                || !Set.of("QUEUED", "RUNNING").contains(row.getStateCode())
                || !db.access.project(s, true).getEpoch().equals(row.getProjectEpoch())) {
            throw denied();
        }
        var take = db.read(row, Take.class);
        var plan = db.get(s, "PLAN", take.plan().id());
        var credential = delegate(plan);
        if (credential != null) {
            agents.credential(s, credential);
        }
        var frozen = db.read(plan, Frozen.class);
        verifyApproval(s, plan, frozen);
        checkMaterials(s, frozen.request(), frozen.previs());
        var ports = frozen.ports().stream().map(ObjectNode::deepCopy).toList();
        ports.forEach(port -> port.remove(List.of("appearance", "origin")));
        freezeImages(s, frozen.request().inputs(), ports);
        if (!db.json.hash(ports).equals(db.json.hash(frozen.ports()))) {
            throw conflict("造型或美术发布记录已更新，请重新预检");
        }
        var targets = take.segment() == null ? take.scene().digests().keySet()
                : repairs.checkSegment(s, take.scene(), frozen.request(), false);
        if (!SelectionStages.gate(db, s, targets, false).equals(frozen.releases())) {
            throw conflict("镜头已重新放行，请重新预检");
        }
        var current = workflows.resolve(submission.model().getId());
        if (!current.capability().workflow().equals(frozen.request().workflow())
                || !scenes.snapshot(s, frozen.request().scene()).equals(frozen.scene())) {
            throw conflict("场次或工作流已变化，请重新预检");
        }
    }

    public Object register(Scope s, ImportTake input) {
        return db.commands.write(s, "take.register", input, () -> db.access.project(s, true), () -> {
            var scene = scenes.snapshot(s, input.scene());
            var previs = db.previs.freeze(s, scene, input.previsRevisionId());
            db.verify(s, input.source(), "VIDEO");
            provenance.requireFinal(input.source().mediaId());
            var origin = db.insert(db.draft(s, "IMPORT", input.scene().id(), "REGISTERED", input));
            var take = db.draft(s, "TAKE", input.scene().id(), "INGESTING",
                    new Take(ref(origin), scene, input.source(), null, null, null, previs));
            take.setLeaseUntil(now());
            db.insert(take);
            db.pin(take, input.source(), 1);
            return inbox.run(s, take);
        });
    }

    public Object retryAnalysis(Scope s, Version take) {
        return db.commands.write(s, "take.analyze", take, () -> db.access.project(s, true), () -> {
            var row = db.checkVersion(db.candidate(s, take.id()), take);
            if (row.getActorId() != s.user() || !Objects.equals(row.getTeamId(), s.actor().teamId())) {
                throw denied();
            }
            if (!row.getStateCode().equals("ANALYSIS_FAILED")) {
                throw conflict("此候选无需重试分析");
            }
            if (row.getSubmissionId() == null) {
                db.verify(s, db.read(row, Take.class).original(), "VIDEO");
            }
            row.setLeaseUntil(now());
            row.setProjectEpoch(db.access.project(s, true).getEpoch());
            db.move(row, "INGESTING");
            return inbox.run(s, row);
        });
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Object recover(Scope s, RecoverTake input) {
        charges.lockDispatch();
        return db.commands.write(s, "take.recover", input, () -> db.access.project(s, true), () -> {
            var row = db.checkVersion(db.candidate(s, input.take().id()), input.take());
            if (row.getActorId() != s.user() || !Objects.equals(row.getTeamId(), s.actor().teamId())) {
                throw denied();
            }
            String expected = switch (input.action()) {
                case RECHECK -> "UNKNOWN_SUBMISSION";
                case RETRY_INGEST -> "INGEST_FAILED";
                case RECEIVE_LATE -> "LATE_RESULT";
            };
            if (!expected.equals(row.getStateCode()) || row.getSubmissionId() == null) {
                throw conflict("候选状态已变化，请刷新回片");
            }
            jobs.recoverVideo(row.getSubmissionId(), s.project(), s.actor(), input.jobRevision(), input.action());
            db.insert(db.draft(s, "TAKE_RECOVERY", row.getId(), expected, input));
            row.setLeaseUntil(now());
            db.move(row, expected.equals("UNKNOWN_SUBMISSION") ? "RUNNING" : "TRANSFERRING");
            return inbox.run(s, row);
        });
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Object cancel(Scope s, String id, EditorProtocol.Cancel input) {
        charges.lockDispatch();
        return db.commands.write(s, "take.cancel", List.of(id, input), () -> db.access.project(s, true), () -> {
            var row = db.checkVersion(db.candidate(s, id), new Version(id, input.expectedRevision()));
            if (row.getActorId() != s.user()) {
                db.access.manager(s);
            }
            if (!Set.of("RUNNING", "QUEUED", "INGESTING").contains(row.getStateCode())) {
                throw conflict("当前候选无法取消");
            }
            if (row.getSubmissionId() == null) {
                db.move(row, "CANCELLED");
            } else {
                var job = generation.submission(row.getSubmissionId());
                if (!jobs.cancel(GenerationKind.VIDEO, job.taskId(), s.actor())) {
                    throw conflict("任务已结束，请刷新回片");
                }
                db.move(row, "CANCEL_REQUESTED");
            }
            return inbox.run(s, row);
        });
    }
}
