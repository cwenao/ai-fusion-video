package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;

@Component
@Slf4j
@RequiredArgsConstructor
public class OrcaContactSheet {
    private final Phase2aManagedMediaHelper media;
    private final Phase2bOwnershipValidator ownership;

    public Optional<String> thumbnail(DecisionInboxEntity row) {
        MediaIoBoundary.requireOutsideTransaction();
        if (!TargetKinds.SHOT.equals(row.getTargetKind()) || row.getTargetId() == null || row.getRequestedBy() == null) {
            return Optional.empty();
        }
        Path source = null;
        Path output = null;
        try {
            var shot = ownership.findOwnedShot(row.getProjectId(), row.getTargetId());
            String ref = Phase2aManagedMediaHelper.shotVideoReference(shot);
            if (ref == null) {
                return Optional.empty();
            }
            source = media.copyManagedMediaToTemp(row.getProjectId(), ref, new CanvasActor(row.getRequestedBy(), null),
                    "orca-source-", ".mp4");
            var probe = media.probeFile(source);
            if (!probe.hasVideo() || probe.durationSec() <= 0) {
                return Optional.empty();
            }
            output = Files.createTempFile("orca-sheet-", ".jpg");
            for (int width : List.of(448, 320, 192)) {
                String filter = "fps=4/" + probe.durationSec() + ",scale=" + width + ":-2,tile=2x2";
                media.runFfmpeg(List.of("-i", source.toString(), "-an", "-vf", filter, "-frames:v", "1",
                        "-q:v", width == 448 ? "5" : "12", "-threads", "1", output.toString()), 15);
                if (Files.size(output) > 0 && Files.size(output) <= 61416) {
                    return Optional.of("data:image/jpeg;base64," + Base64.getEncoder().encodeToString(Files.readAllBytes(output)));
                }
            }
        } catch (IOException | RuntimeException error) {
            log.warn("审批联系表不可用 decisionId={} type={}", row.getId(), error.getClass().getSimpleName());
        } finally {
            media.deleteQuietly(source);
            media.deleteQuietly(output);
        }
        return Optional.empty();
    }
}
