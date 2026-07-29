package com.mewcode.permission;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Resolves links before checking whether a file operation remains inside the project root. */
final class Sandbox {
    private Sandbox() { }

    static Path resolveRoot(Path root) throws IOException {
        return root.toAbsolutePath().normalize().toRealPath();
    }

    static boolean allows(Path root, String value) {
        try {
            Path requested = value == null || value.isBlank() ? root : Path.of(value);
            Path absolute = requested.isAbsolute() ? requested : root.resolve(requested);
            Path resolved = resolveLinksOrExistingAncestor(absolute.toAbsolutePath().normalize());
            return resolved.equals(root) || resolved.startsWith(root);
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Resolves an existing target, or the closest existing ancestor for a not-yet-created file. */
    static Path resolveLinksOrExistingAncestor(Path absolute) throws IOException {
        Path candidate = absolute;
        List<String> missing = new ArrayList<>();
        while (!Files.exists(candidate)) {
            Path name = candidate.getFileName();
            if (name != null) missing.add(name.toString());
            candidate = candidate.getParent();
            if (candidate == null) throw new IOException("路径没有可解析的祖先目录: " + absolute);
        }
        Path resolved = candidate.toRealPath();
        Collections.reverse(missing);
        for (String name : missing) resolved = resolved.resolve(name);
        return resolved.normalize();
    }
}
