package com.repocheckup.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "scan")
public record ScanProperties(
        List<String> allowedHosts,
        String workDir,
        String reportDir,
        int cloneTimeoutSeconds,
        int scanTimeoutSeconds,
        int maxFiles,
        int maxFileSizeKb,
        int maxFindingsPerFile,
        int maxFindingsPerRepo,
        List<String> skipDirs,
        List<String> skipExtensions
) {
}
