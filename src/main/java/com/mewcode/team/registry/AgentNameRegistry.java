package com.mewcode.team.registry;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Thread-safe bidirectional, intentionally weak name to Agent id lookup. */
public final class AgentNameRegistry {
    private final Object lock = new Object();
    private final Map<String, String> byName = new LinkedHashMap<>();
    private final Map<String, String> byId = new LinkedHashMap<>();
    public void register(String name, String agentId) { synchronized(lock) { String old=byName.put(name,agentId); if(old!=null) byId.remove(old); String oldName=byId.put(agentId,name); if(oldName!=null&&!oldName.equals(name)) byName.remove(oldName); } }
    public void unregister(String name) { synchronized(lock) { String id=byName.remove(name); if(id!=null) byId.remove(id); } }
    public void unregisterByAgentId(String id) { synchronized(lock) { String name=byId.remove(id); if(name!=null) byName.remove(name); } }
    public Optional<String> resolve(String nameOrId) { synchronized(lock) { if(byName.containsKey(nameOrId)) return Optional.of(byName.get(nameOrId)); return byId.containsKey(nameOrId)?Optional.of(nameOrId):Optional.empty(); } }
    public Optional<String> nameOf(String id) { synchronized(lock) { return Optional.ofNullable(byId.get(id)); } }
    public Map<String,String> snapshot() { synchronized(lock) { return Map.copyOf(byName); } }
}
