package com.stonewu.fusion.controller.storyboard;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.storyboard.retake.RetakeOperation;
import com.stonewu.fusion.service.storyboard.retake.StoryboardRetakes;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/storyboard/retakes")
@RequiredArgsConstructor
public class StoryboardRetakeController {
    private final CanvasActorResolver actors;
    private final StoryboardRetakes retakes;

    @PostMapping("/{operation}")
    public CommonResult<ObjectNode> execute(@PathVariable RetakeOperation operation, @RequestBody ObjectNode input) {
        return CommonResult.success(retakes.execute(operation, input, actors.current()));
    }
}
