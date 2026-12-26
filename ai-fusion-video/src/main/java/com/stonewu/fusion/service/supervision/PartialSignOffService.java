package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.TargetReviewEventEntity;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.TargetReviewEventMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import com.stonewu.fusion.service.supervision.phase2b.ShotRecipeFlywheelService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 能力四：多候选/修订版 Diff 对照与镜头级批量局部签收服务
 */
@Service
public class PartialSignOffService {
    @Autowired
    private ApprovalDependencyDigestService dependencies;

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final int REWORK_ESCALATION_THRESHOLD = 5;

    private final Phase2bOwnershipValidator ownership;
    private final TargetGovernanceService governanceService;
    private final TargetReviewEventMapper reviewEventMapper;
    private final MediaPrecheckService precheckService;
    private final AestheticMemoryService aestheticMemoryService;
    private final DecisionInboxMapper decisionMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final AssetItemMapper assetItemMapper;
    private final CanvasJson json;
    private final ShotRecipeFlywheelService recipeFlywheelService;

    @Autowired
    public PartialSignOffService(
            Phase2bOwnershipValidator ownership,
            TargetGovernanceService governanceService,
            TargetReviewEventMapper reviewEventMapper,
            MediaPrecheckService precheckService,
            AestheticMemoryService aestheticMemoryService,
            DecisionInboxMapper decisionMapper,
            StoryboardItemMapper storyboardItemMapper,
            AssetItemMapper assetItemMapper,
            CanvasJson json,
            ObjectProvider<ShotRecipeFlywheelService> recipeFlywheelProvider) {
        this.ownership = ownership;
        this.governanceService = governanceService;
        this.reviewEventMapper = reviewEventMapper;
        this.precheckService = precheckService;
        this.aestheticMemoryService = aestheticMemoryService;
        this.decisionMapper = decisionMapper;
        this.storyboardItemMapper = storyboardItemMapper;
        this.assetItemMapper = assetItemMapper;
        this.json = json;
        this.recipeFlywheelService = recipeFlywheelProvider == null ? null : recipeFlywheelProvider.getIfAvailable();
    }

    public record TargetItemRef(String targetKind, Long targetId, String note, Integer targetVersion,
                                String dependencyDigest) {
    }

    public record RejectionItem(
            String targetKind,
            Long targetId,
            List<String> defectTags,
            String timecode,
            String note,
            Integer targetVersion,
            String dependencyDigest) {
    }

    public record BatchSignOffRequest(
            List<TargetItemRef> approvals,
            List<RejectionItem> rejections,
            boolean lockApproved) {
    }

    public record BatchSignOffResult(
            Long projectId,
            List<TargetGovernanceService.GovernanceSnapshot> approvedTargets,
            List<TargetGovernanceService.GovernanceSnapshot> rejectedTargets) {
    }

    public record CandidateRevision(
            Long eventId,
            int revisionNo,
            String decision,
            List<String> defectTags,
            String timecode,
            String note,
            String promptSnapshot,
            String mediaUrl,
            Long precheckId,
            LocalDateTime createTime) {
    }

