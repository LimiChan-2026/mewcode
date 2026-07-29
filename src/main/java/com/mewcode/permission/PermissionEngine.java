package com.mewcode.permission;

import com.mewcode.llm.ToolCall;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.representer.Representer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The first four permission layers: immutable danger blacklist, project sandbox, configured
 * rules, and the selected mode's safe fallback. An {@link Decision#ASK} is handled by Agent.
 */
public final class PermissionEngine {
    private final Path root;
    private final RuleSet user;
    private final RuleSet project;
    private final RuleSet local;
    private final Path localPath;
    private final Mode startMode;

    private PermissionEngine(Path root, RuleSet user, RuleSet project, RuleSet local,
                             Path localPath, Mode startMode) {
        this.root = root;
        this.user = user;
        this.project = project;
        this.local = local;
        this.localPath = localPath;
        this.startMode = startMode;
    }

    public static PermissionEngine create(Path requestedRoot) {
        return create(requestedRoot, false);
    }

    /**
     * Loads repository-local modes and rules only after the repository executable
     * configuration has crossed the trust boundary.
     */
    public static PermissionEngine create(Path requestedRoot, boolean allowProjectSettings) {
        Path fallback = requestedRoot == null ? Path.of("").toAbsolutePath() : requestedRoot.toAbsolutePath().normalize();
        Path root;
        try {
            root = Sandbox.resolveRoot(fallback);
        } catch (IOException | RuntimeException error) {
            System.err.println("权限引擎降级：无法解析项目根目录（" + error.getMessage() + "）。");
            root = fallback;
        }
        Path projectPath = root.resolve(".mewcode").resolve("settings.yaml");
        Path localPath = root.resolve(".mewcode").resolve("settings.local.yaml");
        Path userPath = Path.of(System.getProperty("user.home", "."), ".mewcode", "settings.yaml");
        Settings userSettings = Settings.load(userPath);
        Settings projectSettings = allowProjectSettings
                ? Settings.load(projectPath) : Settings.empty();
        Settings localSettings = allowProjectSettings
                ? Settings.load(localPath) : Settings.empty();
        Mode mode = firstMode(localSettings, projectSettings, userSettings).orElse(Mode.DEFAULT);
        return new PermissionEngine(root, Settings.rules(userSettings), Settings.rules(projectSettings),
                Settings.rules(localSettings), localPath, mode);
    }

    public CheckResult check(Mode mode, ToolCall call, boolean readOnly) {
        return check(mode, call, readOnly, root);
    }

    /**
     * Checks against the exact execution root carried by ToolContext. This prevents a worktree
     * tool from being authorized against the main repository while executing somewhere else.
     */
    public CheckResult check(Mode mode, ToolCall call, boolean readOnly, Path executionRoot) {
        Mode activeMode = mode == null ? Mode.DEFAULT : mode;
        Path effectiveRoot = canonicalExecutionRoot(executionRoot);
        Category category = Settings.categorize(call.name(), readOnly);
        String friendly = Settings.friendlyName(call.name());
        Settings.TargetInfo target = Settings.target(call);

        if ("Bash".equals(friendly) && category == Category.EXEC
                && !target.target().isBlank() && Blacklist.hits(target.target())) {
            return new CheckResult(Decision.DENY, "命中危险命令黑名单：" + abbreviate(target.target()));
        }
        if (target.file()) {
            if (!target.valid()) return new CheckResult(Decision.DENY, "无法解析文件路径参数，安全拒绝");
            if (!Sandbox.allows(effectiveRoot, target.target())) {
                return new CheckResult(Decision.DENY, "路径在项目目录之外：" + target.target());
            }
        }
        List<String> ruleTargets = ruleTargets(target, effectiveRoot);
        for (RuleSet rules : List.of(local, project, user)) {
            Optional<Decision> decision = rules.match(friendly, ruleTargets);
            if (decision.isPresent()) {
                return decision.get() == Decision.DENY
                        ? new CheckResult(Decision.DENY, "匹配 deny 规则：" + friendly)
                        : new CheckResult(Decision.ALLOW, "");
            }
        }
        Decision fallback = modeFallback(activeMode, category);
        if (fallback == Decision.ALLOW) return new CheckResult(Decision.ALLOW, "");
        return new CheckResult(Decision.ASK,
                activeMode.displayName() + " 模式下 " + categoryName(category)
                        + " 类操作需确认；执行根目录：" + effectiveRoot);
    }

