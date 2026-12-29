package com.stonewu.fusion.controller.generation;

import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.supervision.kernel.ProviderCallbacks;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.nio.charset.StandardCharsets;

@RestController
@RequiredArgsConstructor
public class ProviderCallbackController {
    private final ProviderCallbacks callbacks;

    @PostMapping("/api/generation/callbacks/{provider}")
    public CommonResult<Boolean> callback(@PathVariable String provider, @RequestHeader(value = "X-Fusion-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "X-Fusion-Signature", required = false) String signature, @RequestBody(required = false) byte[] raw) {
        var notice = callbacks.verify(provider, timestamp, signature, raw == null ? "" : new String(raw, StandardCharsets.UTF_8));
        return CommonResult.success(callbacks.accept(provider, notice));
    }
}
