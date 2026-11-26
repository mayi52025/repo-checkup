package com.repocheckup.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.repocheckup.config.ScanProperties;
import com.repocheckup.exception.ScanException;
import com.repocheckup.model.RepoReport;
import com.repocheckup.model.ScanStats;
import com.repocheckup.model.ScanTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 异步任务编排：提交即返回 taskId，克隆→扫描→评分→AI 建议→报告落盘在后台线程执行。
 * 任务注册表保存在内存中，历史报告按 仓库+commit 归档在报告目录。
 */
@Service
public class ScanTaskService {

    private static final Logger log = LoggerFactory.getLogger(ScanTaskService.class);
    private static final int MAX_KEPT_TASKS = 50;
    private static final int WORKER_THREADS = 2;

    private final ScanProperties props;
    private final GitService gitService;
    private final ScanEngine scanEngine;
    private final ScoreCalculator scoreCalculator;
    private final AiAdvisor aiAdvisor;
    private final ObjectMapper objectMapper;

    private final Map<String, ScanTask> tasks = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newFixedThreadPool(WORKER_THREADS, r -> {
        Thread thread = new Thread(r, "repo-scan-worker");
        thread.setDaemon(true);
        return thread;
    });

    public ScanTaskService(ScanProperties props, GitService gitService, ScanEngine scanEngine,
                           ScoreCalculator scoreCalculator, AiAdvisor aiAdvisor, ObjectMapper objectMapper) {
        this.props = props;
        this.gitService = gitService;
        this.scanEngine = scanEngine;
        this.scoreCalculator = scoreCalculator;
        this.aiAdvisor = aiAdvisor;
        this.objectMapper = objectMapper;
    }

    public ScanTask submit(String rawUrl) {
        String normalizedUrl = gitService.normalizeUrl(rawUrl);
        String taskId = UUID.randomUUID().toString().substring(0, 8);
        ScanTask task = new ScanTask(taskId, normalizedUrl);
        tasks.put(taskId, task);
        purgeOldTasks();
        executor.submit(() -> run(task));
        log.info("任务已提交：{} -> {}", taskId, normalizedUrl);
        return task;
    }

    public ScanTask get(String taskId) {
        ScanTask task = tasks.get(taskId);
        if (task == null) {
            throw new ScanException("任务不存在或已过期：" + taskId);
        }
        return task;
    }

    public List<ScanTask> recent() {
        return tasks.values().stream()
                .sorted(Comparator.comparing(ScanTask::getCreatedAt).reversed())
                .toList();
    }

    private void run(ScanTask task) {
        Path workDir = null;
        try {
            task.setStatus(ScanTask.Status.CLONING);
            task.setMessage("正在克隆仓库（浅克隆，仅最新一次提交）…");
            workDir = gitService.newWorkDir(task.getTaskId());
            GitService.CloneResult clone = gitService.shallowClone(task.getRepoUrl(), workDir);

            task.setStatus(ScanTask.Status.SCANNING);
            task.setMessage("正在扫描文件并执行检测规则…");
            long start = System.currentTimeMillis();
            ScanEngine.EngineOutput output = scanEngine.scan(clone.dir());
            var score = scoreCalculator.calculate(output.findings(), output.summary());
            var stats = new ScanStats(output.filesScanned(), output.truncated(),
                    System.currentTimeMillis() - start);

            task.setMessage("正在生成报告…");
            RepoReport withoutAi = new RepoReport(task.getRepoUrl(), clone.branch(), clone.commitSha(),
                    Instant.now().toString(), score, output.summary(), output.findings(), stats, null);
            RepoReport report = new RepoReport(task.getRepoUrl(), clone.branch(), clone.commitSha(),
                    Instant.now().toString(), score, output.summary(), output.findings(), stats,
                    aiAdvisor.advice(withoutAi));
            saveReport(report);

            task.setReport(report);
            task.setStatus(ScanTask.Status.DONE);
            task.setMessage("扫描完成：总分 " + score.total() + "（" + score.grade() + " 级）");
            task.finish();
            log.info("任务完成：{}，总分 {}，命中 {} 条，耗时 {}ms",
                    task.getTaskId(), score.total(), output.findings().size(), stats.durationMs());
        } catch (ScanException e) {
            log.warn("任务失败：{}，原因：{}", task.getTaskId(), e.getMessage());
            task.fail(e.getMessage());
        } catch (Exception e) {
            log.error("任务异常：{}", task.getTaskId(), e);
            task.fail("扫描过程中发生内部错误：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        } finally {
            if (workDir != null) {
                gitService.cleanup(workDir);
            }
        }
    }

    private void saveReport(RepoReport report) {
        try {
            Path dir = Path.of(props.reportDir());
            Files.createDirectories(dir);
            String fileName = sanitize(lastSegment(report.repoUrl())) + "-"
                    + report.commitSha().substring(0, Math.min(8, report.commitSha().length()))
                    + "-" + report.scannedAt().replace(':', '-') + ".json";
            Files.writeString(dir.resolve(fileName), objectMapper.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(report));
        } catch (IOException e) {
            throw new UncheckedIOException("报告落盘失败", e);
        }
    }

    private String lastSegment(String url) {
        String path = url.split("#", 2)[0];
        String segment = path.endsWith(".git") ? path.substring(0, path.length() - 4) : path;
        int idx = segment.lastIndexOf('/');
        String name = idx < 0 ? segment : segment.substring(idx + 1);
        return name.isBlank() ? "repo" : name;
    }

    private String sanitize(String name) {
        return name.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private void purgeOldTasks() {
        if (tasks.size() <= MAX_KEPT_TASKS) {
            return;
        }
        List<String> staleIds = tasks.values().stream()
                .sorted(Comparator.comparing(ScanTask::getCreatedAt))
                .limit(tasks.size() - MAX_KEPT_TASKS)
                .filter(t -> t.getStatus() == ScanTask.Status.DONE || t.getStatus() == ScanTask.Status.FAILED)
                .map(ScanTask::getTaskId)
                .toList();
        staleIds.forEach(tasks::remove);
    }
}
