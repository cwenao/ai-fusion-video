package com.stonewu.fusion.service.supervision.phase5a;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.Evidence;
import com.stonewu.fusion.entity.supervision.TargetLineageEntity;
import com.stonewu.fusion.entity.supervision.phase5a.RunDeltaReviewPacketEntity;
import com.stonewu.fusion.mapper.supervision.TargetLineageMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.CanonicalTargetKey;
import com.stonewu.fusion.service.supervision.MediaPrecheckService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static com.stonewu.fusion.service.supervision.phase5a.Phase5aOwnershipHelper.*;

@Component
@RequiredArgsConstructor
class ReviewEvidenceCompiler {
    private final Phase5aOwnershipHelper guard;
    private final Phase2bOwnershipValidator ownership;
    private final TargetGovernanceService governance;
    private final MediaPrecheckService checks;
    private final TargetLineageMapper lineage;
    private final CanvasJson json;

    Evidence compile(Long project, List<String> keys, List<RunDeltaReviewPacketEntity> history, RunDeltaReviewPacketEntity row) {
        check(keys != null && !keys.isEmpty() && keys.size() <= 500, "请选择 1 至 500 个复审对象");
        var previous = restore(history);
        var current = new TreeMap<String, ObjectNode>();
        var passed = new HashSet<String>();
        var blockers = new ArrayList<String>();
        for (String raw : keys) {
            CanonicalTargetKey.DirtyTargetRef ref;
            try {
                ref = CanonicalTargetKey.parse(raw);
            } catch (SupervisionException error) {
                throw new SupervisionException(400, "BAD_REQUEST", "请填写有效的复审对象类型和正整数编号", Map.of());
            }
            String key = ref.canonicalKey();
            check(!current.containsKey(key), "请移除重复的复审对象");
            var target = switch (ref.targetKind()) {
                case TargetKinds.SHOT -> guard.shot(project, ref.targetId());
                case TargetKinds.ASSET -> guard.asset(project, ref.targetId());
                case TargetKinds.STORYBOARD_EPISODE -> guard.episode(project, ref.targetId());
                case TargetKinds.STORYBOARD_SCENE -> ownership.findOwnedStoryboardScene(project, ref.targetId());
                case TargetKinds.SCRIPT_EPISODE -> ownership.findOwnedScriptEpisode(project, ref.targetId());
                case TargetKinds.SCRIPT_SCENE -> ownership.findOwnedScriptScene(project, ref.targetId());
                default -> throw SupervisionException.invalid("复审仅支持分集、场次、资产与镜头");
            };
            check(target != null, "复审对象不存在");
            var snapshot = json.object(target);
            var gov = governance.getSnapshot(project, ref.targetKind(), ref.targetId());
            var report = checks.getLatest(project, ref.targetKind(), ref.targetId());
            snapshot.put("governanceState", gov.state());
            snapshot.put("governanceVersion", gov.version());
            snapshot.put("precheckId", report == null ? null : report.id());
            boolean rejected = Set.of("DIRTY", "REJECTED", "PRECHECK_FAILED").contains(gov.state());
            if (!rejected && (report == null || report.passed())
                    && (Set.of("APPROVED", "LOCKED").contains(gov.state()) || report != null)) {
                passed.add(key);
            } else {
                blockers.add(key + " " + gov.state() + (report == null ? "" : " " + report.defectCodes()));
            }
            current.put(key, json.read(json.write(snapshot), ObjectNode.class));
        }
        check(current.keySet().containsAll(previous.keySet()), "请保留上轮全部复审对象");
        var changed = diff(previous, current);
        if (history.isEmpty()) {
            current.forEach((key, fields) -> changed.put(key, fields.deepCopy().put("snapshotSha256", json.hash(fields))));
        }
        var digests = new TreeMap<String, String>();
        for (String key : passed) {
            if (!changed.containsKey(key)) {
                digests.put(key, json.hash(current.get(key)));
            }
        }
        var receipts = receipts(project, changed.keySet());
        var evidence = new Evidence(blockers, changed, receipts, digests);
        int full = tokens(json.write(Map.of("targets", current, "unresolvedBlockers", blockers,
                "impactedLineageGateReceipts", receipts)));
        int delta = tokens(json.write(evidence));
        row.setFullPayloadTokenEstimate(full);
        row.setDeltaPayloadTokenEstimate(delta);
        row.setNoiseReductionRatio(1.0 - (double) delta / full);
        row.setBaselineSnapshotSha256(history.isEmpty() ? null : history.getLast().getCurrentSnapshotSha256());
        row.setCurrentSnapshotSha256(json.hash(current));
        row.setChangedTargetsDiffJson(json.write(changed));
        row.setUnresolvedBlockersJson(json.write(blockers));
        row.setUnchangedPassedDigestsJson(json.write(digests));
        row.setImpactedLineageGateReceiptsJson(json.write(receipts));
        return evidence;
    }

