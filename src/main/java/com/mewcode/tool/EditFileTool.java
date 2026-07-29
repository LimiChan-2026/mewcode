package com.mewcode.tool;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public final class EditFileTool implements Tool {
    @Override public String name() { return "EditFile"; }
    @Override public String description() {
        return "在文件中唯一匹配 old_string，并替换为 new_string。编辑前请先用 ReadFile 读取目标文件，确认 old_string 唯一。";
    }
    @Override public boolean readOnly() { return false; }

    @Override
    public Map<String, Object> schema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("path", ToolSupport.stringProperty("要修改的文件路径"));
        properties.put("old_string", ToolSupport.stringProperty("必须在文件中只出现一次的原文"));
        properties.put("new_string", ToolSupport.stringProperty("替换后的新文本，可为空字符串"));
        return ToolSupport.schema(properties, "path", "old_string", "new_string");
    }

    @Override
    public ToolResult execute(Map<String, Object> arguments) {
        try {
            Path path = ToolContext.current().resolvePath(ToolSupport.requiredString(arguments, "path"));
            String oldText = ToolSupport.requiredString(arguments, "old_string");
            Object rawNewText = arguments.get("new_string");
            if (rawNewText == null) return ToolResult.error("缺少必填字符串参数: new_string");
            String newText = String.valueOf(rawNewText);
            if (!Files.isRegularFile(path)) return ToolResult.error("文件不存在或不是普通文件: " + path);
            String content = Files.readString(path, StandardCharsets.UTF_8);
            int matches = countOccurrences(content, oldText);
            if (matches == 0) return ToolResult.error("未找到匹配的内容");
            if (matches > 1) return ToolResult.error("匹配到 " + matches + " 处，old_string 不唯一，请提供更长上下文使其唯一");
            Files.writeString(path, content.replace(oldText, newText), StandardCharsets.UTF_8);
            return ToolResult.ok("已修改 " + path + "（唯一匹配替换成功）");
        } catch (Exception e) {
            return ToolResult.error("修改文件失败: " + e.getMessage());
        }
    }

    private static int countOccurrences(String content, String needle) {
        int count = 0;
        int from = 0;
        while ((from = content.indexOf(needle, from)) >= 0) {
            count++;
            from += needle.length();
        }
        return count;
    }
}
