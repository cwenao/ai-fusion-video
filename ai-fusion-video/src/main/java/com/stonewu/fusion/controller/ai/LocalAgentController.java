package com.stonewu.fusion.controller.ai;

import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.ai.catalog.ProviderSetupResult;
import com.stonewu.fusion.service.ai.codex.CodexCliRuntime;
import com.stonewu.fusion.service.ai.codex.CodexLocalAgentService;
import com.stonewu.fusion.service.ai.codex.CodexLoginService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ai/local-agents/codex")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class LocalAgentController {
    private final CodexLocalAgentService agents;
    private final CodexLoginService login;

    @GetMapping
    public CommonResult<CodexCliRuntime.Discovery> discover() {
        return CommonResult.success(agents.discover());
    }

    @PostMapping
    public CommonResult<ProviderSetupResult> add() {
        return CommonResult.success(agents.add());
    }

    @PostMapping("/login")
    public ResponseEntity<CommonResult<CodexLoginService.DeviceCode>> startLogin() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResult.success(login.start()));
    }

    @GetMapping("/login/{loginId}")
    public CommonResult<CodexLoginService.LoginStatus> loginStatus(@PathVariable String loginId) {
        return CommonResult.success(login.status(loginId));
    }

    @DeleteMapping("/login/{loginId}")
    public CommonResult<CodexLoginService.LoginStatus> cancelLogin(@PathVariable String loginId) {
        return CommonResult.success(login.cancel(loginId));
    }

    @PostMapping("/logout")
    public CommonResult<CodexCliRuntime.Discovery> logout() {
        return CommonResult.success(login.logout());
    }
}
