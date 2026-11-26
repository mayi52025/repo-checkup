package com.repocheckup.service;

import com.repocheckup.model.CompletenessSummary;
import com.repocheckup.model.DimensionScore;
import com.repocheckup.model.Finding;
import com.repocheckup.model.ScoreResult;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 按 docs/scoring-model.md v1.0 实现的评分器。
 * 规则：分维度扣分并各自封顶，加分项封顶 100，高置信密钥命中触发一票否决。
 */
@Service
public class ScoreCalculator {

    private static final int MAX_COMPLETENESS = 40;
    private static final int MAX_SECURITY = 40;
    private static final int MAX_PORTABILITY = 20;

    private static final int README_MISSING = 15;
    private static final int README_THIN = 7;
    private static final int DEPS_MISSING = 15;
    private static final int STARTUP_MISSING = 10;

    private static final int SECRET_HIGH = 15;
    private static final int SECRET_MEDIUM = 8;
    private static final int SECRET_CAP = 25;
    private static final int ENVFILE_PENALTY = 10;
    private static final int KEYFILE_PENALTY = 5;
    private static final int KEYFILE_CAP = 5;

    private static final int WIN_SCRIPT_PENALTY = 2;
    private static final int WIN_SCRIPT_CAP = 10;
    private static final int PATH_SOURCE_PENALTY = 3;
    private static final int PATH_DOC_PENALTY = 1;
    private static final int PATH_CAP = 10;

    private static final int BONUS_ENV_EXAMPLE = 2;
    private static final int BONUS_LICENSE = 2;
    private static final int BONUS_CI = 1;

    private static final int VETO_TOTAL_CAP = 40;

    public ScoreResult calculate(List<Finding> findings, CompletenessSummary summary) {
        int completeness = Math.max(0, MAX_COMPLETENESS - completenessDeduction(summary));

        int secretDeduction = 0;
        int envfileDeduction = 0;
        int keyfileDeduction = 0;
        int winDeduction = 0;
        int pathDeduction = 0;
        boolean veto = false;

        for (Finding f : findings) {
            int weight = Math.max(1, f.count());
            switch (f.category()) {
                case "secret" -> {
                    if (!"SEC-ENVFILE".equals(f.ruleId()) && "high".equals(f.confidence())) {
                        veto = true;
                    }
                    switch (f.ruleId()) {
                        case "SEC-ENVFILE" -> envfileDeduction += ENVFILE_PENALTY;
                        case "SEC-KEYFILE" -> keyfileDeduction += KEYFILE_PENALTY * weight;
                        default -> secretDeduction += secretPerFinding(f.confidence()) * weight;
                    }
                }
                case "windows-script" -> winDeduction += WIN_SCRIPT_PENALTY * weight;
                case "hardcoded-path" -> pathDeduction +=
                        ("info".equals(f.severity()) ? PATH_DOC_PENALTY : PATH_SOURCE_PENALTY) * weight;
                default -> { }
            }
        }

        int security = Math.max(0, MAX_SECURITY
                - Math.min(SECRET_CAP, secretDeduction)
                - Math.min(ENVFILE_PENALTY, envfileDeduction)
                - Math.min(KEYFILE_CAP, keyfileDeduction));
        int portability = Math.max(0, MAX_PORTABILITY
                - Math.min(WIN_SCRIPT_CAP, winDeduction)
                - Math.min(PATH_CAP, pathDeduction));

        int bonus = 0;
        if (summary.envExample()) {
            bonus += BONUS_ENV_EXAMPLE;
        }
        if (summary.license()) {
            bonus += BONUS_LICENSE;
        }
        if (summary.ci()) {
            bonus += BONUS_CI;
        }

        int total = Math.min(100, completeness + security + portability + bonus);
        if (veto) {
            total = Math.min(total, VETO_TOTAL_CAP);
        }

        List<DimensionScore> dimensions = List.of(
                new DimensionScore("completeness", "上手完备性", completeness, MAX_COMPLETENESS),
                new DimensionScore("security", "安全风险", security, MAX_SECURITY),
                new DimensionScore("portability", "跨平台兼容性", portability, MAX_PORTABILITY));
        return new ScoreResult(total, gradeOf(total, veto), veto, dimensions);
    }

    private int completenessDeduction(CompletenessSummary s) {
        int deduction = 0;
        if (s.readme() == null) {
            deduction += README_MISSING;
        } else if ("thin".equals(s.readme())) {
            deduction += README_THIN;
        }
        if (s.depManifest() == null) {
            deduction += DEPS_MISSING;
        }
        if (s.startupEntries() == null || s.startupEntries().isEmpty()) {
            deduction += STARTUP_MISSING;
        }
        return deduction;
    }

    private int secretPerFinding(String confidence) {
        return switch (confidence) {
            case "high" -> SECRET_HIGH;
            case "medium" -> SECRET_MEDIUM;
            default -> 0;
        };
    }

    private String gradeOf(int total, boolean veto) {
        if (veto || total < 50) {
            return "D";
        }
        if (total >= 85) {
            return "A";
        }
        if (total >= 70) {
            return "B";
        }
        return "C";
    }
}
