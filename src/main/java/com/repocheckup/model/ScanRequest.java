package com.repocheckup.model;

import jakarta.validation.constraints.NotBlank;

public record ScanRequest(@NotBlank(message = "仓库链接不能为空") String repoUrl) {
}
