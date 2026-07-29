package com.mewcode.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecureFilesTest {
    @TempDir Path temp;

    @Test
    void sensitiveFileAndDirectoryAreOwnerOnly() throws Exception {
        Path directory = temp.resolve("sessions");
        Path file = directory.resolve("conversation.jsonl");
        SecureFiles.createPrivateDirectories(directory);
        Files.writeString(file, "safe");
        SecureFiles.hardenOwnerOnly(file);

        PosixFileAttributeView posix = Files.getFileAttributeView(
                file, PosixFileAttributeView.class);
        if (posix != null) {
            assertEquals(Set.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE),
                    posix.readAttributes().permissions());
            assertEquals(Set.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE),
                    Files.getPosixFilePermissions(directory));
            return;
        }

        AclFileAttributeView acl = Files.getFileAttributeView(
                file, AclFileAttributeView.class);
        if (acl != null) {
            assertEquals(1, acl.getAcl().size());
            assertEquals(Files.getOwner(file), acl.getAcl().getFirst().principal());
            assertTrue(acl.getAcl().getFirst().permissions().size() > 1);
        }
    }
}
