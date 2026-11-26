package com.repocheckup.model;

public record Finding(
        String ruleId,
        String category,
        String severity,
        String confidence,
        String file,
        int line,
        String snippet,
        String suggestion,
        int count
) {
    public static Finding of(String ruleId, String category, String severity, String confidence,
                             String file, int line, String snippet, String suggestion) {
        return new Finding(ruleId, category, severity, confidence, file, line, snippet, suggestion, 1);
    }
}
