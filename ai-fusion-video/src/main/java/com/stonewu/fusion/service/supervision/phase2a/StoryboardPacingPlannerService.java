package com.stonewu.fusion.service.supervision.phase2a;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2a.PromptShotSpecEntity;
import com.stonewu.fusion.entity.supervision.phase2a.ShotPlanContinuityLinkEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VoiceDialogueAudioEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.PromptShotSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.ShotPlanContinuityLinkMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VoiceDialogueAudioMapper;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 模块 2A-1：分镜时长物理遵循窗口校验、防过度碎切割裂门禁、连续接力链与自动原子拆镜建议引擎。
 */
@Service
public class StoryboardPacingPlannerService {
    public static final String MODE_TAIL_TO_HEAD = "TAIL_TO_HEAD_FRAME";
    public static final String MODE_AXIS_EYELINE = "AXIS_EYELINE_MATCH_CUT";
    public static final String MODE_AUDIO_JL = "AUDIO_JL_BRIDGE";
    public static final String MODE_MONTAGE = "INTENTIONAL_MONTAGE";
    public static final String MODE_HARD_CUT = "SCENE_HARD_CUT";

    public static final Set<String> VALID_LINK_MODES = Set.of(
            MODE_TAIL_TO_HEAD, MODE_AXIS_EYELINE, MODE_AUDIO_JL, MODE_MONTAGE, MODE_HARD_CUT);

