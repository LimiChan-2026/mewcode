package com.mewcode.skills;

public final class Render {
    private Render() { }
    public static String renderBody(Skill skill, String args) {
        String body = skill.promptBody(); String supplied = args == null ? "" : args;
        if (body.contains("$ARGUMENTS")) body = body.replace("$ARGUMENTS", supplied);
        else if (!supplied.isBlank()) body += "\n\n## User Request\n\n" + supplied;
        if (!skill.meta().allowedTools().isEmpty()) {
            body = "This skill is designed to use only these tools: " + String.join(", ", skill.meta().allowedTools())
                    + ". Prefer them over other tools when possible.\n\n---\n\n" + body;
        }
        return body;
    }
}
