package com.mewcode.team;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Persisted identity and runtime location of a team member. */
public record TeammateInfo(
        @JsonProperty("name") String name,
        @JsonProperty("agentId") String agentId,
        @JsonProperty("agentType") String agentType,
        @JsonProperty("model") String model,
        @JsonProperty("worktreePath") String worktreePath,
        @JsonProperty("branch") String branch,
        @JsonProperty("backendType") BackendType backendType,
        @JsonProperty("paneId") String paneId,
        @JsonProperty("isActive") Boolean isActive,
        @JsonProperty("planModeRequired") boolean planModeRequired,
        @JsonProperty("sessionDir") String sessionDir) {
    public TeammateInfo {
        agentType = agentType == null ? "" : agentType;
        model = model == null ? "" : model;
        worktreePath = worktreePath == null ? "" : worktreePath;
        branch = branch == null ? "" : branch;
        paneId = paneId == null ? "" : paneId;
    }
    public TeammateInfo withActive(Boolean active) {
        return new TeammateInfo(name, agentId, agentType, model, worktreePath, branch, backendType,
                paneId, active, planModeRequired, sessionDir);
    }
    public TeammateInfo withRuntime(String nextAgentId, BackendType nextBackend, String nextPaneId) {
        return new TeammateInfo(name, nextAgentId, agentType, model, worktreePath, branch,
                nextBackend, nextPaneId, isActive, planModeRequired, sessionDir);
    }
}
