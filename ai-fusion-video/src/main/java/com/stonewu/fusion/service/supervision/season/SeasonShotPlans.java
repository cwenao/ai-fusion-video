package com.stonewu.fusion.service.supervision.season;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.media.MediaResourceEntity;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaException;
import com.stonewu.fusion.service.supervision.RenderTracks;
import com.stonewu.fusion.service.supervision.SupervisionException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

import static com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService.TIER_B;

@Component
@RequiredArgsConstructor
class SeasonShotPlans {
    static final String STATIC = "STATIC_25D_MOTION";
    private final ShotTierRoutingPlanMapper routes;
    private final MediaResourceMapper media;

    record Input(String tier, String mode, String model, Long version, String digest,
                 boolean local, String first, String last, List<String> problems) {

        void requireReady(StoryboardItem shot) {
            if (STATIC.equals(mode)) {
                RenderTracks.requireCloud(shot);
            }
            if (!problems.isEmpty()) {
                throw SupervisionException.invalid(problems.getFirst());
            }
        }
    }

    Map<Long, Input> load(long project, List<StoryboardItem> shots) {
        var result = new TreeMap<Long, Input>();
        if (shots.isEmpty()) {
            return result;
        }
        var plans = routes.selectList(Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                        .eq(ShotTierRoutingPlanEntity::getProjectId, project)
                        .in(ShotTierRoutingPlanEntity::getShotId, shots.stream().map(StoryboardItem::getId).toList()))
                .stream().collect(Collectors.toMap(ShotTierRoutingPlanEntity::getShotId, p -> p));
        var ready = readyImages(project, shots);
        for (var shot : shots) {
            var plan = plans.get(shot.getId());
            String tier = plan == null ? null : plan.getShotTier();
            String mode = plan == null ? null : plan.getSelectedGenerationMode();
            var problems = new ArrayList<String>();
            boolean local = false;
            if (STATIC.equals(mode)) {
                if (RenderTracks.closeDialogue(shot)) {
                    problems.add("LIPSYNC_REQUIRED 近景对白请改回云端音画同步视频路由");
                } else if (!TIER_B.equals(tier)) {
                    problems.add("静态运镜请改用 B 档或切换到云视频");
                } else {
                    local = true;
                }
            }
            String first = binding(shot.getFirstFrameImageUrl(), ready, problems, "首帧");
            String last = local ? null : binding(shot.getLastFrameImageUrl(), ready, problems, "尾帧");
            result.put(shot.getId(), new Input(tier, mode, plan == null ? null : plan.getSelectedModelCode(),
                    plan == null ? null : plan.getPlanVersion(), plan == null ? null : plan.getRoutingDigest(),
                    local, first, last, List.copyOf(problems)));
        }
        return result;
    }

    private Map<String, String> readyImages(long project, List<StoryboardItem> shots) {
        var ids = new HashSet<String>();
        for (var shot : shots) {
            for (String value : Arrays.asList(shot.getFirstFrameImageUrl(), shot.getLastFrameImageUrl())) {
                if (MediaReference.managed(value)) {
                    try {
                        ids.add(MediaReference.id(value));
                    } catch (MediaException invalid) {
                        // 不可解析的引用与不可用图片统一在绑定处按镜头、帧位报告。
                        continue;
                    }
                }
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        return media.selectList(Wrappers.<MediaResourceEntity>lambdaQuery()
                        .select(MediaResourceEntity::getId).eq(MediaResourceEntity::getProjectId, project)
                        .eq(MediaResourceEntity::getState, "READY").eq(MediaResourceEntity::getMediaKind, "IMAGE")
                        .in(MediaResourceEntity::getId, ids))
                .stream().collect(Collectors.toMap(row -> MediaReference.of(row.getId()), MediaResourceEntity::getId));
    }

    private String binding(String value, Map<String, String> ready, List<String> problems, String side) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String id = ready.get(value);
        if (id == null) {
            problems.add(side + "图片不可用，请重新绑定本项目图片");
        }
        return id;
    }
}
