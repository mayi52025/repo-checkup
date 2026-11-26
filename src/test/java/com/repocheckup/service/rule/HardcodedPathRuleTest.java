package com.repocheckup.service.rule;

import com.repocheckup.config.ScanProperties;
import com.repocheckup.model.Finding;
import com.repocheckup.service.ScanContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HardcodedPathRuleTest {

    @TempDir
    Path tempDir;

    private HardcodedPathRule rule;

    @BeforeEach
    void setUp() {
        rule = new HardcodedPathRule();
    }

    private ScanContext ctxWith(String file, String content) throws IOException {
        Path resolved = tempDir.resolve(file);
        Files.createDirectories(resolved.getParent());
        Files.writeString(resolved, content);
        return new ScanContext(tempDir, List.of(file), scanProps());
    }

    private ScanProperties scanProps() {
        return new ScanProperties(List.of("github.com"), "work", "reports",
                60, 60, 8000, 512, 5, 200, List.of(".git"), List.of(".png"));
    }

    @Test
    void redirectUriShouldNotBeFlagged() throws IOException {
        ScanContext ctx = ctxWith("src/OwnerController.java",
                "return \"redirect:/owners/\" + ownerId;");
        assertEquals(0, rule.apply(ctx).size());
    }

    @Test
    void jdbcUrlShouldNotBeFlagged() throws IOException {
        ScanContext ctx = ctxWith("src/application.properties",
                "spring.datasource.url=jdbc:postgresql://localhost/petclinic");
        assertEquals(0, rule.apply(ctx).size());
    }

    @Test
    void dockerVolumeRelativePrefixShouldNotBeFlagged() throws IOException {
        ScanContext ctx = ctxWith("docker-compose.yml",
                "- ./conf.d:/etc/mysql/conf.d");
        assertEquals(0, rule.apply(ctx).size());
    }

    @Test
    void regexEscapeFragmentShouldNotBeFlagged() throws IOException {
        ScanContext ctx = ctxWith("src/RegexTest.java", "assertLines(\"a\", \"d:\\n\");");
        assertEquals(0, rule.apply(ctx).size());
    }

    @Test
    void mavenWrapperFilesShouldBeWhitelisted() throws IOException {
        ScanContext ctx = ctxWith("mvnw", "MAVEN_PROJECTBASEDIR=${MAVEN_PROJECTBASEDIR:-$HOME/.m2/wrapper}");
        assertEquals(0, rule.apply(ctx).size());
    }

    @Test
    void realWindowsPathShouldBeFlagged() throws IOException {
        ScanContext ctx = ctxWith("src/Job.java", "String dir = \"D:\\\\repo-checkup\\\\data\";");
        List<Finding> findings = rule.apply(ctx);
        assertEquals(1, findings.size());
        assertTrue(findings.get(0).snippet().startsWith("D:"));
    }

    @Test
    void realSingleSegmentWindowsPathShouldBeFlagged() throws IOException {
        ScanContext ctx = ctxWith("src/Job.java", "setOutDir(\"C:\\\\temp\");");
        List<Finding> findings = rule.apply(ctx);
        assertEquals(1, findings.size());
        assertTrue(findings.get(0).snippet().startsWith("C:"));
    }

    @Test
    void realUnixUserPathShouldBeFlagged() throws IOException {
        ScanContext ctx = ctxWith("src/Loader.java", "load(\"/home/dev/projects/app/config.yml\");");
        List<Finding> findings = rule.apply(ctx);
        assertEquals(1, findings.size());
        assertTrue(findings.get(0).snippet().contains("/home/dev"));
    }

    @Test
    void docHitShouldBeDowngradedToInfo() throws IOException {
        ScanContext ctx = ctxWith("docs/usage.md", "默认输出目录是 C:\\\\output\\\\reports 目录");
        List<Finding> findings = rule.apply(ctx);
        assertEquals(1, findings.size());
        assertEquals("info", findings.get(0).severity());
    }
}
