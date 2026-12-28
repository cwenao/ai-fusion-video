package com.stonewu.fusion.controller.supervision;

import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.supervision.SupervisionException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import com.stonewu.fusion.service.supervision.CompliancePolicyService;
import com.stonewu.fusion.service.supervision.CompliancePolicyService.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/supervision/platform")
public class CompliancePlatformController {
    private final SupervisionExceptionHandler errors;
    private final CompliancePolicyService policies;

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<CommonResult<Map<String, Object>>> invalidRequest() {
        return errors.handleSupervisionException(SupervisionException.invalid("请检查请求中的编号、列表和字段格式"));
    }

    @PostMapping("/compliance-rule-packs")
    public CommonResult<Result<Integer>> publish(@RequestBody CompliancePolicyService.Publication request) {
        return CommonResult.success(new Result<>(policies.publishPlatform(request)));
    }
}
