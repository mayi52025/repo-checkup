package com.repocheckup.service;

import com.repocheckup.config.ScanProperties;
import com.repocheckup.model.CompletenessSummary;
import com.repocheckup.model.Finding;
import com.repocheckup.service.rule.Rule;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class ScanEngine {

    public record EngineOutput(CompletenessSummary summary, List<Finding> findings,
                               int filesScanned, boolean truncated) {
    }

    private record WalkResult(List<String> paths, boolean truncated) {
    }

    private static final Map<String, Integer> SEVERITY_ORDER =
            Map.of("high", 0, "medium", 1, "low", 2, "info", 3);

    private final ScanProperties props;
    private final CompletenessChecker completenessChecker;
    private final List<Rule> rules;

    public ScanEngine(ScanProperties props, CompletenessChecker completenessChecker, List<Rule> rules) {
        this.props = props;
        this.completenessChecker = completenessChecker;
        this.rules = rules;
    }

    public EngineOutput scan(Path repoDir) {
        WalkResult walk = walk(repoDir);
        ScanContext ctx = new ScanContext(repoDir, walk.paths(), props);

        List<Finding> findings = new ArrayList<>();
        CompletenessChecker.CompletenessResult completeness = completenessChecker.check(ctx);
        findings.addAll(completeness.findings());
        for (Rule rule : rules) {
            findings.addAll(rule.apply(ctx));
        }

        findings.sort(Comparator
                .comparingInt((Finding f) -> SEVERITY_ORDER.getOrDefault(f.severity(), 9))
                .thenComparing(Finding::category)
                .thenComparing(Finding::ruleId));
        if (findings.size() > props.maxFindingsPerRepo()) {
            findings = new ArrayList<>(findings.subList(0, props.maxFindingsPerRepo()));
        }
        return new EngineOutput(completeness.summary(), findings, walk.paths().size(), walk.truncated());
    }

    private WalkResult walk(Path root) {
        List<String> paths = new ArrayList<>();
        boolean[] truncated = {false};
        int maxFiles = props.maxFiles();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    String name = dir.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (props.skipDirs().contains(name)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (attrs.isDirectory()) {
                        return FileVisitResult.CONTINUE;
                    }
                    if (attrs.size() > props.maxFileSizeKb() * 1024L) {
                        return FileVisitResult.CONTINUE;
                    }
                    String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (props.skipExtensions().stream().anyMatch(name::endsWith)) {
                        return FileVisitResult.CONTINUE;
                    }
                    if (paths.size() >= maxFiles) {
                        truncated[0] = true;
                        return FileVisitResult.TERMINATE;
                    }
                    String relative = root.relativize(file).toString().replace('\\', '/');
                    paths.add(relative);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException("遍历仓库文件失败", e);
        }
        return new WalkResult(paths, truncated[0]);
    }
}