    private Map<String, ObjectNode> restore(List<RunDeltaReviewPacketEntity> history) {
        var state = new TreeMap<String, ObjectNode>();
        for (var packet : history) {
            var changes = json.read(packet.getChangedTargetsDiffJson(), new TypeReference<Map<String, ObjectNode>>() {});
            changes.forEach((key, fields) -> {
                if (packet.getRoundNo() == 0) {
                    JsonNode proof = fields.remove("snapshotSha256");
                    if (proof == null || !json.hash(fields).equals(proof.asText())) {
                        throw conflict("REVIEW_BASELINE_INVALID", "目标摘要校验失败，请核对初稿");
                    }
                }
                state.computeIfAbsent(key, ignored -> json.object(Map.of())).setAll(fields);
            });
            if (!json.hash(state).equals(packet.getCurrentSnapshotSha256())) {
                throw conflict("REVIEW_BASELINE_INVALID", "复审基线校验失败，请核对历史记录");
            }
        }
        return state;
    }

    static Map<String, JsonNode> diff(Map<String, ObjectNode> previous, Map<String, ObjectNode> current) {
        var changes = new TreeMap<String, JsonNode>();
        current.forEach((key, value) -> {
            var before = previous.get(key);
            if (before == null) {
                changes.put(key, value);
            } else {
                ObjectNode patch = value.objectNode();
                value.fields().forEachRemaining(field -> {
                    if (!field.getValue().equals(before.get(field.getKey()))) {
                        patch.set(field.getKey(), field.getValue());
                    }
                });
                if (!patch.isEmpty()) {
                    changes.put(key, patch);
                }
            }
        });
        return changes;
    }

    private Map<String, JsonNode> receipts(Long project, Set<String> changed) {
        var result = new TreeMap<String, JsonNode>();
        if (changed.isEmpty()) {
            return result;
        }
        var impacted = new LinkedHashSet<>(changed);
        for (var link : lineage.selectList(Wrappers.<TargetLineageEntity>lambdaQuery()
                .eq(TargetLineageEntity::getProjectId, project))) {
            String from = CanonicalTargetKey.format(link.getUpstreamKind(), link.getUpstreamId());
            String to = CanonicalTargetKey.format(link.getDownstreamKind(), link.getDownstreamId());
            if (changed.contains(from) || changed.contains(to)) {
                impacted.add(from);
                impacted.add(to);
            }
        }
        for (String key : impacted) {
            var ref = CanonicalTargetKey.parse(key);
            ownership.validateTargetOwnership(project, ref.targetKind(), ref.targetId());
            var gate = checks.getLatest(project, ref.targetKind(), ref.targetId());
            if (gate != null) {
                result.put(key, json.object(gate));
            }
        }
        return result;
    }

    static int tokens(String serialized) {
        return (serialized.getBytes(StandardCharsets.UTF_8).length + 3) / 4;
    }
}
