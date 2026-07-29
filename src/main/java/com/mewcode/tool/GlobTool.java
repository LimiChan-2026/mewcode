package com.mewcode.tool;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class GlobTool implements Tool {
    private static final int MAX_RESULTS = 100;

    @Override public String name() { return "Glob"; }
    @Override public String description() { return "按 glob 模式查找文件，例如 **/*.java。"; }
    @Override public boolean readOnly() { return true; }

    @Override
    public Map<String, Object> schema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("pattern", ToolSupport.stringProperty("glob 模式，例如 **/*.java"));
        properties.put("path", ToolSupport.stringProperty("搜索根目录，默认当前目录"));
        return ToolSupport.schema(properties, "pattern");
    }

    @Override
    public ToolResult execute(Map<String, Object> arguments) {
        try {
            String glob = ToolSupport.requiredString(arguments, "pattern").replace('\\', '/');
            Path root = ToolContext.current().resolvePath(ToolSupport.optionalString(arguments, "path", "."));
            if (!Files.isDirectory(root)) return ToolResult.error("搜索根目录不存在或不是目录: " + root);
            Pattern matcher = Pattern.compile(globToRegex(glob));
            List<String> matches;
            try (Stream<Path> paths = Files.walk(root)) {
                matches = paths.filter(Files::isRegularFile)
                        .map(path -> root.relativize(path).toString().replace('\\', '/'))
                        .filter(path -> matcher.matcher(path).matches())
                        .sorted(Comparator.naturalOrder())
                        .limit(MAX_RESULTS + 1L)
                        .toList();
            }
            if (matches.isEmpty()) return ToolResult.ok("无匹配");
            boolean truncated = matches.size() > MAX_RESULTS;
            String result = String.join("\n", matches.subList(0, Math.min(matches.size(), MAX_RESULTS)));
            return ToolResult.ok(truncated ? result + "\n[truncated]" : result);
        } catch (Exception e) {
            return ToolResult.error("文件查找失败: " + e.getMessage());
        }
    }

    static String globToRegex(String glob) {
        StringBuilder regex = new StringBuilder("^");
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*') {
                if (i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                    i++;
                    if (i + 1 < glob.length() && glob.charAt(i + 1) == '/') {
                        i++;
                        regex.append("(?:.*/)?");
                    } else regex.append(".*");
                } else regex.append("[^/]*");
            } else if (c == '?') regex.append("[^/]");
            else {
                if (".()[]{}+$^|\\".indexOf(c) >= 0) regex.append('\\');
                regex.append(c);
            }
        }
        return regex.append('$').toString();
    }
}
