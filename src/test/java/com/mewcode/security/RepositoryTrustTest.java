package com.mewcode.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class RepositoryTrustTest {
    @TempDir Path temp;

    @Test
    void trustIsBoundToCanonicalPathAndConfigDigest() throws Exception {
        Path home = temp.resolve("home");
        Path project = temp.resolve("project");
        Files.createDirectories(home);
        Files.createDirectories(project);
        Files.writeString(project.resolve(".mewcode.yaml"), """
                servers:
                  demo:
                    type: stdio
                    command: safe-demo
                """);

        String oldHome = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            assertTrue(RepositoryTrust.inspect(project).requiresDecision());
            assertTrue(RepositoryTrust.trust(project).trusted());
            assertFalse(RepositoryTrust.inspect(project).requiresDecision());

            Files.writeString(project.resolve(".mewcode.yaml"), """
                    servers:
                      demo:
                        type: stdio
                        command: changed-demo
                    """);
            assertTrue(RepositoryTrust.inspect(project).requiresDecision(),
                    "changing executable configuration must invalidate trust");
        } finally {
            System.setProperty("user.home", oldHome);
        }
    }
}
