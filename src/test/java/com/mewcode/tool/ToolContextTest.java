package com.mewcode.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class ToolContextTest {
    @Test void resolvesRelativePathsAgainstExplicitDirectory() {
        Path root = Path.of("build", "tool-context-test").toAbsolutePath().normalize();
        ToolContext context = ToolContext.withCwd(root);
        assertEquals(root.resolve("nested/file.txt"), context.resolvePath("nested/file.txt"));
        assertEquals(root, context.resolvePath(""));
    }
}
