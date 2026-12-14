package com.stonewu.fusion.controller.ai;

import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.ai.catalog.ProviderSetupResult;
import com.stonewu.fusion.service.ai.codex.CodexCliRuntime;
import com.stonewu.fusion.service.ai.codex.CodexLocalAgentService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ai/local-agents/codex")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class LocalAgentController {
    private final CodexLocalAgentService agents;

    @GetMapping
    public CommonResult<CodexCliRuntime.Discovery> discover() {
        return CommonResult.success(agents.discover());
    }

    @PostMapping
    public CommonResult<ProviderSetupResult> add() {
        return CommonResult.success(agents.add());
    }
}
