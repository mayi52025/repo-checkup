package com.repocheckup.service.rule;

import com.repocheckup.config.ScanProperties;
import com.repocheckup.model.Finding;
import com.repocheckup.service.ScanContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecretRuleTest {

    @TempDir
    Path tempDir;

    private final SecretRule rule = new SecretRule();

    private ScanContext ctxWith(String file, String content) throws IOException {
        Path resolved = tempDir.resolve(file);
        if (resolved.getParent() != null) {
            Files.createDirectories(resolved.getParent());
        }
        Files.writeString(resolved, content);
        return new ScanContext(tempDir, List.of(file), scanProps());
    }

    private ScanProperties scanProps() {
        return new ScanProperties(List.of("github.com"), "work", "reports",
                60, 60, 8000, 512, 5, 200, List.of(".git"), List.of(".png"));
    }

    @Test
    void openAiStyleKeyShouldBeFlaggedAsHigh() throws IOException {
        String key = "sk-proj-Xq7Fz3Rt9Wv2Yb5Nd8Kp1Mj4Lh6Gc0Sa";
        ScanContext ctx = ctxWith("src/Client.java", "client.setApiKey(\"" + key + "\");");
        List<Finding> findings = rule.apply(ctx);
        assertEquals(1, findings.size());
        assertEquals("SEC-SK", findings.get(0).ruleId());
        assertEquals("high", findings.get(0).severity());
        assertTrue(findings.get(0).snippet().contains("****"));
        assertFalse(findings.get(0).snippet().contains(key), "完整密钥值不能出现在报告中");
    }

    @Test
    void awsAndGithubKeysShouldBeFlagged() throws IOException {
        ScanContext ctx = ctxWith("src/AwsClient.java",
                "aws.access-key=AKIAIOSFODNN7REALKEY\n"
                        + "token=ghp_AbCdEf1234567890AbCdEf1234567890AB");
        List<Finding> findings = rule.apply(ctx);
        assertEquals(2, findings.size());
    }

    @Test
    void privateKeyBlockShouldBeFlagged() throws IOException {
        ScanContext ctx = ctxWith("certs/key.pem", "-----BEGIN RSA PRIVATE KEY-----\nMIIE...\n-----END RSA PRIVATE KEY-----");
        List<Finding> findings = rule.apply(ctx);
        assertTrue(findings.stream().anyMatch(f -> f.ruleId().equals("SEC-KEYBLOCK")));
        assertTrue(findings.stream().anyMatch(f -> f.ruleId().equals("SEC-KEYFILE")));
    }

    @Test
    void placeholderValuesShouldBeExcluded() throws IOException {
        ScanContext ctx = ctxWith("src/Demo.java",
                "client.setApiKey(\"sk-your-api-key-here-1234567890\");\n"
                        + "apiKey = \"example-key-1234567890abcdef\";");
        assertEquals(0, rule.apply(ctx).size());
    }

    @Test
    void lowEntropyGenericValueShouldBeExcluded() throws IOException {
        ScanContext ctx = ctxWith("src/Config.java", "password = \"aaaaaaaaaaaaaaaa\";");
        assertEquals(0, rule.apply(ctx).size());
    }

    @Test
    void committedEnvFileShouldBeFlaggedButEnvExampleShouldNot() throws IOException {
        ScanContext envCtx = ctxWith("config/.env", "API_KEY=realvalue");
        List<Finding> envFindings = rule.apply(envCtx);
        assertEquals(1, envFindings.size());
        assertEquals("SEC-ENVFILE", envFindings.get(0).ruleId());

        ScanContext exampleCtx = ctxWith("config/.env.example", "API_KEY=your-api-key");
        assertEquals(0, rule.apply(exampleCtx).size());
    }

    @Test
    void docHitShouldBeDowngradedToMedium() throws IOException {
        ScanContext ctx = ctxWith("README.md",
                "配置示例：client.setApiKey(\"sk-proj-Xq7Fz3Rt9Wv2Yb5Nd8Kp1Mj4Lh6Gc0Sa\");");
        List<Finding> findings = rule.apply(ctx);
        assertEquals(1, findings.size());
        assertEquals("medium", findings.get(0).confidence());
        assertEquals("medium", findings.get(0).severity());
    }

    @Test
    void maskedSnippetShouldKeepFirstAndLast4() throws IOException {
        String key = "sk-proj-Xq7Fz3Rt9Wv2Yb5Nd8Kp1Mj4Lh6Gc0Sa";
        ScanContext ctx = ctxWith("src/Client.java", "client.setApiKey(\"" + key + "\");");
        String snippet = rule.apply(ctx).get(0).snippet();
        assertTrue(snippet.startsWith("sk-p"));
        assertTrue(snippet.endsWith("c0Sa"));
    }
}
