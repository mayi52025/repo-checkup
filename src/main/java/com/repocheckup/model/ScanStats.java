package com.repocheckup.model;

public record ScanStats(int filesScanned, boolean truncated, long durationMs) {
}
