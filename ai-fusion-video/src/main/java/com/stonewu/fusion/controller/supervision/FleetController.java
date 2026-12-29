package com.stonewu.fusion.controller.supervision;

import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.supervision.FleetService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/supervision/fleet")
@RequiredArgsConstructor
public class FleetController {
    private final FleetService fleet;

    @GetMapping("/overview")
    public CommonResult<FleetService.Overview> overview() {
        return CommonResult.success(fleet.overview());
    }

    @PutMapping("/budget")
    public CommonResult<Boolean> configure(@RequestBody FleetService.Limit request) {
        fleet.configure(request);
        return CommonResult.success(true);
    }
}
