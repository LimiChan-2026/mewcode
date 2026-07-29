package com.mewcode.skills;

import com.mewcode.tool.ToolRegistry;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/** Thread-safe catalog where project overrides user overrides builtin. */
public final class Catalog {
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private Map<String, Skill> skills = new LinkedHashMap<>();
    public static Catalog load(Path workDir) { Catalog c = new Catalog(); c.reload(workDir); return c; }
    public void reload(Path workDir) {
        Catalog fresh = new Catalog(); BuiltinLoader.loadInto(fresh);
        loadDirInto(fresh, Path.of(System.getProperty("user.home"), ".mewcode", "skills"), SkillSource.USER);
        loadDirInto(fresh, workDir.toAbsolutePath().resolve(".mewcode/skills"), SkillSource.PROJECT);
        lock.writeLock().lock(); try { skills = fresh.copy(); } finally { lock.writeLock().unlock(); }
    }
    private Map<String, Skill> copy() { lock.readLock().lock(); try { return new LinkedHashMap<>(skills); } finally { lock.readLock().unlock(); } }
    public void register(Skill skill) { lock.writeLock().lock(); try { skills.put(skill.meta().name(), skill); } finally { lock.writeLock().unlock(); } }
    public void remove(String name) { lock.writeLock().lock(); try { skills.remove(name); } finally { lock.writeLock().unlock(); } }
    public Optional<Skill> get(String name) { lock.readLock().lock(); try { return Optional.ofNullable(skills.get(name)); } finally { lock.readLock().unlock(); } }
    public List<Skill> list() { lock.readLock().lock(); try { return skills.values().stream().sorted(Comparator.comparing(s -> s.meta().name())).toList(); } finally { lock.readLock().unlock(); } }
    public List<String> names() { return list().stream().map(s -> s.meta().name()).toList(); }
    public List<ValidationIssue> validateTools(ToolRegistry registry) {
        List<ValidationIssue> issues = new ArrayList<>();
        for (Skill skill : list()) for (String name : skill.meta().allowedTools())
            if (registry.get(name).isEmpty() && skill.toolSpecs().stream().noneMatch(spec -> spec.name().equals(name)))
                issues.add(new ValidationIssue(skill.meta().name(), name));
        return issues;
    }
    private static void loadDirInto(Catalog catalog, Path root, SkillSource source) {
        if (!Files.isDirectory(root)) return;
        try (var entries = Files.list(root)) {
            entries.filter(Files::isDirectory).forEach(dir -> {
                try { catalog.register(SkillParser.parseSkillDir(dir, source)); }
                catch (SkillParseException e) { System.err.println("skill " + dir + " skipped: " + e.getMessage()); }
            });
        } catch (IOException e) { System.err.println("skill directory " + root + " skipped: " + e.getMessage()); }
    }
    public record ValidationIssue(String skillName, String toolName) { }
}
