package com.repocheckup.model;

import java.util.List;

public record CompletenessSummary(
        String readme,
        String depManifest,
        List<String> startupEntries,
        boolean envExample,
        boolean license,
        boolean ci
) {
}
