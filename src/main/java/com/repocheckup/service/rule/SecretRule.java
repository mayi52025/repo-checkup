package com.repocheckup.service.rule;

import com.repocheckup.model.Finding;
import com.repocheckup.service.ScanContext;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Component
public class SecretRule implements Rule {

    private record Sig(String id, Pattern pattern, String confidence) {
    }

    private static final List<Sig> SIGNATURES = List.of(
            new Sig("SEC-SK", Pattern.compile("\\bsk-[A-Za-z0-9_\\-]{20,}"), "high"),
            new Sig("SEC-AWS", Pattern.compile("\\bAKIA[0-9A-Z]{16}\\b"), "high"),
            new Sig("SEC-ALI", Pattern.compile("\\bLTAI[A-Za-z0-9]{12,}\\b"), "high"),
            new Sig("SEC-AKID", Pattern.compile("\\bAKID[A-Za-z0-9]{16,}\\b"), "high"),
            new Sig("SEC-GH", Pattern.compile("\\bgh[pousr]_[A-Za-z0-9]{30,}\\b"), "high"),
            new Sig("SEC-GH-PAT", Pattern.compile("\\bgithub_pat_[A-Za-z0-9_]{22,}"), "high"),
            new Sig("SEC-KEYBLOCK", Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----"), "high"),
            new Sig("SEC-SLACK", Pattern.compile("\\bxox[baprs]-[A-Za-z0-9\\-]{10,}"), "high"),
            new Sig("SEC-GOOGLE", Pattern.compile("\\bAIza[0-9A-Za-z\\-_]{35}"), "high"),
            new Sig("SEC-BEARER", Pattern.compile("\\bBearer\\s+[A-Za-z0-9\\-_.~+/=]{24,}"), "medium"),
            new Sig("SEC-GENERIC", Pattern.compile(
                    "(?i)\\b(?:api[_-]?key|apikey|secret|access[_-]?key|client[_-]?secret|auth[_-]?token|token|password|passwd|pwd)\\b"
                            + "\\s*[:=]\\s*[\"']?([A-Za-z0-9+/_\\-=.]{16,})"), "low")
    );

    private static final Pattern PLACEHOLDER = Pattern.compile(
            "(?i)(your[_-]|example|sample|placeholder|xxx+|abcd|123456|changeme|dummy|fake|<[^>]*>|\\$\\{|%s)");

    private static final Map<String, Integer> CONFIDENCE_RANK =
            Map.of("high", 0, "medium", 1, "low", 2, "info", 3);

    @Override
    public String id() {
        return "SEC-LEAK";
    }

    @Override
    public String category() {
        return "secret";
    }

    @Override
    public List<Finding> apply(ScanContext ctx) {
        List<Finding> findings = new ArrayList<>();
        findings.addAll(fileLevelFindings(ctx));
        findings.addAll(contentFindings(ctx));
        return findings;
    }

    private List<Finding> fileLevelFindings(ScanContext ctx) {
        List<Finding> out = new ArrayList<>();
        List<String> envFiles = new ArrayList<>();
        for (String path : ctx.paths()) {
            String name = ScanContext.fileName(path).toLowerCase(Locale.ROOT);
            if (name.equals(".env") || (name.startsWith(".env.") && !isEnvExample(name))) {
                envFiles.add(path);
                continue;
            }
            if (name.equals("credentials.json")
                    || (name.startsWith("service-account") && name.endsWith(".json"))) {
                out.add(Finding.of("SEC-KEYFILE", category(), "high", "high", path, 0, name,
                        "凭据文件不应提交进仓库，改由密钥管理服务或 CI 注入，并轮换已提交的凭据"));
                continue;
            }
            if (name.startsWith("id_rsa") || name.endsWith(".p12") || name.endsWith(".pfx")) {
                out.add(Finding.of("SEC-KEYFILE", category(), "high", "high", path, 0, name,
                        "私钥文件不应提交进仓库，改由密钥管理服务托管，并立即轮换对应密钥对"));
                continue;
            }
            if (name.endsWith(".pem")) {
                out.add(Finding.of("SEC-KEYFILE", category(), "high", "medium", path, 0, name,
                        "确认 .pem 是否包含私钥：公开证书可保留，私钥必须移除并轮换"));
            }
        }
        if (!envFiles.isEmpty()) {
            out.add(new Finding("SEC-ENVFILE", category(), "high", "high", envFiles.get(0), 0,
                    envFiles.stream().limit(3).collect(Collectors.joining("、"))
                            + (envFiles.size() > 3 ? " 等 " + envFiles.size() + " 个" : ""),
                    ".env 通常包含真实环境变量值，不应提交；使用 .env.example 记录变量名，已提交的值视为已泄露并立即轮换",
                    envFiles.size()));
        }
        return out;
    }

    private boolean isEnvExample(String name) {
        return name.equals(".env.example") || name.equals(".env.sample") || name.equals(".env.template")
                || name.equals(".env.test") || name.equals(".env.testing") || name.equals(".env.ci");
    }

    private List<Finding> contentFindings(ScanContext ctx) {
        List<Finding> out = new ArrayList<>();
        int capPerFile = ctx.props().maxFindingsPerFile();
        for (String path : ctx.paths()) {
            String name = ScanContext.fileName(path).toLowerCase(Locale.ROOT);
            if (name.startsWith(".env")) {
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
                if (line.isBlank()) {
                    continue;
                }
                for (Sig sig : SIGNATURES) {
                    Matcher m = sig.pattern().matcher(line);
                    while (m.find() && perFile < capPerFile) {
                        String raw = m.group();
                        String value = switch (sig.id()) {
                            case "SEC-GENERIC" -> m.group(1);
                            case "SEC-BEARER" -> raw.replaceFirst("(?i)^Bearer\\s+", "");
                            default -> raw;
                        };
                        if (PLACEHOLDER.matcher(value).find()) {
                            continue;
                        }
                        if (sig.id().equals("SEC-GENERIC") && !passesGenericChecks(value)) {
                            continue;
                        }
                        String confidence = adjustConfidence(sig.confidence(), ctx, path);
                        String severity = switch (confidence) {
                            case "high" -> "high";
                            case "medium" -> "medium";
                            default -> "low";
                        };
                        String snippet = sig.id().equals("SEC-KEYBLOCK")
                                ? raw
                                : raw.replace(value, mask(value));
                        out.add(Finding.of(sig.id(), category(), severity, confidence,
                                path, i + 1, snippet, suggestionFor(sig.id())));
                        perFile++;
                    }
                    if (perFile >= capPerFile) {
                        break;
                    }
                }
            }
        }
        return out;
    }

    private String adjustConfidence(String base, ScanContext ctx, String path) {
        if (ctx.isDoc(path) || ctx.isTestish(path)) {
            return nextLower(base);
        }
        return base;
    }

    private String nextLower(String confidence) {
        return switch (confidence) {
            case "high" -> "medium";
            case "medium" -> "low";
            default -> "low";
        };
    }

    private boolean passesGenericChecks(String value) {
        if (value.matches("\\d+")) {
            return false;
        }
        return entropy(value) >= 3.5;
    }

    private double entropy(String s) {
        Map<Integer, Integer> freq = new java.util.HashMap<>();
        for (int i = 0; i < s.length(); i++) {
            freq.merge((int) s.charAt(i), 1, Integer::sum);
        }
        double e = 0;
        for (int c : freq.values()) {
            double p = (double) c / s.length();
            e -= p * (Math.log(p) / Math.log(2));
        }
        return e;
    }

    private String mask(String value) {
        if (value.length() <= 12) {
            return "****";
        }
        return value.substring(0, 4) + "****" + value.substring(value.length() - 4);
    }

    private String suggestionFor(String ruleId) {
        if (ruleId.equals("SEC-KEYBLOCK")) {
            return "移除提交到仓库的私钥内容，改由密钥管理服务托管，并立即轮换对应密钥对";
        }
        return "移除硬编码凭据，改用环境变量或密钥管理服务注入，并立即在对应平台轮换该凭据";
    }
}
