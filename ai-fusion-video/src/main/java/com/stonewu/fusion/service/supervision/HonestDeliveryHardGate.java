package com.stonewu.fusion.service.supervision;

import java.util.Arrays;
import com.stonewu.fusion.entity.supervision.MediaPrecheckEntity;
import com.stonewu.fusion.mapper.supervision.MediaPrecheckMapper;
import java.util.HashMap;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.media.MediaResourceEntity;
import com.stonewu.fusion.entity.supervision.DeliverySnapshot;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.phase3a.MasteredEpisodeJobEntity;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.MasteredEpisodeJobMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaReference;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class HonestDeliveryHardGate {
    private final MediaPrecheckMapper prechecks;
    private final MediaResourceMapper media;
    private final VlmCriticReportMapper reviews;
    private final MasteredEpisodeJobMapper masters;
    private final CanvasJson json;

    static final class Rejected extends SupervisionException {
        Rejected(DeliveryQuality quality) {
            super(409, "DELIVERY_QC_BLOCKED", "请检查镜头与质检报告", Map.of("quality", quality.name()));
        }

        Rejected() {
            super(409, "DELIVERY_QC_BLOCKED", "请检查母版质检结果和签署版本", Map.of());
        }
    }

    public static SupervisionException blocked() {
        return new Rejected();
    }

    static SupervisionException missing() {
        return new SupervisionException(409, "BLOCKED_MISSING_MEDIA", "请补齐全部镜头视频后再送审", Map.of("quality", DeliveryQuality.HARD_RED_MISSING_SHOT.name()));
    }

    private MediaResourceEntity ready(long project, String id) {
        var file = id == null || id.isBlank() ? null : media.lock(MediaReference.managed(id) ? MediaReference.id(id) : id);
        if (file == null || !Objects.equals(project, file.getProjectId()) || !"READY".equals(file.getState())
                || file.getContentHash() == null) {
            throw missing();
        }
        return file;
    }

    /** 输入冻结、签署后复核及所有交付操作均重新检查源证据。 */
    public void sources(DeliverySnapshot row, Map<String, MediaResourceEntity> files) {
        var body = json.read(row.getShotTargetsJson(), JsonNode.class);
        var tracks = json.read(row.getDialogueVerbatimJson(), JsonNode.class).required("performance");
        var latest = new HashMap<Long, VlmCriticReportEntity>();
        var byShot = new HashMap<Long, String>();
        body.required("targets").forEach(target -> byShot.put(target.required("shotId").asLong(),
                target.required("mediaId").asText()));
        for (var review : reviews.selectList(Wrappers.<VlmCriticReportEntity>lambdaQuery()
                .eq(VlmCriticReportEntity::getProjectId, row.getProjectId())
                .eq(VlmCriticReportEntity::getTargetKind, TargetKinds.SHOT)
                .in(VlmCriticReportEntity::getTargetId, byShot.keySet())
                .orderByDesc(VlmCriticReportEntity::getId).last("FOR UPDATE"))) {
            if (Objects.equals(byShot.get(review.getTargetId()), review.getMediaResourceId())) {
                latest.putIfAbsent(review.getTargetId(), review);
            }
        }
        boolean sound = false;
        for (var target : body.required("targets")) {
            long shot = target.required("shotId").asLong();
            var source = files.get(target.path("mediaId").textValue());
            if (source == null) {
                throw missing();
            }
            if (!"VIDEO".equals(source.getMediaKind()) || !Boolean.TRUE.equals(source.getMotionDetected())) {
                throw new Rejected(DeliveryQuality.HARD_RED_BLACK_OR_SILENT);
            }
            var check = prechecks.selectOne(Wrappers.<MediaPrecheckEntity>lambdaQuery()
                    .eq(MediaPrecheckEntity::getProjectId, row.getProjectId())
                    .eq(MediaPrecheckEntity::getTargetKind, TargetKinds.SHOT)
                    .eq(MediaPrecheckEntity::getTargetId, shot)
                    .eq(MediaPrecheckEntity::getMediaResourceId, source.getId())
                    .orderByDesc(MediaPrecheckEntity::getId).last("LIMIT 1 FOR UPDATE"));
            if (check != null && check.getPassed() != 1) {
                var quality = DeliveryQuality.assess(Arrays.asList(json.read(check.getDefectCodesJson(), String[].class)));
                if (quality != DeliveryQuality.SOFT_YELLOW_AESTHETIC) {
                    throw new Rejected(quality == DeliveryQuality.PASS ? DeliveryQuality.QC_UNVERIFIED_DEGRADED : quality);
                }
            }
            var audio = source;
            String dialogue = target.at("/shot/dialogue").asText("");
            for (var track : tracks) {
                if (track.path("shotId").asLong() == shot) {
                    if (track.hasNonNull("dialogueAudioMediaId")) {
                        String ref = track.path("dialogueAudioMediaId").asText();
                        audio = files.get(MediaReference.managed(ref) ? MediaReference.id(ref) : ref);
                        if (audio == null) {
                            throw missing();
                        }
                    }
                    dialogue += track.path("dialogueText").asText("");
                }
            }
            if (!dialogue.isBlank() && !Boolean.TRUE.equals(audio.getAudible())) {
                throw new Rejected(DeliveryQuality.HARD_RED_BLACK_OR_SILENT);
            }
            sound |= Boolean.TRUE.equals(audio.getAudible());
            var review = latest.get(shot);
            if (review != null && review.getSignalMetricsJson() != null) {
                var grade = json.read(review.getSignalMetricsJson(), JsonNode.class).path("deliveryQuality").asText();
                if (DeliveryQuality.classify(grade).hard()) {
                    throw new Rejected(DeliveryQuality.classify(grade));
                }
            }
            if (review != null && (!"PASS".equals(review.getVerdict()) || !"REAL_VLM_AUDIO".equals(review.getEvidenceGrade())
                    || !"REMOTE_VISION".equals(review.getProviderMode()))) {
                throw blocked();
            }
        }
        if (!sound && body.path("soundtrack").isEmpty()) {
            throw blocked();
        }
    }

    public void output(DeliverySnapshot row, String id) {
        var ticket = new DeliverySnapshotService.Ticket(row.getId(), row.getSnapshotDigest());
        var job = masters.selectOne(Wrappers.<MasteredEpisodeJobEntity>query()
                .eq("project_id", row.getProjectId()).eq("episode_id", row.getEpisodeId())
                .eq("mastered_video_media_id", id).orderByDesc("id").last("LIMIT 1 FOR UPDATE"));
        if (job == null || !"COMPLETED".equals(job.getStatus()) || !Integer.valueOf(1).equals(job.getQcPassed())
                || job.getQcDetailJson() == null || job.getMeasuredLufs() == null || job.getMeasuredTruePeakDb() == null
                || Math.abs(job.getMeasuredLufs().doubleValue() + 16) > 1 || job.getMeasuredTruePeakDb().doubleValue() > -1) {
            throw blocked();
        }
        var details = json.read(job.getQcDetailJson(), JsonNode.class);
        var file = ready(row.getProjectId(), id);
        if (!details.path("deliverySnapshot").equals(json.read(json.write(ticket), JsonNode.class))
                || !file.getContentHash().equals(details.path("masterMediaDigest").textValue())
                || !Boolean.TRUE.equals(file.getAudible()) || !Boolean.TRUE.equals(file.getMotionDetected())
                || !"VIDEO".equals(file.getMediaKind()) || !dimensions(file.getWidth(), file.getHeight())
                || details.path("fps").asInt() != 24 || details.path("sampleRate").asInt() != 48000
                || details.path("channels").asInt() != 2 || !details.path("framesVerified").asBoolean()) {
            throw blocked();
        }
    }

    public static boolean dimensions(Integer width, Integer height) {
        return Objects.equals(width, 1080) && Objects.equals(height, 1920)
                || Objects.equals(width, 1920) && Objects.equals(height, 1080);
    }
}
