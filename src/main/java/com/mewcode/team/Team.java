package com.mewcode.team;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/** A durable Team and its member roster. All roster changes are atomically persisted. */
public final class Team {
    private final ReentrantLock lock = new ReentrantLock();
    private final String name, sanitizedName, leadAgentId, description;
    private final BackendType backend;
    private final Instant createdAt;
    private final Path configDir;
    private final List<TeammateInfo> members;

    Team(String name, String sanitizedName, String leadAgentId, BackendType backend, String description,
         Instant createdAt, Path configDir, List<TeammateInfo> members) {
        this.name = name; this.sanitizedName = sanitizedName; this.leadAgentId = leadAgentId;
        this.backend = backend; this.description = description == null ? "" : description;
        this.createdAt = createdAt == null ? Instant.now() : createdAt;
        this.configDir = configDir.toAbsolutePath(); this.members = new ArrayList<>(members == null ? List.of() : members);
    }
    public String name() { return name; }
    public String sanitizedName() { return sanitizedName; }
    public String leadAgentId() { return leadAgentId; }
    public BackendType backend() { return backend; }
    public String description() { return description; }
    public Instant createdAt() { return createdAt; }
    public Path configDir() { return configDir; }
    public Path configPath() { return configDir.resolve("config.json"); }
    public Path mailboxDir() { return configDir.resolve("mailbox"); }
    public Path tasksPath() { return configDir.resolve("tasks.json"); }
    public List<TeammateInfo> members() { lock.lock(); try { return List.copyOf(members); } finally { lock.unlock(); } }
    public Optional<TeammateInfo> memberByName(String member) { return members().stream().filter(m -> m.name().equals(member)).findFirst(); }
    public Optional<TeammateInfo> memberByAgentId(String id) { return members().stream().filter(m -> m.agentId().equals(id)).findFirst(); }
    public boolean addMember(TeammateInfo info) throws IOException {
        lock.lock(); try { reloadLocked(); if (memberByNameLocked(info.name()).isPresent()) throw new MemberExistsException(info.name()); members.add(info); saveLocked(); return true; } finally { lock.unlock(); }
    }
    public boolean setMemberActive(String member, boolean active) throws IOException {
        lock.lock(); try { reloadLocked(); for (int i=0;i<members.size();i++) if (members.get(i).name().equals(member)) { members.set(i, members.get(i).withActive(active)); saveLocked(); return true; } return false; } finally { lock.unlock(); }
    }
    public boolean removeMember(String member) throws IOException {
        lock.lock(); try { reloadLocked(); boolean removed = members.removeIf(m -> m.name().equals(member)); if (removed) saveLocked(); return removed; } finally { lock.unlock(); }
    }
    public boolean updateMemberRuntime(String member, String agentId,
                                       BackendType backendType, String paneId) throws IOException {
        lock.lock();
        try {
            reloadLocked();
            for (int i = 0; i < members.size(); i++) {
                if (members.get(i).name().equals(member)) {
                    members.set(i, members.get(i).withRuntime(agentId, backendType, paneId));
                    saveLocked();
                    return true;
                }
            }
            return false;
        } finally {
            lock.unlock();
        }
    }
    void saveLocked() throws IOException { Persistence.atomicWriteJson(configPath(), snapshot()); }
    private void reloadLocked() throws IOException {
        Optional<Snapshot> disk = Persistence.readJson(configPath(), Snapshot.class);
        if (disk.isPresent()) { members.clear(); members.addAll(disk.get().members() == null ? List.of() : disk.get().members()); }
    }
    private Optional<TeammateInfo> memberByNameLocked(String member) { return members.stream().filter(m -> m.name().equals(member)).findFirst(); }
    Snapshot snapshot() { return new Snapshot(name, sanitizedName, leadAgentId, backend, description, createdAt.toEpochMilli(), List.copyOf(members)); }
    public record Snapshot(String name, String sanitizedName, String leadAgentId, BackendType backend,
                           String description, long createdAt, List<TeammateInfo> members) { }
}