    private static final Pattern MULTI_BEAT_CONNECTORS = Pattern.compile(
            "(然后|接着|随后|紧接着|之后又|再转身|再跑|再拔出|同时又|突然又|最后再|and then|afterwards|then\\s+(he|she|they))",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CJK_CHAR = Pattern.compile("[\\u4E00-\\u9FFF]");

    private final ShotPlanContinuityLinkMapper linkMapper;
    private final VoiceDialogueAudioMapper dialogueAudioMapper;
    private final PromptShotSpecMapper promptSpecMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final SeriesBibleService bibleService;
    private final Phase2aManagedMediaHelper mediaHelper;
    private final Phase2bOwnershipValidator ownershipValidator;

    @Autowired
    public StoryboardPacingPlannerService(
            ShotPlanContinuityLinkMapper linkMapper,
            VoiceDialogueAudioMapper dialogueAudioMapper,
            PromptShotSpecMapper promptSpecMapper,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            SeriesBibleService bibleService,
            Phase2aManagedMediaHelper mediaHelper,
            ObjectProvider<Phase2bOwnershipValidator> ownershipValidatorProvider) {
        this.linkMapper = linkMapper;
        this.dialogueAudioMapper = dialogueAudioMapper;
        this.promptSpecMapper = promptSpecMapper;
        this.storyboardItemMapper = storyboardItemMapperProvider == null
                ? null : storyboardItemMapperProvider.getIfAvailable();
        this.bibleService = bibleService;
        this.mediaHelper = mediaHelper;
        this.ownershipValidator = ownershipValidatorProvider == null ? null : ownershipValidatorProvider.getIfAvailable();
    }

    public StoryboardPacingPlannerService(
            ShotPlanContinuityLinkMapper linkMapper,
            VoiceDialogueAudioMapper dialogueAudioMapper,
            PromptShotSpecMapper promptSpecMapper,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            SeriesBibleService bibleService,
            Phase2aManagedMediaHelper mediaHelper) {
        this(linkMapper, dialogueAudioMapper, promptSpecMapper, storyboardItemMapperProvider,
                bibleService, mediaHelper, null);
    }

    public record AdherenceProfile(
            String profileCode,
            double minOptimalSec,
            double maxOptimalSec,
            double hardMaxSec,
            int maxActionBeats,
            double minFragmentSec,
            int maxConsecutiveShortShots) {

        public static AdherenceProfile resolve(String code) {
            if (code == null || code.isBlank()) {
                return new AdherenceProfile("H3_DEFAULT", 2.0, 5.0, 6.0, 1, 1.8, 3);
            }
            return switch (code.trim().toUpperCase(Locale.ROOT)) {
                case "H3_FAST_CUT" -> new AdherenceProfile("H3_FAST_CUT", 1.5, 4.0, 5.0, 1, 1.2, 4);
                case "H3_SLOW_CINEMA" -> new AdherenceProfile("H3_SLOW_CINEMA", 3.0, 5.5, 6.5, 1, 2.0, 2);
                default -> new AdherenceProfile("H3_DEFAULT", 2.0, 5.0, 6.0, 1, 1.8, 3);
            };
        }
    }

    public record ContinuityLinkUpsertRequest(
            Long sceneId,
            String chainGroupId,
            Integer sequenceOrder,
            Long fromShotId,
            Long toShotId,
            String transitionLinkMode,
            String tailFrameMediaId,
            String eyelineDirection,
            Integer audioLeadLagMs,
            String handoffPoseNote,
            Integer expectedVersion) {
    }

    public record ContinuityLinkView(
            Long id,
            Long projectId,
            Long sceneId,
            String chainGroupId,
            int sequenceOrder,
            Long fromShotId,
            Long toShotId,
            String transitionLinkMode,
            String tailFrameMediaId,
            String eyelineDirection,
            int audioLeadLagMs,
            String handoffPoseNote,
            int version,
            LocalDateTime updateTime) {
    }

    public record ShotPlanInput(
            Long shotId,
            String shotNumber,
            Double durationSec,
            String actionDescription,
            String cameraMovement,
            String dialogue,
            Double measuredDialogueSec,
            String transitionLinkMode,
            Boolean intentionalMontage) {
    }

    public record ShotPlanValidateRequest(
            Long sceneId,
            String modelProfile,
            List<ShotPlanInput> shots) {
    }

    public record PlanIssue(
            String code,
            String severity,
            Long shotId,
            String shotNumber,
            String message,
            String suggestion) {
    }

    public record SubShotBeat(
            int subIndex,
            String suggestedShotNumber,
            double suggestedDurationSec,
            String atomicActionFocus,
            String transitionLinkMode,
            int suggestedAudioLeadLagMs,
            String continuityRequirement) {
    }

    public record BeatSplitProposal(
            Long sourceShotId,
            String sourceShotNumber,
            double originalDurationSec,
            String chainGroupId,
            String reason,
            List<SubShotBeat> subShots) {
    }

    public record ShotPlanValidationReport(
            Long projectId,
            Long sceneId,
            AdherenceProfile profile,
            boolean passed,
            int shotCount,
            int blockerCount,
            int warningCount,
            boolean fragmentationAlert,
            List<PlanIssue> issues,
            List<BeatSplitProposal> splitProposals,
            List<ContinuityLinkView> continuityLinks) {
    }

    @Transactional(rollbackFor = Exception.class)
    public ContinuityLinkView upsertContinuityLink(Long projectId, ContinuityLinkUpsertRequest req) {
        if (req == null || req.sceneId() == null || req.fromShotId() == null || req.toShotId() == null) {
            throw SupervisionException.invalid("sceneId、fromShotId 和 toShotId 均不能为空");
        }
        if (req.fromShotId().equals(req.toShotId())) {
            throw SupervisionException.invalid("前序镜头与后序镜头不能相同");
        }
        if (ownershipValidator != null) {
            ownershipValidator.verifyOptionalSceneOwnership(projectId, req.sceneId());
            ownershipValidator.verifyOptionalShotOwnership(projectId, req.fromShotId());
            ownershipValidator.verifyOptionalShotOwnership(projectId, req.toShotId());
        }
        String mode = normalizeLinkMode(req.transitionLinkMode());
        String verifiedTailMedia = null;
        if (req.tailFrameMediaId() != null && !req.tailFrameMediaId().isBlank()) {
            verifiedTailMedia = mediaHelper.normalizeAndVerifyProjectMedia(projectId, req.tailFrameMediaId());
        }
        String chainGroup = (req.chainGroupId() == null || req.chainGroupId().isBlank())
                ? "scene-" + req.sceneId() + "-chain" : req.chainGroupId().trim();
        int seqOrder = req.sequenceOrder() == null ? 0 : Math.max(0, req.sequenceOrder());
        int leadLag = req.audioLeadLagMs() == null ? 0 : req.audioLeadLagMs();
        LocalDateTime now = LocalDateTime.now();

        ShotPlanContinuityLinkEntity existing = linkMapper.selectForUpdate(
                projectId, req.fromShotId(), req.toShotId());
        if (existing != null) {
            int currentVersion = existing.getVersion() == null ? 0 : existing.getVersion();
            if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
                throw SupervisionException.versionConflict(
                        "shotContinuityLink", existing.getId(), req.expectedVersion(), currentVersion);
            }
            existing.setSceneId(req.sceneId());
            existing.setChainGroupId(chainGroup);
            existing.setSequenceOrder(seqOrder);
            existing.setTransitionLinkMode(mode);
            if (verifiedTailMedia != null) {
                existing.setTailFrameMediaId(verifiedTailMedia);
            }
            existing.setEyelineDirection(trimToNull(req.eyelineDirection()));
            existing.setAudioLeadLagMs(leadLag);
            existing.setHandoffPoseNote(trimToNull(req.handoffPoseNote()));
            existing.setVersion(currentVersion + 1);
            existing.setUpdateTime(now);
            linkMapper.updateById(existing);
            return toView(existing);
        }

        ShotPlanContinuityLinkEntity created = ShotPlanContinuityLinkEntity.builder()
                .projectId(projectId)
                .sceneId(req.sceneId())
                .chainGroupId(chainGroup)
                .sequenceOrder(seqOrder)
                .fromShotId(req.fromShotId())
                .toShotId(req.toShotId())
                .transitionLinkMode(mode)
                .tailFrameMediaId(verifiedTailMedia)
                .eyelineDirection(trimToNull(req.eyelineDirection()))
                .audioLeadLagMs(leadLag)
                .handoffPoseNote(trimToNull(req.handoffPoseNote()))
                .version(0)
                .createTime(now)
                .updateTime(now)
                .build();
        try {
            linkMapper.insert(created);
            return toView(created);
        } catch (DuplicateKeyException duplicate) {
            throw SupervisionException.versionConflict("shotContinuityLink", req.fromShotId(), 0, 1);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void attachTailFrameToOutgoingLinks(Long projectId, Long fromShotId, String tailFrameMediaId) {
        if (fromShotId == null || tailFrameMediaId == null || tailFrameMediaId.isBlank()) {
            return;
        }
        List<ShotPlanContinuityLinkEntity> outgoing = linkMapper.selectList(
                Wrappers.<ShotPlanContinuityLinkEntity>lambdaQuery()
                        .eq(ShotPlanContinuityLinkEntity::getProjectId, projectId)
                        .eq(ShotPlanContinuityLinkEntity::getFromShotId, fromShotId));
        LocalDateTime now = LocalDateTime.now();
        for (ShotPlanContinuityLinkEntity link : outgoing) {
            link.setTailFrameMediaId(tailFrameMediaId);
            link.setVersion((link.getVersion() == null ? 0 : link.getVersion()) + 1);
            link.setUpdateTime(now);
            linkMapper.updateById(link);
        }
    }

    public List<ContinuityLinkView> listContinuityLinks(Long projectId, Long sceneId) {
        if (sceneId != null && ownershipValidator != null) {
            ownershipValidator.verifyOptionalSceneOwnership(projectId, sceneId);
        }
        var query = Wrappers.<ShotPlanContinuityLinkEntity>lambdaQuery()
                .eq(ShotPlanContinuityLinkEntity::getProjectId, projectId);
        if (sceneId != null) {
            query.eq(ShotPlanContinuityLinkEntity::getSceneId, sceneId);
        }
        query.orderByAsc(ShotPlanContinuityLinkEntity::getSceneId)
                .orderByAsc(ShotPlanContinuityLinkEntity::getChainGroupId)
                .orderByAsc(ShotPlanContinuityLinkEntity::getSequenceOrder)
                .orderByAsc(ShotPlanContinuityLinkEntity::getId);
        return linkMapper.selectList(query).stream().map(this::toView).toList();
    }

    /**
     * 核心校验：单镜头物理遵循时长、单节拍动作过载、冲突运镜、台词实测时长溢出、相邻接力状态与防过度碎切割裂 Gate。
     */
    public ShotPlanValidationReport validateShotPlan(Long projectId, ShotPlanValidateRequest req) {
        if (req == null) {
            throw SupervisionException.invalid("分镜规划校验请求不能为空");
        }
        AdherenceProfile profile = AdherenceProfile.resolve(req.modelProfile());
        Long sceneId = req.sceneId();

        List<ShotPlanInput> shots = resolveShots(projectId, sceneId, req.shots());
        List<ContinuityLinkView> links = listContinuityLinks(projectId, sceneId);
        Map<String, ContinuityLinkView> linkByPair = new LinkedHashMap<>();
        for (ContinuityLinkView link : links) {
            linkByPair.put(link.fromShotId() + "->" + link.toShotId(), link);
        }

        Map<Long, VoiceDialogueAudioEntity> dialogueByShot = new LinkedHashMap<>();
        if (sceneId != null) {
            for (VoiceDialogueAudioEntity audio : dialogueAudioMapper.selectList(
                    Wrappers.<VoiceDialogueAudioEntity>lambdaQuery()
                            .eq(VoiceDialogueAudioEntity::getProjectId, projectId)
                            .eq(VoiceDialogueAudioEntity::getSceneId, sceneId))) {
                dialogueByShot.put(audio.getShotId(), audio);
            }
        }
        for (ShotPlanInput shot : shots) {
            if (shot.shotId() != null && !dialogueByShot.containsKey(shot.shotId())) {
                VoiceDialogueAudioEntity audio = dialogueAudioMapper.selectOne(
                        Wrappers.<VoiceDialogueAudioEntity>lambdaQuery()
                                .eq(VoiceDialogueAudioEntity::getProjectId, projectId)
                                .eq(VoiceDialogueAudioEntity::getShotId, shot.shotId())
                                .last("LIMIT 1"));
                if (audio != null) {
                    dialogueByShot.put(shot.shotId(), audio);
                }
            }
        }

        Map<Long, PromptShotSpecEntity> specByShot = new LinkedHashMap<>();
        for (ShotPlanInput shot : shots) {
            if (shot.shotId() != null) {
                PromptShotSpecEntity spec = promptSpecMapper.selectOne(
                        Wrappers.<PromptShotSpecEntity>lambdaQuery()
                                .eq(PromptShotSpecEntity::getProjectId, projectId)
                                .eq(PromptShotSpecEntity::getShotId, shot.shotId())
                                .last("LIMIT 1"));
                if (spec != null) {
                    specByShot.put(shot.shotId(), spec);
                }
            }
        }

        SeriesBibleService.SceneRigView sceneRig = sceneId == null ? null : bibleService.getSceneRig(projectId, sceneId);

        List<PlanIssue> issues = new ArrayList<>();
        List<BeatSplitProposal> proposals = new ArrayList<>();
        int blockerCount = 0;
        int warningCount = 0;

        for (int i = 0; i < shots.size(); i++) {
            ShotPlanInput shot = shots.get(i);
            String shotLabel = resolveShotLabel(shot, i);
            double durationSec = shot.durationSec() == null ? 0.0 : shot.durationSec();
            boolean needsSplit = false;
            List<String> splitReasons = new ArrayList<>();

            if (durationSec <= 0.0) {
                issues.add(new PlanIssue(
                        "MISSING_SHOT_DURATION", "BLOCKER", shot.shotId(), shotLabel,
                        "镜头 " + shotLabel + " 未配置有效规划时长",
                        "请将镜头时长设置为模型黄金遵循窗口 " + profile.minOptimalSec() + "s~" + profile.maxOptimalSec() + "s"));
                blockerCount++;
            } else if (durationSec > profile.maxOptimalSec()) {
                issues.add(new PlanIssue(
                        "DURATION_EXCEEDS_ADHERENCE_WINDOW", "BLOCKER", shot.shotId(), shotLabel,
                        "镜头 " + shotLabel + " 时长 " + round2(durationSec) + "s 超出模型遵循窗口上限 "
                                + profile.maxOptimalSec() + "s（硬上限 " + profile.hardMaxSec() + "s），视频生成极易提示词漂移",
                        "请拆分为 2~4 个 2.5s~4.5s 的单节拍接力子镜头并绑定 TAIL_TO_HEAD_FRAME 或 AUDIO_JL_BRIDGE"));
                blockerCount++;
                needsSplit = true;
                splitReasons.add("时长 " + round2(durationSec) + "s 超出黄金窗口 " + profile.maxOptimalSec() + "s");
            }

            int beatCount = estimateActionBeats(shot.actionDescription());
            if (beatCount > profile.maxActionBeats()) {
                issues.add(new PlanIssue(
                        "ACTION_BEAT_OVERLOAD", "BLOCKER", shot.shotId(), shotLabel,
                        "镜头 " + shotLabel + " 单镜动作描述检出 " + beatCount + " 个动作节拍（上限 "
                                + profile.maxActionBeats() + "），复合多阶段动作会导致画面失控",
                        "每个镜头仅保留单一主导动作弧线，其余动作转折拆分至接力子镜"));
                blockerCount++;
                needsSplit = true;
                splitReasons.add("检出 " + beatCount + " 个复合动作节拍");
            }

            String cameraConflict = detectConflictingCameraMovement(shot.cameraMovement());
            if (cameraConflict != null) {
                issues.add(new PlanIssue(
                        "CONFLICTING_CAMERA_MOVEMENT", "BLOCKER", shot.shotId(), shotLabel,
                        "镜头 " + shotLabel + " 存在互相冲突的复合运镜：" + cameraConflict,
                        "单镜头只保留单一方向与明确速率的运镜原语（如 SLOW_DOLLY_IN 或 STATIC_LOCK）"));
                blockerCount++;
            }

            double requiredDialogueSec = resolveDialogueDurationSec(shot, dialogueByShot.get(shot.shotId()));
            if (requiredDialogueSec > 0.0 && durationSec > 0.0 && requiredDialogueSec > durationSec + 0.15) {
                issues.add(new PlanIssue(
                        "DIALOGUE_DURATION_OVERFLOW", "BLOCKER", shot.shotId(), shotLabel,
                        "镜头 " + shotLabel + " 台词所需时长 " + round2(requiredDialogueSec)
                                + "s 大于镜头规划时长 " + round2(durationSec) + "s，口型与配音将被截断",
                        "延长单镜至窗口上限内，或拆分为正反打/特写接力链并配置 AUDIO_JL_BRIDGE 跨切点声音桥接"));
                blockerCount++;
                needsSplit = true;
                splitReasons.add("台词时长 " + round2(requiredDialogueSec) + "s 溢出镜头时长");
            }

            if (needsSplit) {
                proposals.add(buildBeatSplitProposal(
                        shot, shotLabel, Math.max(durationSec, requiredDialogueSec),
                        beatCount, requiredDialogueSec > 0.0, String.join("；", splitReasons)));
            }

            // 校验与前序镜头的接力状态一致性
            if (i > 0) {
                ShotPlanInput prev = shots.get(i - 1);
                ContinuityLinkView link = findLink(prev, shot, linkByPair);
                if (link != null && MODE_TAIL_TO_HEAD.equals(link.transitionLinkMode())) {
                    PromptShotSpecEntity prevSpec = prev.shotId() == null ? null : specByShot.get(prev.shotId());
                    PromptShotSpecEntity curSpec = shot.shotId() == null ? null : specByShot.get(shot.shotId());
                    if (prevSpec != null && curSpec != null
                            && !isStateCompatible(prevSpec.getEndFrameHandoffState(), curSpec.getInitialFrameState())) {
                        issues.add(new PlanIssue(
                                "TAIL_TO_HEAD_STATE_MISMATCH", "WARNING", shot.shotId(), shotLabel,
                                "镜头 " + shotLabel + " 声明为 TAIL_TO_HEAD_FRAME，但起始帧状态与前序镜头结束帧交接状态缺乏语义延续",
                                "请对齐前镜 endFrameHandoffState 与本镜 initialFrameState，并绑定前镜尾帧媒体"));
                        warningCount++;
                    }
                }
            }
        }

        // 防过度碎切割裂 Gate：连续 >= maxConsecutiveShortShots (默认3) 个短镜 (<1.8s) 且非 MONTAGE 且缺少有效接力锚点
        boolean fragmentationAlert = false;
        int unanchoredShortRun = 0;
        List<String> runLabels = new ArrayList<>();
        Long runLastShotId = null;

        for (int i = 0; i < shots.size(); i++) {
            ShotPlanInput shot = shots.get(i);
            String shotLabel = resolveShotLabel(shot, i);
            double dur = shot.durationSec() == null ? 0.0 : shot.durationSec();
            boolean isShort = dur > 0.0 && dur < profile.minFragmentSec();
            boolean isMontage = Boolean.TRUE.equals(shot.intentionalMontage())
                    || MODE_MONTAGE.equalsIgnoreCase(shot.transitionLinkMode());

            boolean anchoredWithPrev = false;
            if (i > 0) {
                ShotPlanInput prev = shots.get(i - 1);
                ContinuityLinkView link = findLink(prev, shot, linkByPair);
                if (link != null) {
                    if (MODE_MONTAGE.equals(link.transitionLinkMode())) {
                        isMontage = true;
                    } else if (MODE_TAIL_TO_HEAD.equals(link.transitionLinkMode())
                            && ((link.tailFrameMediaId() != null && !link.tailFrameMediaId().isBlank())
                            || (link.handoffPoseNote() != null && !link.handoffPoseNote().isBlank()))) {
                        anchoredWithPrev = true;
                    } else if (MODE_AXIS_EYELINE.equals(link.transitionLinkMode())
                            && link.eyelineDirection() != null && !link.eyelineDirection().isBlank()
                            && sceneRig != null) {
                        anchoredWithPrev = true;
                    } else if (MODE_AUDIO_JL.equals(link.transitionLinkMode()) && link.audioLeadLagMs() != 0) {
                        anchoredWithPrev = true;
                    }
                }
            }

            if (isShort && !isMontage && !anchoredWithPrev) {
                unanchoredShortRun++;
                runLabels.add(shotLabel + "(" + round2(dur) + "s)");
                runLastShotId = shot.shotId();
            } else {
                if (unanchoredShortRun >= profile.maxConsecutiveShortShots()) {
                    fragmentationAlert = true;
                    issues.add(new PlanIssue(
                            "FRAGMENTATION_SEVERITY_HIGH", "BLOCKER", runLastShotId, String.join(" -> ", runLabels),
                            "连续 " + unanchoredShortRun + " 个短镜头（<" + profile.minFragmentSec()
                                    + "s）既未声明 INTENTIONAL_MONTAGE，又缺少尾首帧/轴线视线匹配/J-L-Cut 音频桥接锚点，将造成严重画面割裂",
                            "请合并过碎镜头至 2.5s~4.5s，或为切点补齐 TAIL_TO_HEAD_FRAME / AXIS_EYELINE_MATCH_CUT / AUDIO_JL_BRIDGE 契约"));
                    blockerCount++;
                }
                unanchoredShortRun = 0;
                runLabels.clear();
                runLastShotId = null;
            }
        }
        if (unanchoredShortRun >= profile.maxConsecutiveShortShots()) {
            fragmentationAlert = true;
            issues.add(new PlanIssue(
                    "FRAGMENTATION_SEVERITY_HIGH", "BLOCKER", runLastShotId, String.join(" -> ", runLabels),
                    "连续 " + unanchoredShortRun + " 个短镜头（<" + profile.minFragmentSec()
                            + "s）既未声明 INTENTIONAL_MONTAGE，又缺少尾首帧/轴线视线匹配/J-L-Cut 音频桥接锚点，将造成严重画面割裂",
                    "请合并过碎镜头至 2.5s~4.5s，或为切点补齐 TAIL_TO_HEAD_FRAME / AXIS_EYELINE_MATCH_CUT / AUDIO_JL_BRIDGE 契约"));
            blockerCount++;
        }

        boolean passed = blockerCount == 0;
        return new ShotPlanValidationReport(
                projectId,
                sceneId,
                profile,
                passed,
                shots.size(),
                blockerCount,
                warningCount,
                fragmentationAlert,
                issues,
                proposals,
                links);
    }

    public int estimateActionBeats(String actionDescription) {
        if (actionDescription == null || actionDescription.isBlank()) {
            return 0;
        }
        String text = actionDescription.trim();
        int beats = 1;
        Matcher connectorMatcher = MULTI_BEAT_CONNECTORS.matcher(text);
        while (connectorMatcher.find()) {
            beats++;
        }
        String[] clauses = text.split("[。；;\\n]+");
        int nonEmptyClauses = 0;
        for (String clause : clauses) {
            if (clause.trim().length() >= 6) {
                nonEmptyClauses++;
            }
        }
        return Math.max(beats, nonEmptyClauses);
    }

    public String detectConflictingCameraMovement(String cameraMovement) {
        if (cameraMovement == null || cameraMovement.isBlank()) {
            return null;
        }
        String upper = cameraMovement.toUpperCase(Locale.ROOT);
        boolean hasStatic = upper.contains("STATIC") || cameraMovement.contains("固定");
        boolean hasDollyIn = upper.contains("DOLLY_IN") || upper.contains("PUSH_IN") || cameraMovement.contains("推镜") || cameraMovement.contains("前推");
        boolean hasDollyOut = upper.contains("DOLLY_OUT") || upper.contains("PULL_OUT") || cameraMovement.contains("拉镜") || cameraMovement.contains("后拉");
        boolean hasPanLeft = upper.contains("PAN_LEFT") || cameraMovement.contains("左摇");
        boolean hasPanRight = upper.contains("PAN_RIGHT") || cameraMovement.contains("右摇");
        boolean hasTiltUp = upper.contains("TILT_UP") || cameraMovement.contains("上仰") || cameraMovement.contains("上摇");
        boolean hasTiltDown = upper.contains("TILT_DOWN") || cameraMovement.contains("下俯") || cameraMovement.contains("下摇");
        boolean hasOrbit = upper.contains("ORBIT") || cameraMovement.contains("环绕");
        boolean hasFollow = upper.contains("FOLLOW") || upper.contains("TRACK") || cameraMovement.contains("跟拍");

        if (hasDollyIn && hasDollyOut) {
            return "同时包含推镜与拉镜（DOLLY_IN + DOLLY_OUT）";
        }
        if (hasPanLeft && hasPanRight) {
            return "同时包含左摇与右摇（PAN_LEFT + PAN_RIGHT）";
        }
        if (hasTiltUp && hasTiltDown) {
            return "同时包含上摇与下摇（TILT_UP + TILT_DOWN）";
        }
        if (hasStatic && (hasDollyIn || hasDollyOut || hasPanLeft || hasPanRight || hasTiltUp || hasTiltDown || hasOrbit || hasFollow)) {
            return "固定机位（STATIC）与动态运镜冲突";
        }
        return null;
    }

    public double estimateDialogueDurationSec(String dialogue) {
        if (dialogue == null || dialogue.isBlank()) {
            return 0.0;
        }
        String trimmed = dialogue.trim();
        int cjkCount = 0;
        Matcher m = CJK_CHAR.matcher(trimmed);
        while (m.find()) {
            cjkCount++;
        }
        String nonCjk = CJK_CHAR.matcher(trimmed).replaceAll(" ").replaceAll("[\\p{P}\\p{S}]", " ").trim();
        int englishWords = nonCjk.isEmpty() ? 0 : nonCjk.split("\\s+").length;
        double sec = (cjkCount / 4.2) + (englishWords / 2.6);
        return round2(sec);
    }

    private double resolveDialogueDurationSec(ShotPlanInput shot, VoiceDialogueAudioEntity persistedAudio) {
        if (shot.measuredDialogueSec() != null && shot.measuredDialogueSec() > 0) {
            return shot.measuredDialogueSec();
        }
        if (persistedAudio != null && persistedAudio.getMeasuredDurationSec() != null
                && persistedAudio.getMeasuredDurationSec().doubleValue() > 0) {
            return persistedAudio.getMeasuredDurationSec().doubleValue();
        }
        return estimateDialogueDurationSec(shot.dialogue());
    }

    private BeatSplitProposal buildBeatSplitProposal(ShotPlanInput shot, String shotLabel,
                                                     double totalDurationSec, int beatCount,
                                                     boolean hasDialogue, String reason) {
        int countFromDur = (int) Math.ceil(totalDurationSec / 3.8);
        int subCount = Math.max(2, Math.min(4, Math.max(countFromDur, Math.min(beatCount, 4))));
        double perShot = round2(Math.max(2.5, Math.min(4.5, totalDurationSec / subCount)));
        String[] rawClauses = splitActionClauses(shot.actionDescription(), subCount);
        String chainGroupId = "split-shot-" + (shot.shotId() != null ? shot.shotId() : shotLabel);

        List<SubShotBeat> subShots = new ArrayList<>();
        for (int idx = 0; idx < subCount; idx++) {
            String subNumber = shotLabel + "-" + (char) ('A' + idx);
            String mode;
            int leadLagMs = 0;
            String reqNote;
            if (idx == 0) {
                mode = hasDialogue ? MODE_AUDIO_JL : MODE_TAIL_TO_HEAD;
                reqNote = "起势主镜头：锁定首帧人物站位、主光源与初始姿态，为下一子镜输出清晰结束帧";
            } else if (hasDialogue && idx == subCount - 1) {
                mode = MODE_AUDIO_JL;
                leadLagMs = -350;
                reqNote = "音频 J-Cut 提前 350ms 进入，匹配同场 SceneRig 180° 轴线与视线朝向消除切点割裂";
            } else if (hasDialogue) {
                mode = MODE_AXIS_EYELINE;
                reqNote = "景别切换/正反打子镜：严格继承 SceneRig 180° 轴线与视线方向，动势自然承接";
            } else {
                mode = MODE_TAIL_TO_HEAD;
                reqNote = "动作顺接子镜：强制绑定前序子镜尾帧媒体 tailFrameMediaId 作为首帧参考锚点";
            }
            subShots.add(new SubShotBeat(
                    idx + 1,
                    subNumber,
                    perShot,
                    rawClauses[idx],
                    mode,
                    leadLagMs,
                    reqNote));
        }

        return new BeatSplitProposal(
                shot.shotId(),
                shotLabel,
                round2(totalDurationSec),
                chainGroupId,
                reason,
                subShots);
    }

    private String[] splitActionClauses(String text, int subCount) {
        String[] result = new String[subCount];
        if (text == null || text.isBlank()) {
            for (int i = 0; i < subCount; i++) {
                result[i] = "子节拍 " + (i + 1) + "（单一连续动作演进）";
            }
            return result;
        }
        String normalized = MULTI_BEAT_CONNECTORS.matcher(text.trim()).replaceAll("｜");
        String[] parts = normalized.split("[｜。；;\\n]+");
        List<String> cleaned = new ArrayList<>();
        for (String p : parts) {
            if (!p.trim().isBlank()) {
                cleaned.add(p.trim());
            }
        }
        for (int i = 0; i < subCount; i++) {
            if (i < cleaned.size()) {
                result[i] = cleaned.get(i);
            } else {
                result[i] = "延续前镜动势并完成收尾定格（节拍 " + (i + 1) + "）";
            }
        }
        return result;
    }

    private List<ShotPlanInput> resolveShots(Long projectId, Long sceneId, List<ShotPlanInput> inlineShots) {
        if (ownershipValidator != null) {
            ownershipValidator.verifyOptionalSceneOwnership(projectId, sceneId);
        }
        if (inlineShots != null && !inlineShots.isEmpty()) {
            if (ownershipValidator != null) {
                for (ShotPlanInput item : inlineShots) {
                    if (item != null && item.shotId() != null) {
                        ownershipValidator.verifyOptionalShotOwnership(projectId, item.shotId());
                    }
                }
            }
            return inlineShots;
        }
        if (sceneId == null || storyboardItemMapper == null) {
            throw SupervisionException.invalid("请提供 sceneId 或待校验的 shots 列表");
        }
        List<StoryboardItem> items = storyboardItemMapper.selectList(
                Wrappers.<StoryboardItem>lambdaQuery()
                        .eq(StoryboardItem::getStoryboardSceneId, sceneId)
                        .orderByAsc(StoryboardItem::getSortOrder)
                        .orderByAsc(StoryboardItem::getId));
        List<ShotPlanInput> result = new ArrayList<>();
        for (StoryboardItem item : items) {
            PromptShotSpecEntity spec = promptSpecMapper.selectOne(
                    Wrappers.<PromptShotSpecEntity>lambdaQuery()
                            .eq(PromptShotSpecEntity::getProjectId, projectId)
                            .eq(PromptShotSpecEntity::getShotId, item.getId())
                            .last("LIMIT 1"));
            Double dur = (spec != null && spec.getTargetDurationSec() != null)
                    ? spec.getTargetDurationSec().doubleValue()
                    : (item.getDuration() == null ? null : item.getDuration().doubleValue());
            String action = (spec != null && spec.getAtomicActionArc() != null && !spec.getAtomicActionArc().isBlank())
                    ? spec.getAtomicActionArc()
                    : item.getContent();
            String camera = (spec != null && spec.getCameraMovement() != null && !spec.getCameraMovement().isBlank())
                    ? spec.getCameraMovement()
                    : item.getCameraMovement();
            result.add(new ShotPlanInput(
                    item.getId(),
                    item.getShotNumber(),
                    dur,
                    action,
                    camera,
                    item.getDialogue(),
                    null,
                    null,
                    false));
        }
        return result;
    }

    private ContinuityLinkView findLink(ShotPlanInput prev, ShotPlanInput cur,
                                        Map<String, ContinuityLinkView> linkByPair) {
        if (prev.shotId() == null || cur.shotId() == null) {
            return null;
        }
        return linkByPair.get(prev.shotId() + "->" + cur.shotId());
    }

    private boolean isStateCompatible(String prevEnd, String curInitial) {
        if (prevEnd == null || prevEnd.isBlank() || curInitial == null || curInitial.isBlank()) {
            return false;
        }
        String a = prevEnd.replaceAll("[\\s\\p{P}]", "").toLowerCase(Locale.ROOT);
        String b = curInitial.replaceAll("[\\s\\p{P}]", "").toLowerCase(Locale.ROOT);
        if (a.isEmpty() || b.isEmpty()) {
            return false;
        }
        int overlap = 0;
        for (int i = 0; i < a.length(); i++) {
            if (b.indexOf(a.charAt(i)) >= 0) {
                overlap++;
            }
        }
        return ((double) overlap / Math.min(a.length(), b.length())) >= 0.25;
    }

    private String normalizeLinkMode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw SupervisionException.invalid("接力模式 transitionLinkMode 不能为空");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!VALID_LINK_MODES.contains(upper)) {
            throw SupervisionException.invalid("不支持的接力模式: " + raw);
        }
        return upper;
    }

    private String resolveShotLabel(ShotPlanInput shot, int index) {
        if (shot.shotNumber() != null && !shot.shotNumber().isBlank()) {
            return shot.shotNumber().trim();
        }
        if (shot.shotId() != null) {
            return "S" + shot.shotId();
        }
        return "S" + (index + 1);
    }

    private ContinuityLinkView toView(ShotPlanContinuityLinkEntity e) {
        return new ContinuityLinkView(
                e.getId(),
                e.getProjectId(),
                e.getSceneId(),
                e.getChainGroupId(),
                e.getSequenceOrder() == null ? 0 : e.getSequenceOrder(),
                e.getFromShotId(),
                e.getToShotId(),
                e.getTransitionLinkMode(),
                e.getTailFrameMediaId(),
                e.getEyelineDirection(),
                e.getAudioLeadLagMs() == null ? 0 : e.getAudioLeadLagMs(),
                e.getHandoffPoseNote(),
                e.getVersion() == null ? 0 : e.getVersion(),
                e.getUpdateTime());
    }

    private String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
