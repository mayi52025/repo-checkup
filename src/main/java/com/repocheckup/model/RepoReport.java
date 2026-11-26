package com.repocheckup.model;

import java.util.List;

public record RepoReport(
        String repoUrl,
        String branch,
        String commitSha,
        String scannedAt,
        ScoreResult score,
        CompletenessSummary completeness,
        List<Finding> findings,
        ScanStats stats,
        AiAdvice aiAdvice
) {
}
