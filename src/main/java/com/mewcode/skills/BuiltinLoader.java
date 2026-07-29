package com.mewcode.skills;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

final class BuiltinLoader {
    private BuiltinLoader() { }
    static void loadInto(Catalog catalog) {
        Path root = Path.of(System.getProperty("user.home"), ".cache", "mewcode", "builtin-skills");
        for (String name : List.of("commit", "review", "test")) {
            try (InputStream in = BuiltinLoader.class.getResourceAsStream("/skills/builtin/" + name + "/SKILL.md")) {
                if (in == null) { System.err.println("builtin skill " + name + " missing from classpath"); continue; }
                Path dir = root.resolve(name); Files.createDirectories(dir);
                Files.copy(in, dir.resolve("SKILL.md"), StandardCopyOption.REPLACE_EXISTING);
                catalog.register(SkillParser.parseSkillDir(dir, SkillSource.BUILTIN));
            } catch (IOException | SkillParseException e) {
                System.err.println("builtin skill " + name + " load failed: " + e.getMessage());
            }
        }
    }
}
