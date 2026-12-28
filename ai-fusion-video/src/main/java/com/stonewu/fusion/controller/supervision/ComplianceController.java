package com.stonewu.fusion.controller.supervision;

import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.supervision.SupervisionException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import com.stonewu.fusion.service.supervision.CompliancePolicyService;
import com.stonewu.fusion.service.supervision.CompliancePolicyService.Result;
import com.stonewu.fusion.service.supervision.ComplianceSignOffGate;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/supervision/projects/{projectId}")
public class ComplianceController {
    private final SupervisionExceptionHandler errors;
    private final CompliancePolicyService policies;
    private final ComplianceSignOffGate gate;

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<CommonResult<Map<String, Object>>> invalidRequest() {
        return errors.handleSupervisionException(SupervisionException.invalid("请检查请求中的编号、列表和字段格式"));
    }

    @PostMapping("/compliance-rule-packs")
    public CommonResult<Result<Integer>> publish(@PathVariable long projectId,
                                                  @RequestBody CompliancePolicyService.Publication request) {
        return CommonResult.success(new Result<>(policies.publish(projectId, request)));
    }

    @PutMapping("/platform-rule-pack")
    public CommonResult<Result<Integer>> bind(@PathVariable long projectId,
                                              @RequestBody CompliancePolicyService.Binding request) {
        return CommonResult.success(new Result<>(policies.bindPlatform(projectId, request)));
    }

    @PutMapping("/compliance-roles/{userId}")
    public CommonResult<Result<Boolean>> role(@PathVariable long projectId, @PathVariable long userId,
                                               @RequestParam boolean enabled) {
        policies.assign(projectId, userId, enabled);
        return CommonResult.success(new Result<>(enabled));
    }

    @PutMapping("/shots/{shotId}/provenance")
    public CommonResult<Result<CompliancePolicyService.Provenance>> provenance(@PathVariable long projectId,
            @PathVariable long shotId, @RequestParam CompliancePolicyService.Provenance type) {
        policies.register(projectId, shotId, type);
        return CommonResult.success(new Result<>(type));
    }

    @GetMapping("/delivery-snapshots/{snapshotId}")
    public CommonResult<Result<ComplianceSignOffGate.View>> view(@PathVariable long projectId,
                                                                 @PathVariable long snapshotId) {
        return CommonResult.success(new Result<>(gate.view(projectId, snapshotId)));
    }

    @PostMapping("/delivery-snapshots/{snapshotId}/compliance-signoff")
    public CommonResult<Result<ComplianceSignOffGate.View>> sign(@PathVariable long projectId,
            @PathVariable long snapshotId, @RequestBody ComplianceSignOffGate.Request request) {
        return CommonResult.success(new Result<>(gate.sign(projectId, snapshotId, request)));
    }
}
