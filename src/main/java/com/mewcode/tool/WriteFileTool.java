package com.mewcode.tool;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public final class WriteFileTool implements Tool {
    @Override public String name() { return "WriteFile"; }
    @Override public String description() { return "创建或覆盖文本文件；父目录不存在时自动创建。"; }
    @Override public boolean readOnly() { return false; }

    @Override
    public Map<String, Object> schema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("path", ToolSupport.stringProperty("要写入的文件路径"));
        properties.put("content", ToolSupport.stringProperty("完整文件内容"));
        return ToolSupport.schema(properties, "path", "content");
    }

    @Override
    public ToolResult execute(Map<String, Object> arguments) {
        try {
            Path path = ToolContext.current().resolvePath(ToolSupport.requiredString(arguments, "path"));
            Object rawContent = arguments.get("content");
            if (rawContent == null) return ToolResult.error("缺少必填字符串参数: content");
            String content = String.valueOf(rawContent);
            Path parent = path.toAbsolutePath().normalize().getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.writeString(path, content, StandardCharsets.UTF_8);
            return ToolResult.ok("已写入 " + path + "（" + content.getBytes(StandardCharsets.UTF_8).length + " 字节）");
        } catch (Exception e) {
            return ToolResult.error("写入文件失败: " + e.getMessage());
        }
    }
}
