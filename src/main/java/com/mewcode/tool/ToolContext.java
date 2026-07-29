package com.mewcode.tool;

import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.Callable;

/** Explicit per-invocation working directory; it never changes the JVM process directory. */
public record ToolContext(Optional<Path> cwd) {
    private static final ThreadLocal<ToolContext> CURRENT = ThreadLocal.withInitial(ToolContext::root);

    public ToolContext {
        cwd = cwd == null ? Optional.empty() : cwd.map(path -> path.toAbsolutePath().normalize());
    }

    public static ToolContext root() { return new ToolContext(Optional.empty()); }
    public static ToolContext withCwd(Path directory) { return root().at(directory); }
    public ToolContext at(Path directory) { return new ToolContext(Optional.of(directory.toAbsolutePath().normalize())); }
    public Path resolvePath(String value) {
        Path base = cwd.orElseGet(() -> Path.of("").toAbsolutePath().normalize());
        if (value == null || value.isEmpty()) return base;
        Path raw = Path.of(value);
        return raw.isAbsolute() ? raw.normalize() : base.resolve(raw).normalize();
    }
    public static ToolContext current() { return CURRENT.get(); }

    static <T> T callWith(ToolContext context, Callable<T> action) throws Exception {
        ToolContext before = CURRENT.get();
        CURRENT.set(context == null ? root() : context);
        try { return action.call(); }
        finally { CURRENT.set(before); }
    }
}
