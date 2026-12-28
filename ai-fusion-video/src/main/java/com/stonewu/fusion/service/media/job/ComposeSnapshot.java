package com.stonewu.fusion.service.media.job;

import com.stonewu.fusion.service.media.model.MediaSourceReference;
import java.util.List;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService.Ticket;

public record ComposeSnapshot(List<MediaSourceReference> clips, Bgm bgm, Ticket delivery) {
    public record Bgm(long apiConfigId, String configHash, String prompt, double volume, boolean sfx,
                      int timeoutSeconds, int pollSeconds) {
    }
}
