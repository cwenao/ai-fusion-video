package com.stonewu.fusion.controller.system;

import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.system.ComfyUiConnectivityProbe;
import com.stonewu.fusion.service.system.CredentialMigrationService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/system/security")
public class SecurityOperationsController {
    private final CredentialMigrationService migration;
    private final ComfyUiConnectivityProbe probe;

    public record Migration(Boolean dryRun) {
    }

    @PostMapping("/credentials/migrate")
    public CommonResult<Map<String, CredentialMigrationService.Counts>> migrate(
            @RequestBody(required = false) Migration request) {
        return CommonResult.success(migration.migrate(request == null || !Boolean.FALSE.equals(request.dryRun())));
    }

    @GetMapping("/comfyui/{configId}/probe")
    public CommonResult<ComfyUiConnectivityProbe.Result> probe(@PathVariable long configId) {
        return CommonResult.success(probe.probe(configId));
    }
}
