package com.repocheckup.service.rule;

import com.repocheckup.config.ScanProperties;
import com.repocheckup.model.Finding;
import com.repocheckup.service.ScanContext;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WindowsScriptRuleTest {

    private final WindowsScriptRule rule = new WindowsScriptRule();

    private ScanContext ctxWithPaths(List<String> paths) {
        return new ScanContext(null, paths, new ScanProperties(List.of("github.com"), "work", "reports",
                60, 60, 8000, 512, 5, 200, List.of(".git"), List.of(".png")));
    }

    @Test
    void buildWrapperScriptsShouldBeExcluded() {
        ScanContext ctx = ctxWithPaths(List.of("mvnw.cmd", "gradlew.bat", "mvnw", "gradlew"));
        assertEquals(0, rule.apply(ctx).size());
    }

    @Test
    void realWindowsScriptsShouldBeListed() {
        ScanContext ctx = ctxWithPaths(List.of("setup.ps1", "deploy.bat", "install.vbs", "run.cmd"));
        List<Finding> findings = rule.apply(ctx);
        assertEquals(4, findings.size());
    }

    @Test
    void moreThanFiveHitsShouldBeAggregated() {
        List<String> paths = List.of("a.bat", "b.bat", "c.bat", "d.bat", "e.bat", "f.bat");
        ScanContext ctx = ctxWithPaths(paths);
        List<Finding> findings = rule.apply(ctx);
        assertEquals(1, findings.size());
        assertEquals(6, findings.get(0).count());
    }
}
