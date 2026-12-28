package com.stonewu.fusion.controller.supervision;

import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.supervision.CompliancePolicyService;
import com.stonewu.fusion.service.supervision.CompliancePolicyService.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/supervision/platform")
public class CompliancePlatformController {
    private final CompliancePolicyService policies;

    @PostMapping("/compliance-rule-packs")
    public CommonResult<Result<Integer>> publish(@RequestBody CompliancePolicyService.Publication request) {
        return CommonResult.success(new Result<>(policies.publishPlatform(request)));
    }
}
