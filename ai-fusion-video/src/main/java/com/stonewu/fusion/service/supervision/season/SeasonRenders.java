package com.stonewu.fusion.service.supervision.season;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.*;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService.TableReadRenderRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;

@Component
@RequiredArgsConstructor
class SeasonRenders {
    private final LocalRenderJobs jobs;
    private final PlatformTransactionManager transactions;
    private final VocalProsodyAndAcousticService readings;
    private final AnimaticAndTimelineService timelines;

    // 听审写回会改变表演谱。等写回完成后再冻结预演，两个任务都按真实渲染编号恢复。
    boolean ready(long project, long episode, CanvasActor actor, List<StoryboardItem> shots, ObjectNode progress) {
        MediaIoBoundary.requireOutsideTransaction();
        var review = progress.withObject("/review");
        if (!review.has("readingJob")) {
            var job = readings.renderTableRead(project, new TableReadRenderRequest(episode, false, null, null,
                    null, null), actor, false);
            review.put("readingJob", job.renderJobId());
        }
        var reading = jobs.read(project, "TABLE_READ", review.get("readingJob").longValue());
        if (!complete(reading)) {
            return false;
        }
        if (!review.has("animaticJob")) {
            var session = readings.getTableRead(project, episode);
            if (!session.gatePassed() || !session.renderedAudioMediaId().equals(reading.outputMediaId())) {
                throw SupervisionException.invalid("请重新核对听审音轨");
            }
            var videos = new ArrayList<VideoClip>();
            var dialogue = new ArrayList<DialogueClip>();
            double offset = 0;
            for (var shot : shots) {
                var proof = progress.required("artifacts").required(shot.getId().toString());
                double duration = shot.getDuration().doubleValue();
                videos.add(new VideoClip(shot.getId(), shot.getShotNumber(), shot.getStoryboardSceneId(),
                        proof.required("first").asText(), "IMAGE", 0, duration, 1, "ZOOM_IN",
                        "SCENE_HARD_CUT", shot.getDialogue()));
                if (proof.has("voice")) {
                    dialogue.add(new DialogueClip(shot.getId(), proof.get("voice").asText(), offset, 0, duration, 1));
                }
                offset += duration;
            }
            var tx = new TransactionTemplate(transactions);
            tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            var manifest = tx.execute(status -> timelines.upsertTimelineManifest(project, new TimelineManifestUpsertRequest(episode, null,
                    "整集有声预演", 24, 640, 360, videos, dialogue, List.of(), List.of(), null), actor.userId()));
            var animatic = timelines.renderAnimatic(project, new AnimaticRenderRequest(manifest.id(), episode, null,
                    null, 640, 360, 24, false), actor);
            review.put("readingVersion", session.targetVersion()).put("audio", session.renderedAudioMediaId())
                    .put("manifestId", manifest.id()).put("animaticJob", animatic.renderJobId())
                    .put("manifestVersion", manifest.version() + 1);
        }
        var preview = jobs.read(project, "ANIMATIC_2D", review.get("animaticJob").longValue());
        if (!complete(preview)) {
            return false;
        }
        var manifest = timelines.getTimelineManifest(project, review.get("manifestId").longValue());
        if (!preview.outputMediaId().equals(manifest.animaticMediaId())
                || manifest.version() != review.get("manifestVersion").intValue()) {
            throw SupervisionException.invalid("预演版本已变化，请重新提交");
        }
        review.put("animatic", preview.outputMediaId());
        return true;
    }

    private boolean complete(LocalRenderJobs.Status job) {
        return switch (job.status()) {
            case "QUEUED", "RUNNING" -> false;
            case "COMPLETED" -> true;
            default -> throw SupervisionException.invalid("渲染失败，请检查媒体和音轨");
        };
    }
}
