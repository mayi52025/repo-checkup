package com.repocheckup.service.rule;

import com.repocheckup.model.Finding;
import com.repocheckup.service.ScanContext;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class WindowsScriptRule implements Rule {

    private static final Set<String> EXTENSIONS = Set.of(".bat", ".cmd", ".ps1", ".vbs");

    /**
     * 构建工具标准包装脚本不属于跨平台风险项（等价于 mvnw/gradlew 的 Windows 版本，几乎每个 Java 仓库都有）。
     */
    private static final Set<String> BUILD_WRAPPERS = Set.of("mvnw.cmd", "gradlew.bat");

    @Override
    public String id() {
        return "WIN-SCRIPT";
    }

    @Override
    public String category() {
        return "windows-script";
    }

    @Override
    public List<Finding> apply(ScanContext ctx) {
        List<String> hits = ctx.paths().stream()
                .filter(p -> isWindowsScript(ScanContext.fileName(p)))
                .toList();
        if (hits.isEmpty()) {
            return List.of();
        }
        String suggestion = "若接入目标环境为 Linux，需评估是否提供等效的启动/运维脚本（如 shell 版本），"
                + "并确认脚本内不存在 Windows 专属命令";
        if (hits.size() <= 5) {
            return hits.stream()
                    .map(p -> Finding.of(id(), category(), "low", "high", p, 0,
                            ScanContext.fileName(p), suggestion))
                    .toList();
        }
        String names = hits.stream()
                .limit(3)
                .map(ScanContext::fileName)
                .collect(Collectors.joining("、"));
        Finding aggregated = new Finding(id(), category(), "low", "high", hits.get(0), 0,
                names + " 等 " + hits.size() + " 个 Windows 脚本", suggestion, hits.size());
        return List.of(aggregated);
    }

    private boolean isWindowsScript(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (BUILD_WRAPPERS.contains(lower)) {
            return false;
        }
        return EXTENSIONS.stream().anyMatch(lower::endsWith);
    }
}
