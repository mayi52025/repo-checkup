package com.repocheckup.service;

import com.repocheckup.config.ScanProperties;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

public record ScanContext(Path repoDir, List<String> paths, ScanProperties props) {

    public boolean isDoc(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        String name = fileName(lower);
        return lower.startsWith("docs/") || lower.startsWith("doc/")
                || name.startsWith("readme")
                || lower.endsWith(".md") || lower.endsWith(".rst") || lower.endsWith(".txt")
                || lower.endsWith(".adoc");
    }

    public boolean isTestish(String path) {
        for (String seg : path.split("/")) {
            String s = seg.toLowerCase(Locale.ROOT);
            if (s.equals("test") || s.equals("tests") || s.equals("fixtures") || s.equals("fixture")
                    || s.equals("sample") || s.equals("samples") || s.equals("example") || s.equals("examples")
                    || s.equals("mock") || s.equals("mocks")) {
                return true;
            }
        }
        return false;
    }

    public String readText(String path) {
        return TextFiles.read(repoDir.resolve(path), props.maxFileSizeKb() * 1024L);
    }

    public static String fileName(String path) {
        int idx = path.lastIndexOf('/');
        return idx < 0 ? path : path.substring(idx + 1);
    }
}
