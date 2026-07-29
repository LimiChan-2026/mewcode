package com.mewcode.tool;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public final class ReadFileTool implements Tool {
    static final int MAX_BYTES = 256 * 1024;
    static final int MAX_LINES = 2000;
    @Override public String name() { return "ReadFile"; }
    @Override public String description() { return "读取文本文件并返回带行号的内容。用于检查代码、配置和文档。"; }
    @Override public boolean readOnly() { return true; }

    @Override
    public Map<String, Object> schema() {
        return ToolSupport.schema(Map.of("path", ToolSupport.stringProperty("要读取的文件路径")), "path");
    }

    @Override
    public ToolResult execute(Map<String, Object> arguments) {
        try {
            Path path = ToolContext.current().resolvePath(ToolSupport.requiredString(arguments, "path"));
            if (!Files.exists(path)) return ToolResult.error("文件不存在: " + path);
            if (Files.isDirectory(path)) return ToolResult.error("路径是目录，不能作为文件读取: " + path);
            if (!Files.isReadable(path)) return ToolResult.error("文件不可读: " + path);
            byte[] bytes;
            try (InputStream input = Files.newInputStream(path)) {
                bytes = input.readNBytes(MAX_BYTES + 1);
            }
            boolean byteLimited = bytes.length > MAX_BYTES;
            int length = Math.min(bytes.length, MAX_BYTES);
            String[] lines = new String(bytes, 0, length, java.nio.charset.StandardCharsets.UTF_8)
                    .split("\\R", -1);
            StringBuilder numbered = new StringBuilder();
            int count = Math.min(lines.length, MAX_LINES);
            for (int i = 0; i < count; i++) {
                if (i > 0) numbered.append('\n');
                numbered.append(String.format("%6d\t%s", i + 1, lines[i]));
            }
            if (byteLimited || lines.length > MAX_LINES) {
                numbered.append("\n[truncated: read limit ")
                        .append(MAX_BYTES).append(" bytes / ").append(MAX_LINES)
                        .append(" lines]");
            }
            return ToolResult.ok(numbered.toString());
        } catch (Exception e) {
            return ToolResult.error("读取文件失败: " + e.getMessage());
        }
    }
}