    /** Persists one exact allow rule to the untracked local settings layer. */
    public synchronized void persistLocalAllow(ToolCall call) throws IOException {
        persistLocalAllow(call, root);
    }

    public synchronized void persistLocalAllow(ToolCall call, Path executionRoot) throws IOException {
        Optional<Rule> maybeRule = ruleFor(call, canonicalExecutionRoot(executionRoot));
        if (maybeRule.isEmpty()) return;
        Rule rule = maybeRule.get();
        String text = rule.tool() + (rule.pattern().isEmpty() ? "" : "(" + rule.pattern() + ")");
        Settings existing = Settings.load(localPath);
        List<String> allow = new ArrayList<>(existing.allow());
        if (!allow.contains(text)) allow.add(text);
        Map<String, Object> document = new LinkedHashMap<>();
        if (existing.defaultMode() != null && !existing.defaultMode().isBlank()) {
            document.put("defaultMode", existing.defaultMode());
        }
        Map<String, Object> permissions = new LinkedHashMap<>();
        permissions.put("allow", allow);
        if (!existing.deny().isEmpty()) permissions.put("deny", existing.deny());
        document.put("permissions", permissions);
        Files.createDirectories(localPath.getParent());
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setPrettyFlow(true);
        Files.writeString(localPath, new Yaml(new Representer(options), options).dump(document));
        local.addAllow(rule);
    }

    public Mode startMode() {
        return startMode;
    }

    public Path root() {
        return root;
    }

    public Path localPath() {
        return localPath;
    }

    static Decision modeFallback(Mode mode, Category category) {
        if (category == Category.READ || mode == Mode.BYPASS) return Decision.ALLOW;
        if (mode == Mode.ACCEPT_EDITS && category == Category.WRITE) return Decision.ALLOW;
        return Decision.ASK;
    }

    private Optional<Rule> ruleFor(ToolCall call, Path executionRoot) {
        Settings.TargetInfo target = Settings.target(call);
        String friendly = Settings.friendlyName(call.name());
        if ("Bash".equals(friendly)) {
            return target.valid() ? Optional.of(new Rule("Bash", Rule.escapeGlob(target.target()), true)) : Optional.empty();
        }
        if (!target.file()) {
            // Tools without a target parameter (e.g. MCP tools) persist as an exact tool-name rule.
            return friendly.isBlank() ? Optional.empty() : Optional.of(new Rule(friendly, "", true));
        }
        if (!target.valid() || !Sandbox.allows(executionRoot, target.target())) return Optional.empty();
        Path absolute = absoluteTarget(target.target(), executionRoot);
        return Optional.of(new Rule(
                friendly, Rule.escapeGlob(absolute.toString().replace('\\', '/')), true));
    }

    private static List<String> ruleTargets(Settings.TargetInfo target, Path executionRoot) {
        if (!target.file() || !target.valid()) return List.of(target.target());
        return List.of(target.target(),
                absoluteTarget(target.target(), executionRoot)
                        .toString().replace('\\', '/'));
    }

    private static Path absoluteTarget(String target, Path executionRoot) {
        Path absolute = Path.of(target);
        if (!absolute.isAbsolute()) absolute = executionRoot.resolve(absolute);
        absolute = absolute.toAbsolutePath().normalize();
        try {
            return Sandbox.resolveLinksOrExistingAncestor(absolute);
        } catch (IOException | RuntimeException ignored) {
            return absolute;
        }
    }

    private Path canonicalExecutionRoot(Path executionRoot) {
        Path candidate = executionRoot == null ? root : executionRoot.toAbsolutePath().normalize();
        try {
            return Sandbox.resolveRoot(candidate);
        } catch (IOException | RuntimeException ignored) {
            return candidate;
        }
    }

    private static Optional<Mode> firstMode(Settings... settings) {
        for (Settings setting : settings) {
            Optional<Mode> parsed = Mode.parse(setting.defaultMode());
            if (parsed.isPresent()) return parsed;
        }
        return Optional.empty();
    }

    private static String categoryName(Category category) {
        return switch (category) {
            case READ -> "只读";
            case WRITE -> "文件写入";
            case EXEC -> "命令执行";
        };
    }

    private static String abbreviate(String value) {
        String compact = value.replaceAll("\\s+", " ").trim();
        return compact.length() <= 100 ? compact : compact.substring(0, 97) + "...";
    }

    public record CheckResult(Decision decision, String reason) { }
}
