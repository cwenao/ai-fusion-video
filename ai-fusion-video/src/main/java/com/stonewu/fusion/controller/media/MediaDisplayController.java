package com.stonewu.fusion.controller.media;

import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.media.MediaDisplay;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class MediaDisplayController {
    private final CanvasActorResolver actors;
    private final MediaDisplay display;

    @PostMapping("/api/media-resources/{id}/display")
    public ResponseEntity<CommonResult<MediaDisplay.Display>> display(@PathVariable String id,
            @RequestParam(defaultValue = "false") boolean asset) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
                .body(CommonResult.success(display.issue(id, actors.current(), asset)));
    }
}
