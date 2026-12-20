package com.stonewu.fusion.controller.ai;

import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.security.SecurityUtils;
import com.stonewu.fusion.service.production.DeviceGroups;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/ai/device-groups")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class DeviceGroupController {
    private final DeviceGroups devices;

    @GetMapping
    public CommonResult<Object> board(@RequestParam(defaultValue = "") String group,
                                      @RequestParam(defaultValue = "1") int page) {
        return CommonResult.success(devices.board(group, page));
    }

    @PostMapping("/confirm")
    public CommonResult<Object> confirm(@Valid @RequestBody DeviceGroups.Evidence input) {
        return CommonResult.success(devices.confirm(SecurityUtils.requireCurrentUserId(), input));
    }

    @PostMapping("/external")
    public CommonResult<Object> external(@Valid @RequestBody DeviceGroups.Decision input) {
        return CommonResult.success(devices.decide(SecurityUtils.requireCurrentUserId(), input));
    }
}
