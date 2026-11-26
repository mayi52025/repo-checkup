package com.repocheckup.controller;

import com.repocheckup.model.ScanRequest;
import com.repocheckup.model.TaskView;
import com.repocheckup.service.ScanTaskService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
public class ScanController {

    private final ScanTaskService scanTaskService;

    public ScanController(ScanTaskService scanTaskService) {
        this.scanTaskService = scanTaskService;
    }

    @PostMapping("/scan")
    public TaskView submit(@Valid @RequestBody ScanRequest request) {
        return TaskView.of(scanTaskService.submit(request.repoUrl()));
    }

    @GetMapping("/scan/{taskId}")
    public TaskView detail(@PathVariable String taskId) {
        return TaskView.of(scanTaskService.get(taskId));
    }

    @GetMapping("/tasks")
    public List<TaskView> recentTasks() {
        return scanTaskService.recent().stream().map(TaskView::summary).toList();
    }
}
