package com.repocheckup.service;

import com.repocheckup.model.CompletenessSummary;
import com.repocheckup.model.Finding;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class CompletenessChecker {

    public record CompletenessResult(CompletenessSummary summary, List<Finding> findings) {
    }

    private static final Pattern README = Pattern.compile("(?i)^readme(\\.(md|rst|txt|adoc|org))?$");
    private static final Pattern LICENSE = Pattern.compile("(?i)^(license|licence|copying)(\\.\\w+)?$");

    private static final Set<String> DEP_MANIFESTS = Set.of(
            "package.json", "requirements.txt", "pyproject.toml", "pipfile", "pipfile.lock",
            "pom.xml", "build.gradle", "build.gradle.kts", "go.mod", "cargo.toml", "gemfile", "composer.json");

    private static final Set<String> STARTUP_FILES = Set.of(
            "dockerfile", "docker-compose.yml", "docker-compose.yaml", "makefile",
            "manage.py", "main.py", "app.py", "mvnw", "gradlew", "main.go");

    private static final Set<String> ENV_EXAMPLES = Set.of(".env.example", ".env.sample", ".env.template");

    private static final int README_MIN_CHARS = 200;
    private static final int STARTUP_LIST_CAP = 6;

    public CompletenessResult check(ScanContext ctx) {
        String readmeFile = null;
        int readmeLen = -1;
        String depManifest = null;
        List<String> startup = new ArrayList<>();
        boolean envExample = false;
        boolean license = false;
        boolean ci = false;

        for (String path : ctx.paths()) {
            String name = ScanContext.fileName(path);
            String lowerName = name.toLowerCase(Locale.ROOT);

            if (readmeFile == null && README.matcher(lowerName).matches()) {
                readmeFile = path;
                String text = ctx.readText(path);
                readmeLen = text == null ? 0 : text.length();
            }
            if (depManifest == null && (DEP_MANIFESTS.contains(lowerName) || lowerName.endsWith(".csproj"))) {
                depManifest = name;
            }
            if (STARTUP_FILES.contains(lowerName) && startup.size() < STARTUP_LIST_CAP) {
                startup.add(path);
            }
            if (lowerName.equals("package.json") && startup.size() < STARTUP_LIST_CAP) {
                String text = ctx.readText(path);
                if (text != null && text.contains("\"start\"")) {
                    startup.add(path + " (scripts.start)");
                }
            }
            if (path.startsWith("src/main/") && path.endsWith("Application.java")
                    && startup.size() < STARTUP_LIST_CAP) {
                startup.add(path);
            }
            if (ENV_EXAMPLES.contains(lowerName)) {
                envExample = true;
            }
            if (LICENSE.matcher(lowerName).matches()) {
                license = true;
            }
            if (path.startsWith(".github/workflows/") || lowerName.equals(".gitlab-ci.yml")
                    || lowerName.equals("jenkinsfile") || path.startsWith(".circleci/")) {
                ci = true;
            }
        }

        String readmeState = readmeFile == null ? null : (readmeLen < README_MIN_CHARS ? "thin" : "good");

        List<Finding> findings = new ArrayList<>();
        if (readmeState == null) {
            findings.add(Finding.of("COMPLETENESS-README", "completeness", "high", "high",
                    "README.md", 0, "缺少 README",
                    "添加 README.md：项目简介、依赖安装、启动命令、配置说明，接入人员据此评估上手成本"));
        } else if (readmeState.equals("thin")) {
            findings.add(Finding.of("COMPLETENESS-README", "completeness", "medium", "high",
                    readmeFile, 0, "README 内容过少（不足 " + README_MIN_CHARS + " 字符）",
                    "补充依赖安装与启动说明，帮助接入人员快速跑通项目"));
        }
        if (depManifest == null) {
            findings.add(Finding.of("COMPLETENESS-DEPS", "completeness", "high", "high",
                    "-", 0, "缺少依赖清单",
                    "补充依赖清单（package.json / requirements.txt / pom.xml / go.mod 等），接入平台据此自动安装依赖"));
        }
        if (startup.isEmpty()) {
            findings.add(Finding.of("COMPLETENESS-STARTUP", "completeness", "medium", "high",
                    "-", 0, "缺少明确的启动入口",
                    "提供启动脚本、Dockerfile、Makefile 或在 README 中写明启动命令"));
        }

        CompletenessSummary summary = new CompletenessSummary(
                readmeState, depManifest, List.copyOf(startup), envExample, license, ci);
        return new CompletenessResult(summary, findings);
    }
}
