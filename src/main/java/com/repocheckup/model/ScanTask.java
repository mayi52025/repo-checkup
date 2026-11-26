package com.repocheckup.model;

import java.time.Instant;

public class ScanTask {

    public enum Status { QUEUED, CLONING, SCANNING, DONE, FAILED }

    private final String taskId;
    private final String repoUrl;
    private final Instant createdAt;

    private volatile Status status = Status.QUEUED;
    private volatile String message = "";
    private volatile String error;
    private volatile Instant finishedAt;
    private volatile RepoReport report;

    public ScanTask(String taskId, String repoUrl) {
        this.taskId = taskId;
        this.repoUrl = repoUrl;
        this.createdAt = Instant.now();
    }

    public String getTaskId() {
        return taskId;
    }

    public String getRepoUrl() {
        return repoUrl;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Status getStatus() {
        return status;
    }

    public void setStatus(Status status) {
        this.status = status;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public RepoReport getReport() {
        return report;
    }

    public void setReport(RepoReport report) {
        this.report = report;
    }

    public void finish() {
        this.finishedAt = Instant.now();
    }

    public void fail(String errorMessage) {
        this.status = Status.FAILED;
        this.error = errorMessage;
        this.message = "";
        finish();
    }
}
