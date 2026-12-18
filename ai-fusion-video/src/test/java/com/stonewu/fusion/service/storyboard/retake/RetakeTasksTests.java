package com.stonewu.fusion.service.storyboard.retake;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.mapper.media.MediaJobMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardRetakeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardRetakeMapper.TaskStatus;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.generation.job.GenerationJobCommands;
import com.stonewu.fusion.service.generation.job.GenerationJobRepository;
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
        var retakes = mock(StoryboardRetakeMapper.class);
        var media = mock(RetakeMedia.class);
        var jobs = mock(MediaJobRepository.class);
        var json = new CanvasJson(new ObjectMapper());
        var tasks = new RetakeTasks(generation, retakes, mock(GenerationJobCommands.class),
                media, mock(MediaJobMapper.class), jobs, json);
        var scope = new Scope(23, 134, 595, new CanvasActor(1, null));
        var draft = new RetakeDraft();
        var history = new Source("hand", 1);
        when(media.available(scope, "hand", MediaKind.VIDEO)).thenReturn(Optional.of(history));
        draft.candidates.add(new Candidate("old", new Range(264, 336), 0, history, null, null, null, null));
        draft.candidates.add(new Candidate("new", new Range(60, 66), 0, null, null, "submission", "task",
                json.object(Map.of("seconds", 5))));
        var start = LocalDateTime.of(2026, 12, 15, 8, 0);
        when(retakes.tasks(23, 1, List.of("submission"))).thenReturn(List.of(
                new TaskStatus("submission", "FAILED", false, "FAILED", false,
                        start.plusSeconds(28), 2, start, null)));
        draft.previews.addAll(List.of("failed", "retried"));
        when(retakes.composeMillis(23, 1, draft.previews)).thenReturn(2000L);

        var view = tasks.view(scope, draft);
        assertThat(view.at("/candidates/0/submittedSeconds").longValue()).isZero();
        assertThat(view.at("/candidates/1/state").textValue()).isEqualTo("FAILED");
        assertThat(view.get("submittedSeconds").longValue()).isEqualTo(10);
        assertThat(view.get("generationMillis").longValue()).isEqualTo(28000);
        assertThat(view.get("composeMillis").longValue()).isEqualTo(2000);
        assertThat(view.get("adoptedFrames").intValue()).isZero();
    }
}
