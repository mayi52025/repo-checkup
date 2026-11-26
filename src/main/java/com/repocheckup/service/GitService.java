package com.repocheckup.service;

import com.repocheckup.config.ScanProperties;
import com.repocheckup.exception.ScanException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 系统级 git 执行器：全链路零 GitHub API 依赖，浅克隆（--depth 1）把限流问题从架构层面消解。
 */
@Service
public class GitService {

    private static final Logger log = LoggerFactory.getLogger(GitService.class);

    public record CloneResult(Path dir, String branch, String commitSha) {
    }

    private final ScanProperties props;

    public GitService(ScanProperties props) {
        this.props = props;
        verifyGitAvailable();
    }

    private void verifyGitAvailable() {
        ExecResult version = exec(null, 10, "git", "--version");
        if (!version.success()) {
            throw new IllegalStateException("系统未找到可用的 git 命令，请先安装 Git 并加入 PATH");
        }
        log.info("git 可用: {}", version.stdout().trim());
    }

    /**
     * 校验并规范化仓库地址，支持 "https://host/owner/repo#branch" 片段指定分支（片段保留在返回值中）。
     * 只放行 https + 白名单 host + 无凭据内嵌的 URL，从入口杜绝 SSRF 与参数注入。
     */
    public String normalizeUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new ScanException("仓库地址不能为空");
        }
        String url = rawUrl.trim();
        int hashIdx = url.indexOf('#');
        if (hashIdx >= 0) {
            String branch = url.substring(hashIdx + 1).trim();
            if (branch.isEmpty() || branch.length() > 120 || branch.contains(" ")
                    || branch.startsWith("-") || branch.contains("..")) {
                throw new ScanException("分支名不合法，请通过 URL 片段指定，如 https://github.com/org/repo#dev");
            }
            url = url.substring(0, hashIdx) + "#" + branch;
        }
        String base = url.split("#", 2)[0];
        if (!base.toLowerCase(Locale.ROOT).startsWith("https://")) {
            throw new ScanException("仅支持 https:// 开头的仓库地址");
        }
        if (base.contains("@")) {
            throw new ScanException("不支持在 URL 中内嵌账号凭据");
        }
        int hostEnd = base.indexOf('/', "https://".length());
        if (hostEnd < 0) {
            throw new ScanException("仓库地址缺少路径，示例：https://github.com/owner/repo");
        }
        String host = base.substring("https://".length(), hostEnd).toLowerCase(Locale.ROOT);
        if (!props.allowedHosts().contains(host)) {
            throw new ScanException("仅支持以下站点的仓库：" + String.join("、", props.allowedHosts()));
        }
        if (!base.substring(hostEnd).matches("[\\w./~:+\\-\\[\\]%]+")) {
            throw new ScanException("仓库地址包含非法字符");
        }
        return url;
    }

    public String branchOf(String rawUrl) {
        int hashIdx = rawUrl.indexOf('#');
        return hashIdx < 0 ? "HEAD" : rawUrl.substring(hashIdx + 1).trim();
    }

    public Path newWorkDir(String taskId) {
        try {
            Path dir = Path.of(props.workDir(), taskId + "-" + UUID.randomUUID().toString().substring(0, 6));
            Files.createDirectories(dir);
            return dir;
        } catch (IOException e) {
            throw new UncheckedIOException("创建工作目录失败", e);
        }
    }

    public CloneResult shallowClone(String normalizedUrl, Path targetDir) {
        String url = normalizedUrl.split("#", 2)[0];
        String branch = branchOf(normalizedUrl);

        String[] cmd = branch.equals("HEAD")
                ? new String[]{"git", "clone", "--depth", "1", "--single-branch", "--", url, targetDir.toString()}
                : new String[]{"git", "clone", "--depth", "1", "--single-branch", "--branch", branch,
                        "--", url, targetDir.toString()};

        ExecResult result = exec(null, props.cloneTimeoutSeconds(), cmd);
        if (!result.success()) {
            String stderr = result.stderr().toLowerCase(Locale.ROOT);
            if (stderr.contains("not found") || stderr.contains("404") || stderr.contains("repository") && stderr.contains("not")) {
                throw new ScanException("仓库不存在或为私有仓库，请确认地址可公开访问");
            }
            if (stderr.contains("not found in upstream origin") || stderr.contains("remote branch")) {
                throw new ScanException("指定分支不存在，请检查 URL 片段中的分支名");
            }
            if (result.timedOut()) {
                throw new ScanException("克隆超时（" + props.cloneTimeoutSeconds() + "s），请确认仓库大小或网络状况");
            }
            throw new ScanException("克隆失败：" + firstMeaningfulLine(result.stderr(), result.stdout()));
        }

        ExecResult sha = exec(targetDir, 15, "git", "rev-parse", "HEAD");
        if (!sha.success()) {
            throw new ScanException("无法读取克隆后的 commit SHA");
        }
        return new CloneResult(targetDir, branch, sha.stdout().trim());
    }

    public void cleanup(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (var paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // Windows 上偶发只读属性导致的删除失败不影响主流程
                }
            });
        } catch (IOException e) {
            log.warn("清理临时目录失败：{}", dir, e);
        }
    }

    private record ExecResult(boolean success, boolean timedOut, String stdout, String stderr) {
    }

    private ExecResult exec(Path cwd, int timeoutSeconds, String... cmd) {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.environment().put("GIT_TERMINAL_PROMPT", "0");
        pb.environment().put("GIT_ASKPASS", "echo");
        if (cwd != null) {
            pb.directory(cwd.toFile());
        }
        pb.redirectErrorStream(false);
        try {
            Process process = pb.start();
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                return new ExecResult(false, true, "", "timeout");
            }
            String stdout = new String(process.getInputStream().readAllBytes());
            String stderr = new String(process.getErrorStream().readAllBytes());
            return new ExecResult(process.exitValue() == 0, false, stdout, stderr);
        } catch (IOException e) {
            return new ExecResult(false, false, "", e.getMessage() == null ? "IO error" : e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ExecResult(false, false, "", "interrupted");
        }
    }

    private String firstMeaningfulLine(String... candidates) {
        for (String c : candidates) {
            if (c == null) {
                continue;
            }
            for (String line : c.split("\\R")) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith("Cloning")) {
                    return trimmed.length() > 200 ? trimmed.substring(0, 200) : trimmed;
                }
            }
        }
        return "未知原因";
    }
}
