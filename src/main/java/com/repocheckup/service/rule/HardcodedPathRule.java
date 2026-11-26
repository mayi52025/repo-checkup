package com.repocheckup.service.rule;

import com.repocheckup.model.Finding;
import com.repocheckup.service.ScanContext;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class HardcodedPathRule implements Rule {

    /**
     * 盘符路径：要求盘符前不是字母/数字/点，避免把 redirect:/、jdbc:xxx://、./conf.d: 的尾字符误判为盘符；
     * 路径内容需通过分段合理性校验（见 plausibleDrivePath），排除 \d\n 这类正则转义片段。
     */
    private static final Pattern WIN_PATH = Pattern.compile(
            "(?<![\\p{L}\\p{N}.])[A-Za-z]:[/\\\\]+[\\w.\\-]+(?:[/\\\\]+[\\w.\\-]+)*");
    private static final Pattern UNIX_PATH = Pattern.compile(
            "(?<![\\w~])(?:/Users/[\\w.\\-]+(?:/[\\w.\\-]+)*"
                    + "|/home/[\\w.\\-]+(?:/[\\w.\\-]+)*"
                    + "|/root(?:/[\\w.\\-]+)*"
                    + "|~(?:/[\\w.\\-]+)+)");
    private static final Pattern URL = Pattern.compile("(?:https?|file)://\\S+");

    /**
     * 构建工具自动生成的包装脚本，其内部的 ~/.m2、~/.gradle 等是工具标准行为，不作为风险项。
     */
    private static final Set<String> TOOL_MANAGED_FILES = Set.of(
            "mvnw", "mvnw.cmd", "gradlew", "gradlew.bat");

    @Override
    public String id() {
        return "PATH-HARDCODED";
    }

    @Override
    public String category() {
        return "hardcoded-path";
    }

    @Override
    public List<Finding> apply(ScanContext ctx) {
        List<Finding> findings = new ArrayList<>();
        int capPerFile = ctx.props().maxFindingsPerFile();
        for (String path : ctx.paths()) {
            if (TOOL_MANAGED_FILES.contains(ScanContext.fileName(path).toLowerCase(Locale.ROOT))) {
                continue;
            }
            String text = ctx.readText(path);
            if (text == null) {
                continue;
            }
            int perFile = 0;
            String[] lines = text.split("\\R", -1);
            for (int i = 0; i < lines.length && perFile < capPerFile; i++) {
                String line = lines[i];
                if (line.isBlank() || line.strip().startsWith("#!")) {
                    continue;
                }
                String stripped = URL.matcher(line).replaceAll(" ");
                for (String match : matches(stripped)) {
                    boolean doc = ctx.isDoc(path);
                    findings.add(Finding.of(id(), category(),
                            doc ? "info" : "medium", doc ? "low" : "high",
                            path, i + 1, match,
                            "将绝对路径改为相对路径、配置项或环境变量，避免绑定特定机器环境导致他人无法直接运行"));
                    perFile++;
                    if (perFile >= capPerFile) {
                        break;
                    }
                }
            }
        }
        return findings;
    }

    private List<String> matches(String line) {
        List<String> out = new ArrayList<>();
        for (Matcher m = UNIX_PATH.matcher(line); m.find(); ) {
            out.add(m.group());
        }
        for (Matcher m = WIN_PATH.matcher(line); m.find(); ) {
            if (plausibleDrivePath(m.group())) {
                out.add(m.group());
            }
        }
        return out;
    }

    private boolean plausibleDrivePath(String match) {
        String tail = match.substring(2).replaceAll("^[/\\\\]+", "");
        String[] segments = tail.split("[/\\\\]+");
        if (segments.length >= 2) {
            return true;
        }
        return segments.length == 1 && segments[0].length() >= 4;
    }
}
