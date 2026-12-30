package com.stonewu.fusion.service.ai;

import com.stonewu.fusion.entity.ai.ApiConfig;
import org.springframework.http.HttpHeaders;

public final class ProviderAuthorization {
    private ProviderAuthorization() {
    }

    public static String bearer(ApiConfig config) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(config.getApiKey());
        return headers.getFirst(HttpHeaders.AUTHORIZATION);
    }
}
