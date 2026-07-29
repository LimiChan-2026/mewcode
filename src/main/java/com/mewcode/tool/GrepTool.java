package com.mewcode.tool;

import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Stream;

public final class GrepTool implements Tool {
    private static final int MAX_RESULTS = 100;

    @Override public String name() { return "Grep"; }
    @Override public String description() { return "用 Java 正则表达式搜索文件内容，返回文件、行号和命中行。"; }
    @Override public boolean readOnly() { return true; }

    @Override
    public Map<String, Object> schema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("pattern", ToolSupport.stringProperty("Java Pattern 正则表达式"));
        properties.put("path", ToolSupport.stringProperty("文件或搜索根目录，默认当前目录"));
        properties.put("glob", ToolSupport.stringProperty("可选文件过滤模式，例如 *.java 或 **/*.java"));
        return ToolSupport.schema(properties, "pattern");
    }

    @Override
    public ToolResult execute(Map<String, Object> arguments) {
        final Pattern search;
        try {
            search = Pattern.compile(ToolSupport.requiredString(arguments, "pattern"));
        } catch (PatternSyntaxException e) {
            return ToolResult.error("正则表达式无效: " + e.getDescription());
        } catch (Exception e) {
            return ToolResult.error(e.getMessage());
        }
        try {
            Path root = ToolContext.current().resolvePath(ToolSupport.optionalString(arguments, "path", "."));
            if (!Files.exists(root)) return ToolResult.error("搜索路径不存在: " + root);
            String glob = ToolSupport.optionalString(arguments, "glob", "");
            Pattern filePattern = glob.isBlank() ? null : Pattern.compile(GlobTool.globToRegex(glob.replace('\\', '/')));
            List<String> hits = new ArrayList<>();
            List<Path> files;
            if (Files.isRegularFile(root)) files = List.of(root);
            else try (Stream<Path> paths = Files.walk(root)) { files = paths.filter(Files::isRegularFile).toList(); }
            boolean truncated = false;
            outer: for (Path file : files) {
                String relative = Files.isDirectory(root) ? root.relativize(file).toString().replace('\\', '/') : file.getFileName().toString();
                if (filePattern != null && !filePattern.matcher(relative).matches()) continue;
                try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    String line;
                    int lineNumber = 0;
                    while ((line = reader.readLine()) != null) {
                        lineNumber++;
                        if (line.length() > 1_000_000) continue;
                        if (search.matcher(line).find()) {
                            hits.add(relative + ":" + lineNumber + ":" + Truncate.characters(line, 500));
                            if (hits.size() >= MAX_RESULTS) { truncated = true; break outer; }
                        }
                    }
                } catch (Exception ignored) {
                    // Binary, unreadable and malformed UTF-8 files are skipped individually.
                }
            }
            if (hits.isEmpty()) return ToolResult.ok("无命中");
            String result = String.join("\n", hits);
            return ToolResult.ok(truncated ? result + "\n[truncated]" : result);
        } catch (Exception e) {
            return ToolResult.error("内容搜索失败: " + e.getMessage());
        }
    }
}
