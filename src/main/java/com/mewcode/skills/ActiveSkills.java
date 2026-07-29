package com.mewcode.skills;

import java.util.ArrayList;
import java.util.List;

/** Session-scoped, ordered set of SOPs pinned by LoadSkill. */
public final class ActiveSkills {
    private final List<ActiveEntry> entries = new ArrayList<>();
    public synchronized void activate(String name, String body) {
        for (int i = 0; i < entries.size(); i++) if (entries.get(i).name().equals(name)) {
            entries.set(i, new ActiveEntry(name, body)); return;
        }
        entries.add(new ActiveEntry(name, body));
    }
    public synchronized void clear() { entries.clear(); }
    public synchronized List<ActiveEntry> snapshot() { return List.copyOf(entries); }
    public synchronized List<String> names() { return entries.stream().map(ActiveEntry::name).toList(); }
}
