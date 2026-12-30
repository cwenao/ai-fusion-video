package com.stonewu.fusion.service.supervision.season;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.resource.ResourceRevisionEntity;
import com.stonewu.fusion.mapper.resource.ResourceRevisionMapper;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonBatchRunEntity;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonEpisodeDagNodeEntity;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonBatchRunMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonEpisodeDagNodeMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaReference;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Component;

import static com.stonewu.fusion.service.supervision.phase3b.SeasonBatchDagAndCircuitBreakerService.STAGE_VIDEO_GENERATION;

@Component
@RequiredArgsConstructor
public class SeasonOutputs {
    private final SeasonBatchRunMapper batches;
    private final SeasonEpisodeDagNodeMapper nodes;
    private final CanvasJson json;
    private final ResourceRevisionMapper revisions;

    // 云端系统写回会联动父集空修订。本地运镜直接更新镜头，不扣减无关的父集版本。
    public boolean touchesEpisode(long project, long episode, StoryboardItem shot) {
        var revision = revisions.selectOne(Wrappers.<ResourceRevisionEntity>lambdaQuery()
                .eq(ResourceRevisionEntity::getProjectId, project)
                .eq(ResourceRevisionEntity::getResourceType, CanvasValueType.SHOT.code())
                .eq(ResourceRevisionEntity::getResourceId, shot.getId())
                .eq(ResourceRevisionEntity::getResourceVersion, shot.getVersion()));
        if (revision == null) {
            return false;
        }
        var parent = revisions.selectOne(Wrappers.<ResourceRevisionEntity>lambdaQuery()
                .eq(ResourceRevisionEntity::getCommandId, revision.getCommandId())
                .eq(ResourceRevisionEntity::getProjectId, project)
                .eq(ResourceRevisionEntity::getResourceType, CanvasValueType.STORYBOARD_EPISODE.code())
                .eq(ResourceRevisionEntity::getResourceId, episode));
        return parent != null && json.read(parent.getChangedFields(), JsonNode.class).isEmpty();
    }

    // 只对同次审片、同一集、仍在执行的自动视频节点解释已验真的兄弟镜头输出。
    public JsonNode siblings(DecisionInboxEntity ticket, Long subject) {
        if (subject == null || ticket.getId() == null || !"APPROVED_LOCKED".equals(ticket.getStatus())) {
            return null;
        }
        var batch = batches.selectOne(Wrappers.<SeasonBatchRunEntity>lambdaQuery()
                .eq(SeasonBatchRunEntity::getProjectId, ticket.getProjectId())
                .eq(SeasonBatchRunEntity::getProductionRunId, ticket.getReviewRunId())
                .isNotNull(SeasonBatchRunEntity::getPlanHash).eq(SeasonBatchRunEntity::getStatus, "RUNNING"));
        if (batch == null) {
            return null;
        }
        var video = nodes.selectOne(Wrappers.<SeasonEpisodeDagNodeEntity>lambdaQuery()
                .eq(SeasonEpisodeDagNodeEntity::getBatchId, batch.getId())
                .eq(SeasonEpisodeDagNodeEntity::getEpisodeId, ticket.getTargetId())
                .eq(SeasonEpisodeDagNodeEntity::getStageCode, STAGE_VIDEO_GENERATION)
                .in(SeasonEpisodeDagNodeEntity::getStatus, "RUNNING", "WAITING_PROVIDER"));
        if (video == null || video.getProgressJson() == null) {
            return null;
        }
        var progress = json.read(video.getProgressJson(), JsonNode.class);
        if (progress.path("animaticDecision").asLong() != ticket.getId()
                || progress.path("epoch").asLong() != video.getClaimedRunEpoch()) {
            return null;
        }
        return progress.required("artifacts");
    }

    public StoryboardItem input(StoryboardItem shot, Long subject, JsonNode siblings) {
        if (siblings == null || shot.getId().equals(subject)) {
            return shot;
        }
        var proof = siblings.path(shot.getId().toString());
        if (!proof.has("outputVersion") || shot.getVersion() != proof.get("outputVersion").asInt()
                || shot.getVersion() != proof.required("inputVersion").asInt() + 1
                || !MediaReference.of(proof.required("video").asText()).equals(shot.getGeneratedVideoUrl())
                || !json.hash(shot.getVideoPrompt()).equals(proof.required("outputPromptHash").asText())) {
            return shot;
        }
        var input = new StoryboardItem();
        BeanUtils.copyProperties(shot, input);
        input.setVersion(proof.required("inputVersion").intValue());
        input.setGeneratedVideoUrl(proof.path("inputVideo").textValue());
        input.setVideoPrompt(proof.path("inputPrompt").textValue());
        return input;
    }
}
