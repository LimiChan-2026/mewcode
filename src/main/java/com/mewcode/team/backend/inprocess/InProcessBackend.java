package com.mewcode.team.backend.inprocess;

import com.mewcode.agent.Agent;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.task.Manager;
import com.mewcode.team.BackendType;
import com.mewcode.team.backend.*;
import java.io.IOException;

public final class InProcessBackend implements Backend { private final Manager tasks; public InProcessBackend(Manager tasks){this.tasks=tasks;} @Override public BackendType type(){return BackendType.IN_PROCESS;} @Override public SpawnResult spawn(SpawnRequest r)throws IOException { if(!(r.subAgent() instanceof Agent agent)||!(r.conversation() instanceof ConversationManager c)) throw new IOException("in-process spawn 缺少 Agent 或 Conversation"); String id=tasks.launchWithId(r.agentId(),agent,c,r.memberName(),r.initialPrompt());return new SpawnResult("",id);} @Override public void wake(String pane,String id){} @Override public void kill(String pane,String id){tasks.stop(id);} }
