package com.stonewu.fusion.service.supervision;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

class Wave8FrameTests {
    @Test
    void shortestCoverageAndImpossibleDuration() {
        var frames = ShotFrames.of(3.5, 24);
        assertThat(frames.frames()).isEqualTo(84);
        assertThat(frames.purchase(List.of(8, 4, 6, 5, 10))).isEqualTo(4);
        assertThat(new ShotFrames(97, 24).purchase(List.of(4, 5))).isEqualTo(5);
        assertThatThrownBy(() -> frames.purchase(List.of(2, 3))).isInstanceOf(SupervisionException.class);
    }

    @Test
    void retryKeepsThePurchasedTierEvenWhenTheModelDefaultsOfferShorterClips() {
        var quote = new ObjectMapper().createObjectNode().put("targetFrames", 84).put("targetFps", 24)
                .put("purchasedSeconds", 6);
        assertThat(ShotFrames.purchased(quote, "veo")).isEqualTo(6);
    }

    @Test
    void rejectsOnlyDisagreeingAnchors() {
        assertThat(ShotFrames.anchor("new", null, true)).isEqualTo("new");
        assertThat(ShotFrames.anchor(null, "old", true)).isEqualTo("old");
        assertThat(ShotFrames.anchor("same", "same", true)).isEqualTo("same");
        assertThatThrownBy(() -> ShotFrames.anchor("new", "old", true))
                .isInstanceOfSatisfying(SupervisionException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("FIRST_FRAME_FIELD_CONFLICT"));
    }

    @Test
    void clipPurchasedSecondsToExactOutputFrames(@TempDir Path directory) throws Exception {
        var target = ShotFrames.of(3.5, 24);
        var output = directory.resolve("cut.mp4").toString();
        var process = new ProcessBuilder("ffmpeg", "-v", "error", "-f", "lavfi", "-i",
                "testsrc2=size=128x72:rate=30:duration=" + target.purchase(List.of(4, 5)),
                "-vf", "fps=" + target.fps(), "-frames:v", String.valueOf(target.frames()), output).start();
        assertThat(process.waitFor()).isZero();
        var probe = new ProcessBuilder("ffprobe", "-v", "error", "-count_frames", "-select_streams", "v:0",
                "-show_entries", "stream=nb_read_frames", "-of", "csv=p=0", output).start();
        assertThat(probe.inputReader().readLine()).isEqualTo("84");
        assertThat(probe.waitFor()).isZero();
    }
}
