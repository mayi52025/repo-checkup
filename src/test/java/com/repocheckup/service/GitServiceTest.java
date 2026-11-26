package com.repocheckup.service;

import com.repocheckup.config.ScanProperties;
import com.repocheckup.exception.ScanException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GitServiceTest {

    private final GitService gitService = new GitService(new ScanProperties(
            List.of("github.com"), "./data/work", "./data/reports",
            120, 60, 8000, 512, 5, 200, List.of(".git"), List.of(".png")));

    @Test
    void plainHttpsUrlShouldPassThrough() {
        assertEquals("https://github.com/owner/repo",
                gitService.normalizeUrl("https://github.com/owner/repo"));
    }

    @Test
    void branchFragmentShouldBePreserved() {
        assertEquals("https://github.com/owner/repo#dev",
                gitService.normalizeUrl("https://github.com/owner/repo#dev"));
        assertEquals("dev", gitService.branchOf("https://github.com/owner/repo#dev"));
        assertEquals("HEAD", gitService.branchOf("https://github.com/owner/repo"));
    }

    @Test
    void trailingWhitespaceShouldBeTrimmed() {
        assertEquals("https://github.com/owner/repo.git",
                gitService.normalizeUrl("  https://github.com/owner/repo.git  "));
    }

    @Test
    void nonHttpsShouldBeRejected() {
        assertThrows(ScanException.class, () -> gitService.normalizeUrl("http://github.com/owner/repo"));
        assertThrows(ScanException.class, () -> gitService.normalizeUrl("git@github.com:owner/repo.git"));
        assertThrows(ScanException.class, () -> gitService.normalizeUrl("ftp://github.com/owner/repo"));
    }

    @Test
    void embeddedCredentialsShouldBeRejected() {
        assertThrows(ScanException.class,
                () -> gitService.normalizeUrl("https://token@github.com/owner/repo"));
    }

    @Test
    void nonWhitelistedHostShouldBeRejected() {
        assertThrows(ScanException.class,
                () -> gitService.normalizeUrl("https://gitlab.com/owner/repo"));
        assertThrows(ScanException.class,
                () -> gitService.normalizeUrl("https://github.com.evil.com/owner/repo"));
    }

    @Test
    void missingPathShouldBeRejected() {
        assertThrows(ScanException.class, () -> gitService.normalizeUrl("https://github.com"));
        assertThrows(ScanException.class, () -> gitService.normalizeUrl(""));
        assertThrows(ScanException.class, () -> gitService.normalizeUrl(null));
    }

    @Test
    void illegalCharactersShouldBeRejected() {
        assertThrows(ScanException.class,
                () -> gitService.normalizeUrl("https://github.com/owner/repo?exec=rm -rf"));
        assertThrows(ScanException.class,
                () -> gitService.normalizeUrl("https://github.com/owner/repo;id"));
    }

    @Test
    void invalidBranchNamesShouldBeRejected() {
        assertThrows(ScanException.class, () -> gitService.normalizeUrl("https://github.com/owner/repo#"));
        assertThrows(ScanException.class, () -> gitService.normalizeUrl("https://github.com/owner/repo#-oProxyCommand"));
        assertThrows(ScanException.class, () -> gitService.normalizeUrl("https://github.com/owner/repo#feature/x..y"));
        assertThrows(ScanException.class, () -> gitService.normalizeUrl("https://github.com/owner/repo#my branch"));
    }
}
