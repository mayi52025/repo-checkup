package com.repocheckup.model;

import java.time.Instant;

public record TaskView(
        String taskId,
        String repoUrl,
        String status,
        String message,
        String error,
        Instant createdAt,
        Instant finishedAt,
        RepoReport report
) {
    public static TaskView of(ScanTask task) {
        return new TaskView(task.getTaskId(), task.getRepoUrl(), task.getStatus().name(),
                task.getMessage(), task.getError(), task.getCreatedAt(), task.getFinishedAt(), task.getReport());
    }

    public static TaskView summary(ScanTask task) {
        return new TaskView(task.getTaskId(), task.getRepoUrl(), task.getStatus().name(),
                task.getMessage(), task.getError(), task.getCreatedAt(), task.getFinishedAt(), null);
    }
}
