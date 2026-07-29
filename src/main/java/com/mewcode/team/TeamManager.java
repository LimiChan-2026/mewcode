package com.mewcode.team;

import com.mewcode.task.Manager;
import com.mewcode.team.backend.Backend;
import com.mewcode.team.backend.BackendFactory;
import com.mewcode.team.backend.BackendDetector;
import com.mewcode.team.registry.AgentNameRegistry;
import com.mewcode.team.mailbox.Mailbox;
import com.mewcode.team.mailbox.Message;
import com.mewcode.team.mailbox.MessageType;
import com.mewcode.team.mailbox.ReadUnreadResult;
import com.mewcode.worktree.ExitOptions;
import com.mewcode.worktree.WorktreeManager;
import com.mewcode.security.SecureFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Owns all local Team configuration folders and lifecycle operations. */
public final class TeamManager {
    private final Object lock = new Object();
    private final Map<String, Team> teams = new LinkedHashMap<>();
    private final Path homeDir, projectRoot;
    private final WorktreeManager worktrees;
    private final Manager taskManager;
    private final AgentNameRegistry registry;
    private final BackendType backendOverride;
    public TeamManager(Path homeDir, Path projectRoot, WorktreeManager worktrees, Manager taskManager, AgentNameRegistry registry) throws IOException {
        this(homeDir, projectRoot, worktrees, taskManager, registry, null);
    }
    /** Explicit backend overload used by deterministic platform tests and embedded hosts. */
    public TeamManager(Path homeDir, Path projectRoot, WorktreeManager worktrees,
                       Manager taskManager, AgentNameRegistry registry,
                       BackendType backendOverride) throws IOException {
        this.homeDir = homeDir.toAbsolutePath(); this.projectRoot = projectRoot.toAbsolutePath(); this.worktrees = worktrees; this.taskManager = taskManager; this.registry = registry;
        this.backendOverride = backendOverride;
        SecureFiles.createPrivateDirectories(teamsDir()); load();
    }
    public TeamManager(Path homeDir, WorktreeManager worktrees, Manager taskManager, AgentNameRegistry registry) throws IOException { this(homeDir, Path.of(""), worktrees, taskManager, registry); }
    public Team create(String name, String description) throws IOException {
        synchronized (lock) { String base = Persistence.sanitize(name); if (base.isBlank()) throw new IllegalArgumentException("团队名不能为空"); String key=base; for(int n=2;teams.containsKey(key)||Files.exists(teamsDir().resolve(key));n++) key=base+"-"+n;
            Path dir=teamsDir().resolve(key); SecureFiles.createPrivateDirectories(dir);
            SecureFiles.createPrivateDirectories(dir.resolve("mailbox"));
            BackendType backend = backendOverride == null ? BackendDetector.detect() : backendOverride;
            Team team=new Team(name,key,"lead",backend,description,Instant.now(),dir,List.of(new TeammateInfo("lead","lead","","","","",backend,"",null,false,"")));
            try {
                team.saveLocked();
                teams.put(key,team);
                registry.register("lead","lead");
                return team;
            } catch (IOException error) {
                try { deleteTree(dir); } catch (IOException cleanup) { error.addSuppressed(cleanup); }
                throw error;
            } }
    }
    public Optional<Team> get(String name) { synchronized(lock) { return Optional.ofNullable(teams.get(Persistence.sanitize(name))); } }
    public List<Team> list() { synchronized(lock) { return teams.values().stream().sorted(Comparator.comparing(Team::createdAt)).toList(); } }
    /** Most recently created Team; used only by Lead tools when no explicit Team address is supplied. */
    public Optional<Team> active() { synchronized (lock) { return teams.values().stream().max(Comparator.comparing(Team::createdAt)); } }
    public void delete(String name, boolean force) throws IOException {
        Team team; synchronized(lock) { team=get(name).orElseThrow(() -> new TeamNotFoundException(name)); if (!force && team.members().stream().anyMatch(m -> !Boolean.FALSE.equals(m.isActive()))) throw new TeamHasActiveMembersException(team.name()); }
        for (TeammateInfo member: team.members()) { if ("lead".equals(member.name())) continue; try { BackendFactory.create(member.backendType(), taskManager).kill(member.paneId(),member.agentId()); } catch (Exception ignored) { } cleanup(member); registry.unregister(member.name()); }
        deleteTree(team.configDir()); synchronized(lock) { teams.remove(team.sanitizedName()); }
    }
    public Path projectRoot() { return projectRoot; }
    public Manager taskManager() { return taskManager; }
    public AgentNameRegistry registry() { return registry; }
    /** Rolls back all durable resources allocated before a member backend finished spawning. */
    public void rollbackMemberLaunch(Team team, String memberName,
                                     Path fallbackSessionDir, String fallbackWorktreePath) {
        Optional<TeammateInfo> member = team.memberByName(memberName);
        try {
            team.removeMember(memberName);
        } catch (IOException ignored) {
            // Continue cleaning resources even if the roster write itself failed.
        }
        registry.unregister(memberName);
        if (member.isPresent()) {
            cleanup(member.get());
        } else {
            cleanupPaths(fallbackSessionDir, fallbackWorktreePath);
        }
    }
    /** Atomically consumes unread Lead mail across all active Teams. */
    public List<LeadMail> pollLeadMail() throws IOException {
        List<LeadMail> updates = new ArrayList<>();
        for (Team team : list()) {
            if (!Files.isDirectory(team.mailboxDir())) continue;
            Mailbox mailbox = new Mailbox(team.mailboxDir());
            ReadUnreadResult unread = mailbox.readUnread(team.leadAgentId());
            if (unread.messages().isEmpty()) continue;
            for (Message message : unread.messages()) {
                updates.add(new LeadMail(team.sanitizedName(), message));
            }
            mailbox.markRead(team.leadAgentId(), unread.indices());
        }
        return List.copyOf(updates);
    }
    /** Marks an in-process member idle and leaves a durable notification for the Lead. */
    public void handleTaskDone(String agentId) {
        registry.nameOf(agentId).ifPresent(name -> list().forEach(team -> team.memberByName(name).ifPresent(member -> {
            if ("lead".equals(member.name())) return;
            try {
                team.setMemberActive(name, false);
                new Mailbox(team.mailboxDir()).write(team.leadAgentId(), new Message(name, "lead", MessageType.TEXT,
                        name + " idle", "agent " + agentId + " finished work, available for new tasks", java.util.Map.of(), 0, false));
            } catch (IOException error) { System.err.println("Team 空闲通知失败: " + error.getMessage()); }
        })));
    }
    private Path teamsDir() { return homeDir.resolve(".mewcode/teams"); }
    private void load() throws IOException { try (var paths=Files.list(teamsDir())) { for(Path dir:paths.filter(Files::isDirectory).toList()) try { Persistence.readJson(dir.resolve("config.json"),Team.Snapshot.class).ifPresent(s -> teams.put(s.sanitizedName(),new Team(s.name(),s.sanitizedName(),s.leadAgentId(),s.backend(),s.description(),Instant.ofEpochMilli(s.createdAt()),dir,s.members()))); } catch(Exception e) { System.err.println("Team 配置已跳过: "+dir+" ("+e.getMessage()+")"); } } }
    private void cleanup(TeammateInfo member) {
        cleanupPaths(member.sessionDir().isBlank() ? null : Path.of(member.sessionDir()),
                member.worktreePath());
    }
    private void cleanupPaths(Path sessionDir, String worktreePath) {
        try { if (sessionDir != null) deleteTree(sessionDir); } catch(Exception ignored) { }
        try {
            if (worktrees != null && worktreePath != null && !worktreePath.isBlank()) {
                worktrees.list().stream().filter(w -> w.path().toString().equals(worktreePath))
                        .findFirst().ifPresent(w -> { try { worktrees.remove(w.name(), new ExitOptions(true)); } catch (IOException ignored) { } });
            }
        } catch(Exception ignored) { }
    }
    private static void deleteTree(Path path) throws IOException { if(!Files.exists(path)) return; try(var walk=Files.walk(path)){ for(Path p:walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p); } }
    public record LeadMail(String teamName, Message message) { }
}
