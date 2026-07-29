package com.mewcode.security;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;

/**
 * Binds trust to a canonical repository path and the digest of project executable configuration.
 * A changed MCP or Hook file therefore invalidates the previous decision.
 */
public final class RepositoryTrust {
    private static final List<String> EXECUTABLE_CONFIGS =
            List.of(".mewcode.yaml", ".mewcode/hooks.yaml",
                    ".mewcode/settings.yaml", ".mewcode/settings.local.yaml");

    private RepositoryTrust() { }

    public static Status inspect(Path projectRoot) throws IOException {
        Path root = canonicalRoot(projectRoot);
        List<Path> configs = executableConfigs(root);
        if (configs.isEmpty()) return new Status(root, "", List.of(), true);
        String digest = digest(root, configs);
        Properties trusted = loadStore();
        boolean accepted = digest.equals(trusted.getProperty(pathKey(root)));
        return new Status(root, digest, List.copyOf(configs), accepted);
    }

    public static Status trust(Path projectRoot) throws IOException {
        Status status = inspect(projectRoot);
        if (status.configs().isEmpty()) return status;
        Properties trusted = loadStore();
        trusted.setProperty(pathKey(status.root()), status.digest());
        saveStore(trusted);
        return new Status(status.root(), status.digest(), status.configs(), true);
    }

    public static String describe(Status status) {
        if (status.configs().isEmpty()) return "项目不包含可执行 MCP/Hook 配置。";
        StringBuilder description = new StringBuilder()
                .append("项目目录: ").append(status.root()).append('\n')
                .append("配置摘要: ").append(status.digest()).append('\n')
                .append("权限范围: 子进程/网络/Hook（以配置声明为准）");
        for (Path config : status.configs()) {
            description.append("\n- ").append(config);
            try {
                Files.readAllLines(config, StandardCharsets.UTF_8).stream()
                        .map(String::trim)
                        .filter(line -> line.startsWith("command:")
                                || line.startsWith("args:")
                                || line.startsWith("type:")
                                || line.startsWith("defaultMode:")
                                || line.startsWith("- \"Bash")
                                || line.startsWith("- 'Bash")
                                || line.startsWith("- Bash"))
                        .limit(12)
                        .map(SecretRedactor::redact)
                        .forEach(line -> description.append("\n    ").append(line));
            } catch (IOException ignored) {
                description.append("（无法读取详情）");
            }
        }
        return description.toString();
    }

    private static List<Path> executableConfigs(Path root) {
        List<Path> configs = new ArrayList<>();
        for (String relative : EXECUTABLE_CONFIGS) {
            Path candidate = root.resolve(relative).normalize();
            if (candidate.startsWith(root) && Files.isRegularFile(candidate)) configs.add(candidate);
        }
        return configs;
    }

    private static String digest(Path root, List<Path> configs) throws IOException {
        MessageDigest digest = sha256();
        digest.update(root.toString().getBytes(StandardCharsets.UTF_8));
        for (Path config : configs) {
            digest.update((byte) 0);
            digest.update(root.relativize(config).toString().replace('\\', '/')
                    .getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(Files.readAllBytes(config));
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static String pathKey(Path root) {
        MessageDigest digest = sha256();
        return HexFormat.of().formatHex(
                digest.digest(root.toString().getBytes(StandardCharsets.UTF_8)));
    }

    private static Path canonicalRoot(Path root) throws IOException {
        Path normalized = (root == null ? Path.of("") : root).toAbsolutePath().normalize();
        return normalized.toRealPath();
    }

    private static Properties loadStore() throws IOException {
        Properties properties = new Properties();
        Path path = storePath();
        if (!Files.isRegularFile(path)) return properties;
        try (InputStream input = Files.newInputStream(path)) {
            properties.load(input);
        }
        return properties;
    }

    private static void saveStore(Properties properties) throws IOException {
        Path path = storePath();
        Files.createDirectories(path.getParent());
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        try (OutputStream output = Files.newOutputStream(temporary)) {
            properties.store(output,
                    "MewCode repository trust: canonical-path hash -> executable-config digest");
        }
        try {
            Files.move(temporary, path,
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
        }
        SecureFiles.hardenOwnerOnly(path.getParent());
        SecureFiles.hardenOwnerOnly(path);
    }

    private static Path storePath() {
        return Path.of(System.getProperty("user.home", "."), ".mewcode",
                "trusted-projects.properties");
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    public record Status(Path root, String digest, List<Path> configs, boolean trusted) {
        public boolean requiresDecision() {
            return !configs.isEmpty() && !trusted;
        }
    }
}