    public record TargetDiffView(
            Long projectId,
            String targetKind,
            Long targetId,
            String title,
            TargetGovernanceService.GovernanceSnapshot governance,
            String currentPrompt,
            String previousPrompt,
            boolean promptChanged,
            String currentMediaUrl,
            String previousMediaUrl,
            boolean mediaChanged,
            MediaPrecheckService.PrecheckReport latestPrecheck,
            MediaPrecheckService.PrecheckReport previousPrecheck,
            Map<String, Object> precheckMetricDelta,
            List<CandidateRevision> revisions,
            int targetVersion,
            String dependencyDigest) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public BatchSignOffResult batchSignOff(Long projectId, BatchSignOffRequest request, Long actorId) {
        List<TargetGovernanceService.TargetKey> targets = new ArrayList<>();
        if (request.approvals() != null) {
            request.approvals().forEach(item -> targets.add(
                    new TargetGovernanceService.TargetKey(item.targetKind(), item.targetId())));
        }
        if (request.rejections() != null) {
            request.rejections().forEach(item -> targets.add(
                    new TargetGovernanceService.TargetKey(item.targetKind(), item.targetId())));
        }
        governanceService.lockTargetsForUpdate(projectId, targets);
        List<TargetGovernanceService.GovernanceSnapshot> approvedSnapshots = new ArrayList<>();
        List<TargetGovernanceService.GovernanceSnapshot> rejectedSnapshots = new ArrayList<>();
        TargetGovernanceState approveState = request.lockApproved()
                ? TargetGovernanceState.LOCKED
                : TargetGovernanceState.APPROVED;

        if (request.approvals() != null) {
            for (TargetItemRef item : request.approvals()) {
                String kind = TargetKinds.normalize(item.targetKind());
                var evidence = dependencies.target(projectId, kind, item.targetId());
                evidence.require(item.targetVersion(), item.dependencyDigest());
                String prompt = readCurrentPrompt(kind, item.targetId());
                String mediaUrl = readCurrentMediaUrl(kind, item.targetId());
                String title = readCurrentTitle(kind, item.targetId());
                String note = (item.note() == null || item.note().isBlank())
                        ? (request.lockApproved() ? "人类批量审片放行并锁稿" : "人类批量审片放行")
                        : item.note().trim();

                TargetGovernanceService.GovernanceSnapshot snap = governanceService.recordReviewDecision(
                        projectId, kind, item.targetId(), approveState, List.of(), null, note, actorId);
                approvedSnapshots.add(snap);

                MediaPrecheckService.PrecheckReport latestPrecheck = precheckService.getLatest(projectId, kind, item.targetId());
                reviewEventMapper.insert(TargetReviewEventEntity.builder()
                        .targetVersion(evidence.targetVersion())
                        .approvalScope(evidence.scope().name())
                        .dependencyDigest(evidence.dependencyDigest())
                        .evidenceSnapshotJson(evidence.snapshot())
                        .projectId(projectId)
                        .targetKind(kind)
                        .targetId(item.targetId())
                        .revisionNo(snap.revisionCount())
                        .decision(approveState.name())
                        .defectTagsJson(json.write(List.of()))
                        .note(note)
                        .promptSnapshot(prompt)
                        .mediaUrl(mediaUrl)
                        .precheckId(latestPrecheck == null ? null : latestPrecheck.id())
                        .actorId(actorId)
                        .createTime(LocalDateTime.now())
                        .build());

                // 批准并锁稿时自动沉淀正向标杆到项目审美记忆库
                if (request.lockApproved()) {
                    aestheticMemoryService.recordExemplar(
                            projectId, kind, item.targetId(),
                            "锁稿标杆：" + title,
                            prompt != null && !prompt.isBlank() ? "基准提示词与风格参考：" + truncate(prompt, 400) : note,
                            mediaUrl, actorId);
                }

                // 跨阶段闭环 D：镜头一次过审或锁稿标杆时，自动从 Phase 2A 8 维 PromptShotSpec 蒸馏 ShotRecipe
                boolean oneShotOrBenchmark = request.lockApproved()
                        || (snap.revisionCount() <= 1 && snap.consecutiveReworks() == 0);
                if (recipeFlywheelService != null && TargetKinds.SHOT.equals(kind) && oneShotOrBenchmark) {
                    recipeFlywheelService.autoDistillFromShotSpecIfEligible(
                            projectId,
                            item.targetId(),
                            (request.lockApproved() ? "锁稿标杆配方：" : "一次过审配方：") + title,
                            request.lockApproved() ? "SIGN_OFF_LOCKED" : "ONE_SHOT_APPROVED",
                            note,
                            actorId);
                }
            }
        }

        if (request.rejections() != null) {
            for (RejectionItem rej : request.rejections()) {
                String kind = TargetKinds.normalize(rej.targetKind());
                var evidence = dependencies.target(projectId, kind, rej.targetId());
                evidence.require(rej.targetVersion(), rej.dependencyDigest());
                List<String> tags = DefectTag.normalizeTags(rej.defectTags());
                if (tags.isEmpty() && (rej.note() == null || rej.note().isBlank())) {
                    throw SupervisionException.invalid("打回问题目标时请至少勾选一个缺陷标签或填写批注");
                }
                String prompt = readCurrentPrompt(kind, rej.targetId());
                String mediaUrl = readCurrentMediaUrl(kind, rej.targetId());
                TargetGovernanceService.GovernanceSnapshot snap = governanceService.recordReviewDecision(
                        projectId, kind, rej.targetId(), TargetGovernanceState.REJECTED,
                        tags, rej.timecode(), rej.note(), actorId);
                rejectedSnapshots.add(snap);

                MediaPrecheckService.PrecheckReport latestPrecheck = precheckService.getLatest(projectId, kind, rej.targetId());
                reviewEventMapper.insert(TargetReviewEventEntity.builder()
                        .targetVersion(evidence.targetVersion())
                        .approvalScope(evidence.scope().name())
                        .dependencyDigest(evidence.dependencyDigest())
                        .evidenceSnapshotJson(evidence.snapshot())
                        .projectId(projectId)
                        .targetKind(kind)
                        .targetId(rej.targetId())
                        .revisionNo(snap.revisionCount())
                        .decision(TargetGovernanceState.REJECTED.name())
                        .defectTagsJson(json.write(tags))
                        .timecode(rej.timecode())
                        .note(rej.note())
                        .promptSnapshot(prompt)
                        .mediaUrl(mediaUrl)
                        .precheckId(latestPrecheck == null ? null : latestPrecheck.id())
                        .actorId(actorId)
                        .createTime(LocalDateTime.now())
                        .build());

                // 结构化缺陷标签自动回流沉淀到项目审美规避规则库
                aestheticMemoryService.recordRejectionFeedback(projectId, kind, rej.targetId(), tags, rej.note(), actorId);

                if (snap.consecutiveReworks() > REWORK_ESCALATION_THRESHOLD) {
                    escalateReworkLimit(projectId, kind, rej.targetId(), snap.consecutiveReworks(), tags, actorId);
                }
            }
        }

        return new BatchSignOffResult(projectId, approvedSnapshots, rejectedSnapshots);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TargetDiffView getTargetDiff(Long projectId, String targetKind, Long targetId) {
        String kind = ownership.validateExistingTargetOwnership(projectId, targetKind, targetId);
        TargetGovernanceService.GovernanceSnapshot gov = governanceService.getSnapshot(projectId, kind, targetId);
        String currentPrompt = readCurrentPrompt(kind, targetId);
        String currentMedia = readCurrentMediaUrl(kind, targetId);
        String title = readCurrentTitle(kind, targetId);

        List<TargetReviewEventEntity> events = reviewEventMapper.selectList(
                Wrappers.<TargetReviewEventEntity>lambdaQuery()
                        .eq(TargetReviewEventEntity::getProjectId, projectId)
                        .eq(TargetReviewEventEntity::getTargetKind, kind)
                        .eq(TargetReviewEventEntity::getTargetId, targetId)
                        .orderByDesc(TargetReviewEventEntity::getCreateTime)
                        .orderByDesc(TargetReviewEventEntity::getId)
                        .last("LIMIT 20"));

        List<CandidateRevision> revisions = events.stream().map(ev -> new CandidateRevision(
                ev.getId(),
                ev.getRevisionNo() == null ? 1 : ev.getRevisionNo(),
                ev.getDecision(),
                ev.getDefectTagsJson() == null || ev.getDefectTagsJson().isBlank()
                        ? List.of()
                        : json.read(ev.getDefectTagsJson(), STRING_LIST),
                ev.getTimecode(),
                ev.getNote(),
                ev.getPromptSnapshot(),
                ev.getMediaUrl(),
                ev.getPrecheckId(),
                ev.getCreateTime())).toList();

        String previousPrompt = revisions.stream()
                .map(CandidateRevision::promptSnapshot)
                .filter(p -> p != null && !p.isBlank() && !Objects.equals(p, currentPrompt))
                .findFirst()
                .orElse(revisions.size() > 1 ? revisions.get(1).promptSnapshot() : null);

        String previousMedia = revisions.stream()
                .map(CandidateRevision::mediaUrl)
                .filter(m -> m != null && !m.isBlank() && !Objects.equals(m, currentMedia))
                .findFirst()
                .orElse(revisions.size() > 1 ? revisions.get(1).mediaUrl() : null);

        List<MediaPrecheckService.PrecheckReport> prechecks = precheckService.listByProject(projectId, kind, targetId, 2);
        MediaPrecheckService.PrecheckReport latestPrecheck = prechecks.isEmpty() ? null : prechecks.get(0);
        MediaPrecheckService.PrecheckReport previousPrecheck = prechecks.size() > 1 ? prechecks.get(1) : null;

        Map<String, Object> delta = new LinkedHashMap<>();
        if (latestPrecheck != null && previousPrecheck != null) {
            if (latestPrecheck.durationMs() != null && previousPrecheck.durationMs() != null) {
                delta.put("durationMsDelta", latestPrecheck.durationMs() - previousPrecheck.durationMs());
            }
            delta.put("defectCountDelta", latestPrecheck.defectCodes().size() - previousPrecheck.defectCodes().size());
            delta.put("passedTransition", previousPrecheck.passed() + " -> " + latestPrecheck.passed());
        }

        var evidence = dependencies.target(projectId, kind, targetId);
        return new TargetDiffView(
                projectId,
                kind,
                targetId,
                title,
                gov,
                currentPrompt,
                previousPrompt,
                previousPrompt != null && !Objects.equals(currentPrompt, previousPrompt),
                currentMedia,
                previousMedia,
                previousMedia != null && !Objects.equals(currentMedia, previousMedia),
                latestPrecheck,
                previousPrecheck,
                delta,
                revisions,
                evidence.targetVersion(),
                evidence.dependencyDigest());
    }

    private void escalateReworkLimit(Long projectId, String targetKind, Long targetId, int reworks,
                                     List<String> tags, Long actorId) {
        DecisionInboxEntity existing = decisionMapper.selectOne(
                Wrappers.<DecisionInboxEntity>lambdaQuery()
                        .eq(DecisionInboxEntity::getProjectId, projectId)
                        .eq(DecisionInboxEntity::getCategory, "REWORK_LIMIT")
                        .eq(DecisionInboxEntity::getTargetKind, targetKind)
                        .eq(DecisionInboxEntity::getTargetId, targetId)
                        .eq(DecisionInboxEntity::getStatus, "PENDING")
                        .last("LIMIT 1"));
        if (existing != null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        var pending = DecisionInboxEntity.builder()
                .projectId(projectId)
                .decisionType("EXCEPTION_ESCALATION")
                .category("REWORK_LIMIT")
                .title("连续返修超限升级：" + targetKind + " #" + targetId)
                .summary(targetKind + " #" + targetId + " 连续返修已超过 " + REWORK_ESCALATION_THRESHOLD
                        + " 次（当前 " + reworks + " 次），建议人类导演拍板是否调整策略或特批放行。")
                .status("PENDING")
                .targetKind(targetKind)
                .targetId(targetId)
                .evidenceJson(json.write(Map.of("consecutiveReworks", reworks, "defectTags", tags)))
                .requestedBy(actorId)
                .requesterRole("REVIEW_ESCALATION")
                .version(0)
                .createTime(now)
                .updateTime(now)
                .build();
        dependencies.bind(pending, List.of(targetId));
        decisionMapper.insert(pending);
    }

    private String readCurrentPrompt(String kind, Long targetId) {
        if (TargetKinds.SHOT.equals(kind)) {
            StoryboardItem shot = storyboardItemMapper.selectById(targetId);
            if (shot == null) {
                return null;
            }
            if (shot.getVideoPrompt() != null && !shot.getVideoPrompt().isBlank()) {
                return shot.getVideoPrompt();
            }
            if (shot.getFirstFramePrompt() != null && !shot.getFirstFramePrompt().isBlank()) {
                return shot.getFirstFramePrompt();
            }
            return shot.getContent();
        }
        if (TargetKinds.ASSET_ITEM.equals(kind)) {
            AssetItem item = assetItemMapper.selectById(targetId);
            return item == null ? null : item.getAiPrompt();
        }
        return null;
    }

    private String readCurrentMediaUrl(String kind, Long targetId) {
        if (TargetKinds.SHOT.equals(kind)) {
            StoryboardItem shot = storyboardItemMapper.selectById(targetId);
            if (shot == null) {
                return null;
            }
            return (shot.getGeneratedVideoUrl() != null && !shot.getGeneratedVideoUrl().isBlank())
                    ? shot.getGeneratedVideoUrl()
                    : shot.getVideoUrl();
        }
        if (TargetKinds.ASSET_ITEM.equals(kind)) {
            AssetItem item = assetItemMapper.selectById(targetId);
            return item == null ? null : item.getImageUrl();
        }
        return null;
    }

    private String readCurrentTitle(String kind, Long targetId) {
        if (TargetKinds.SHOT.equals(kind)) {
            StoryboardItem shot = storyboardItemMapper.selectById(targetId);
            if (shot != null && shot.getShotNumber() != null && !shot.getShotNumber().isBlank()) {
                return "镜头 " + shot.getShotNumber();
            }
        }
        if (TargetKinds.ASSET_ITEM.equals(kind)) {
            AssetItem item = assetItemMapper.selectById(targetId);
            if (item != null && item.getName() != null && !item.getName().isBlank()) {
                return "子资产 " + item.getName();
            }
        }
        return kind + " #" + targetId;
    }

    private String truncate(String text, int maxLen) {
        if (text.length() <= maxLen) {
            return text;
        }
        return text.substring(0, maxLen) + "...";
    }
}
