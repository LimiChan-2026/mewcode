package com.mewcode.team;

import com.mewcode.task.Manager;
import com.mewcode.team.registry.AgentNameRegistry;
import com.mewcode.tool.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolNamespaceTest {
    @TempDir Path temp;

    @Test
    void backgroundAndTeamToolsRegisterWithoutCollisions() throws Exception {
        Path project = temp.resolve("project");
        Files.createDirectories(project);
        try (Manager tasks = new Manager()) {
            TeamManager teams = new TeamManager(
                    temp.resolve("home"), project, null, tasks, new AgentNameRegistry());
            ToolRegistry registry = new ToolRegistry();
            registry.register(new com.mewcode.task.TaskGetTool(tasks));
            registry.register(new com.mewcode.task.TaskListTool(tasks));
            registry.register(new com.mewcode.task.SendMessageTool(tasks));
            registry.register(new com.mewcode.task.TaskStopTool(tasks));
            registry.register(new com.mewcode.team.tools.TeamCreateTool(teams));
            registry.register(new com.mewcode.team.tools.TeamDeleteTool(teams));
            registry.register(new com.mewcode.team.tools.TaskCreateTool(teams));
            registry.register(new com.mewcode.team.tools.TaskGetTool(teams));
            registry.register(new com.mewcode.team.tools.TaskListTool(teams));
            registry.register(new com.mewcode.team.tools.TaskUpdateTool(teams));
            registry.register(new com.mewcode.team.tools.SendMessageTool(teams));

            assertTrue(registry.names().containsAll(List.of(
                    "TaskGet", "TaskList", "SendMessage", "TaskStop",
                    "TeamCreate", "TeamDelete",
                    "TeamTaskCreate", "TeamTaskGet", "TeamTaskList",
                    "TeamTaskUpdate", "TeamSendMessage")));
            assertThrows(IllegalArgumentException.class,
                    () -> registry.register(
                            new com.mewcode.task.TaskGetTool(tasks)));
        }
    }
}
