package com.stonewu.fusion.service.storyboard.retake;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.mapper.media.MediaJobMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.generation.job.GenerationAttemptRepository;
import com.stonewu.fusion.service.generation.job.GenerationAttemptRepository.Summary;
import com.stonewu.fusion.service.generation.job.GenerationJobCommands;
import com.stonewu.fusion.service.generation.job.GenerationJobRepository;
import com.stonewu.fusion.service.generation.job.GenerationSubmission;
import com.stonewu.fusion.service.generation.job.RemoteGenerationJob;
import com.stonewu.fusion.service.generation.video.VideoGenerationService;
import com.stonewu.fusion.service.media.job.MediaJob;
import com.stonewu.fusion.service.media.job.MediaJobRepository;
import com.stonewu.fusion.service.media.model.MediaKind;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.stonewu.fusion.service.storyboard.retake.RetakeDraft.*;
import static com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.Range;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class RetakeTasksTests {
    @Test
    void countsSubmittedAttemptsEvenOnFailureAndSeparatesReeditingFromGeneration() {
        var generation = mock(GenerationJobRepository.class);
        var attempts = mock(GenerationAttemptRepository.class);
        var media = mock(RetakeMedia.class);
        var jobs = mock(MediaJobRepository.class);
        var json = new CanvasJson(new ObjectMapper());
        var tasks = new RetakeTasks(generation, attempts, mock(GenerationJobCommands.class),
                mock(VideoGenerationService.class), media, mock(MediaJobMapper.class), jobs, json);
        var scope = new Scope(23, 134, 595, new CanvasActor(1, null));
        var draft = new RetakeDraft();
        var history = new Source("hand", 1);
        when(media.available(scope, "hand", MediaKind.VIDEO)).thenReturn(Optional.of(history));
        draft.candidates.add(new Candidate("old", new Range(264, 336), 0, history, null, null, null, null));
        draft.candidates.add(new Candidate("new", new Range(60, 66), 0, null, null, "submission", "task",
                json.object(Map.of("seconds", 5))));
        var submission = mock(GenerationSubmission.class);
        when(submission.id()).thenReturn("submission");
        when(submission.projectId()).thenReturn(23L);
        when(submission.userId()).thenReturn(1L);
        when(submission.state()).thenReturn("FAILED");
        when(generation.submission("submission")).thenReturn(submission);
        var start = LocalDateTime.of(2026, 12, 15, 8, 0);
        var job = mock(RemoteGenerationJob.class);
        when(job.id()).thenReturn("job");
        when(job.terminal()).thenReturn(true);
        when(job.updatedAt()).thenReturn(start.plusSeconds(28));
        when(generation.jobs("submission")).thenReturn(List.of(job));
        when(attempts.forJob("job")).thenReturn(List.of(
                new Summary("1", 1, null, false, false, null, start.minusSeconds(30), null, null, null, null),
                new Summary("2", 2, null, true, false, null, start, start, null, null, null),
                new Summary("3", 3, null, true, false, null, start, start.plusSeconds(15), null, null, null)));
        draft.previews.addAll(List.of("failed", "retried"));
        var failed = mock(MediaJob.class);
        var retried = mock(MediaJob.class);
        when(jobs.get("failed")).thenReturn(failed);
        when(jobs.get("retried")).thenReturn(retried);
        when(failed.checkpoint()).thenReturn(json.object(Map.of("composeMillis", 780)));
        when(retried.checkpoint()).thenReturn(json.object(Map.of("composeMillis", 1220)));

        var view = tasks.view(scope, draft);
        assertThat(view.at("/candidates/0/submittedSeconds").longValue()).isZero();
        assertThat(view.at("/candidates/1/state").textValue()).isEqualTo("FAILED");
        assertThat(view.get("submittedSeconds").longValue()).isEqualTo(10);
        assertThat(view.get("generationMillis").longValue()).isEqualTo(28000);
        assertThat(view.get("composeMillis").longValue()).isEqualTo(2000);
        assertThat(view.get("adoptedFrames").intValue()).isZero();
    }
}
