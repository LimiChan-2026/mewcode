package com.mewcode.team;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.mewcode.security.SecureFiles;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

/** Small, atomic JSON persistence helpers shared by team state stores. */
public final class Persistence {
    static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules()
            .enable(SerializationFeature.INDENT_OUTPUT);
    private Persistence() { }
    public static String sanitize(String name) {
        if (name == null) return "";
        return name.replaceAll("[^a-zA-Z0-9._-]+", "-").replaceAll("^-+|-+$", "");
    }
    public static void atomicWriteJson(Path path, Object value) throws IOException {
        Files.createDirectories(path.toAbsolutePath().getParent());
        Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
        Files.write(tmp, JSON.writeValueAsBytes(value));
        try { Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException ignored) { Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING); }
        SecureFiles.hardenOwnerOnly(path.getParent());
        SecureFiles.hardenOwnerOnly(path);
    }
    public static <T> Optional<T> readJson(Path path, Class<T> type) throws IOException {
        if (!Files.isRegularFile(path)) return Optional.empty();
        return Optional.of(JSON.readValue(Files.readAllBytes(path), type));
    }
}
