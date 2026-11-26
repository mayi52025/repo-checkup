package com.repocheckup.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "ai")
public record AiProperties(
        boolean enabled,
        String provider,
        String baseUrl,
        String model,
        String apiKey,
        int timeoutSeconds
) {
}
