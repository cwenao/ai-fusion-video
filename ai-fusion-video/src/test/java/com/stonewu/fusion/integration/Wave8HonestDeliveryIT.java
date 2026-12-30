package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.phase3a.MasteredEpisodeJobEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.MasteredEpisodeJobMapper;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService.Ticket;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService.MasterRenderRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class Wave8HonestDeliveryIT extends SupervisionWave72Support {
    @Autowired MasteredEpisodeJobMapper jobs;
    @Autowired VlmCriticReportMapper reports;

    private void expectFreeze(String code) throws Exception {
        var route = "/api/supervision/projects/" + f.project() + "/delivery/" + f.episode() + "/freeze";
        var response = rawPost(jwt(owner), route, Map.of());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
        assertThat(response.body()).contains(code);
    }

    private String fixtureClip(String frames, String audio) throws Exception {
        var file = Files.createTempFile(tempDir, "delivery-", ".mp4");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", frames, "-f", "lavfi", "-i", audio,
                "-t", "3", "-c:v", "libx264", "-c:a", "aac", file.toString()), 30);
        return mediaHelper.ingestGuide(f.project(), file, "clip.mp4", "video/mp4", "qc", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
    }

    @Test
    void oneMissingShotBlocksWholeEpisode() throws Exception {
        var id = video(3);
        shot(f, 1, id);
        var removed = shot(f, 2, id);
        storyboardItemMapper.update(null, Wrappers.<StoryboardItem>update().eq("id", removed.getId()).set("video_url", null));
        expectFreeze("BLOCKED_MISSING_MEDIA");
    }

    @Test
    void silentDialogueCannotHideBehindAnAudioStream() throws Exception {
        var item = shot(f, 1, fixtureClip("testsrc2=s=320x180:r=24", "anullsrc=r=48000:cl=stereo"));
        item.setDialogue("有人吗");
        storyboardItemMapper.updateById(item);
        expectFreeze("DELIVERY_QC_BLOCKED");
    }

    @Test
    void flatVideoWithSoundIsNotFootage() throws Exception {
        shot(f, 1, fixtureClip("color=blue:s=320x180:r=24", "sine=frequency=400"));
        expectFreeze("DELIVERY_QC_BLOCKED");
    }

    @Test
    void aForgedVerdictCannotUpgradeDegradedEvidence() throws Exception {
        var id = video(3);
        var result = review(shot(f, 1, id), id);
        assertThat(result.evidenceGrade()).isEqualTo("HEURISTIC_DEGRADED");
        assertThat(result.verdict()).isNotEqualTo("PASS");
        reports.update(null, Wrappers.<VlmCriticReportEntity>update().eq("id", result.id()).set("verdict", "PASS"));
        expectFreeze("DELIVERY_QC_BLOCKED");
    }

    @Test
    void rejectsStaleOrForgedDigestAndFailedQcAtPublicationAndRelease() throws Exception {
        shot(f, 1, video(3));
        var ticket = delivery.freeze(f.project(), f.episode(), run, null);
        delivery.sign(f.project(), f.episode(), ticket, null, actor.userId());
        var queued = mastering.renderMasteredEpisode(f.project(),
                new MasterRenderRequest(f.episode(), null, 1080, 1920, null, false, null, null), actor, true);
        var job = RenderAwait.complete(mastering, f.project(), f.episode(), queued.id());
        assertThat(job.qcPassed()).isTrue();
        assertThat(job.qcDetail()).containsEntry("width", 1080).containsEntry("height", 1920);
        String id = job.masteredVideoMediaId();
        var path = "/api/projects/" + f.project() + "/supervision/phase3a/mastering/" + f.episode() + "/publish";
        var forged = new Ticket(ticket.deliverySnapshotId(), "0".repeat(64));
        var invalid = rawPost(jwt(owner), path, Map.of("ticket", forged, "mediaId", id));
        assertThat(invalid.statusCode()).as(invalid.body()).isEqualTo(409);
        assertThat(invalid.body()).contains("DELIVERY_QC_BLOCKED");
        assertThatThrownBy(() -> delivery.release(f.project(), f.episode(), id, ticket))
                .extracting("errorCode").isEqualTo("DELIVERY_QC_BLOCKED");
        assertThat(delivery.publish(f.project(), f.episode(), ticket, null, id)).isTrue();
        jobs.update(null, Wrappers.<MasteredEpisodeJobEntity>update().eq("id", job.id()).set("qc_passed", 0));
        assertThatThrownBy(() -> delivery.release(f.project(), f.episode(), id, ticket))
                .extracting("code", "errorCode").containsExactly(409, "DELIVERY_QC_BLOCKED");
        var rejected = rawPost(jwt(owner), path, Map.of("ticket", ticket, "mediaId", id));
        assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(409);
        assertThat(rejected.body()).contains("DELIVERY_QC_BLOCKED");
        delivery.freeze(f.project(), f.episode(), run, null);
        assertThatThrownBy(() -> delivery.publish(f.project(), f.episode(), ticket, null, id))
                .extracting("code", "errorCode").containsExactly(409, "DELIVERY_QC_BLOCKED");
    }
}
