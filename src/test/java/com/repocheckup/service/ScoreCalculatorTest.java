package com.repocheckup.service;

import com.repocheckup.model.CompletenessSummary;
import com.repocheckup.model.Finding;
import com.repocheckup.model.ScoreResult;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScoreCalculatorTest {

    private final ScoreCalculator calculator = new ScoreCalculator();

    private CompletenessSummary summary(String readme, String depManifest, List<String> startup,
                                        boolean envExample, boolean license, boolean ci) {
        return new CompletenessSummary(readme, depManifest, startup, envExample, license, ci);
    }

    private CompletenessSummary perfectSummary() {
        return summary("good", "pom.xml", List.of("README.md (scripts.start)"),
                true, true, true);
    }

    @Test
    void perfectRepoShouldScoreFullWithBonusCapped() {
        ScoreResult result = calculator.calculate(List.of(), perfectSummary());
        assertEquals(100, result.total());
        assertEquals("A", result.grade());
        assertFalse(result.veto());
        assertEquals(3, result.dimensions().size());
    }

    @Test
    void missingReadmeAndDepsAndStartupShouldCost40() {
        CompletenessSummary empty = summary(null, null, List.of(), false, false, false);
        ScoreResult result = calculator.calculate(List.of(), empty);
        assertEquals(0, result.dimensions().get(0).score());
        assertEquals(100 - 40, result.total());
        assertEquals("C", result.grade());
    }

    @Test
    void thinReadmeShouldCostLessThanMissing() {
        CompletenessSummary thin = summary("thin", "pom.xml", List.of("Dockerfile"), false, false, false);
        ScoreResult result = calculator.calculate(List.of(), thin);
        assertEquals(40 - 7, result.dimensions().get(0).score());
    }

    @Test
    void highConfidenceSecretShouldTriggerVeto() {
        Finding secret = Finding.of("SEC-SK", "secret", "high", "high",
                "src/main/java/Config.java", 10, "sk-ab****wxyz", "移除硬编码密钥");
        ScoreResult result = calculator.calculate(List.of(secret), perfectSummary());
        assertTrue(result.veto());
        assertEquals(40, result.total());
        assertEquals("D", result.grade());
    }

    @Test
    void envfileCommitShouldNotTriggerVeto() {
        Finding envfile = Finding.of("SEC-ENVFILE", "secret", "high", "high",
                ".env", 0, ".env 被提交", "从仓库移除 .env");
        ScoreResult result = calculator.calculate(List.of(envfile), perfectSummary());
        assertFalse(result.veto());
        assertEquals(40 - 10, result.dimensions().get(1).score());
        assertEquals("A", result.grade());
    }

    @Test
    void secretDeductionShouldBeCappedAt25() {
        List<Finding> threeHighSecrets = List.of(
                Finding.of("SEC-SK", "secret", "high", "high", "a.java", 1, "sk-ab****wxyz", "建议"),
                Finding.of("SEC-AWS", "secret", "high", "high", "b.java", 2, "AKIA****WXYZ", "建议"),
                Finding.of("SEC-GH", "secret", "high", "high", "c.java", 3, "ghp_****wxyz", "建议"));
        ScoreResult result = calculator.calculate(threeHighSecrets, perfectSummary());
        assertEquals(40 - 25, result.dimensions().get(1).score());
    }

    @Test
    void lowConfidenceSecretShouldNotAffectScore() {
        Finding generic = Finding.of("SEC-GENERIC", "secret", "low", "low",
                "docs/manual.md", 5, "password = ******", "建议");
        ScoreResult result = calculator.calculate(List.of(generic), perfectSummary());
        assertEquals(40, result.dimensions().get(1).score());
        assertFalse(result.veto());
    }

    @Test
    void aggregatedWindowsScriptsShouldUseCountAndCap() {
        Finding aggregated = new Finding("WIN-SCRIPT", "windows-script", "low", "high",
                "run.bat", 0, "run.bat 等 10 个 Windows 脚本", "建议", 10);
        ScoreResult result = calculator.calculate(List.of(aggregated), perfectSummary());
        assertEquals(20 - 10, result.dimensions().get(2).score());
    }

    @Test
    void hardcodedPathDocHitsShouldBeDownweighted() {
        Finding docHit = Finding.of("PATH-HARDCODED", "hardcoded-path", "info", "high",
                "docs/usage.md", 8, "C:\\Users\\demo\\app", "建议");
        Finding srcHit = Finding.of("PATH-HARDCODED", "hardcoded-path", "medium", "high",
                "src/main/java/Job.java", 20, "/Users/dev/tmp", "建议");
        ScoreResult result = calculator.calculate(List.of(docHit, srcHit), perfectSummary());
        assertEquals(20 - 1 - 3, result.dimensions().get(2).score());
    }

    @Test
    void bonusItemsShouldAddUp() {
        CompletenessSummary thinReadme = summary("thin", "pom.xml", List.of("Dockerfile"),
                false, false, false);
        assertEquals(93, calculator.calculate(List.of(), thinReadme).total());

        CompletenessSummary withBonus = summary("thin", "pom.xml", List.of("Dockerfile"),
                true, true, false);
        assertEquals(97, calculator.calculate(List.of(), withBonus).total());
    }

    @Test
    void gradeMappingShouldFollowSpec() {
        assertEquals("C", calculator.calculate(List.of(), summary(null, null, List.of(), false, false, false)).grade());
    }
}
