package com.mewcode.skills;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.HashSet;
import java.util.Enumeration;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Downloads a standalone Skill archive, or resolves supported Skill catalogue pages to one. */
public final class Install {
    private static final long MAX_BYTES = 50L * 1024 * 1024;
    private static final int MAX_ZIP_ENTRIES = 4096;
    private static final long MAX_ENTRY_BYTES = 10L * 1024 * 1024;
    private static final long MAX_UNCOMPRESSED_BYTES = 50L * 1024 * 1024;
    private static final long MAX_COMPRESSION_RATIO = 100;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern ZIP_LINK = Pattern.compile("(?i)(?:href=[\\\"'])([^\\\"']+\\.zip(?:\\?[^\\\"']*)?)");
    private Install() { }

    public static String installFromUrl(String source, Catalog catalog, Path workDir) throws IOException, InterruptedException {
        URI uri = URI.create(source);
        Download initial = download(uri);
        try {
            if (isZip(initial.file())) return installZip(initial.file(), catalog, workDir);
            String html = Files.readString(initial.file(), StandardCharsets.UTF_8);
            URI zipLink = findZipLink(uri, html);
            if (zipLink != null) {
                try (Download resolved = download(zipLink)) { return installZip(resolved.file(), catalog, workDir); }
            }
            SkillsShTarget target = skillsShTarget(uri);
            if (target != null) return installSkillsSh(target, catalog, workDir);
            throw new IOException("source is not a zip and no downloadable .zip link was found: " + source);
        } finally { initial.close(); }
    }

    private static String installSkillsSh(SkillsShTarget target, Catalog catalog, Path workDir)
            throws IOException, InterruptedException {
        String branch = "main";
        try (Download metadata = download(URI.create("https://api.github.com/repos/" + target.owner + "/" + target.repository))) {
            JsonNode root = JSON.readTree(Files.readString(metadata.file(), StandardCharsets.UTF_8));
            branch = root.path("default_branch").asText("main");
        }
        URI archive = URI.create("https://codeload.github.com/" + target.owner + "/" + target.repository
                + "/zip/refs/heads/" + URLEncoder.encode(branch, StandardCharsets.UTF_8));
        try (Download download = download(archive)) {
            return installNestedSkill(download.file(), target.skill, catalog, workDir);
        }
    }

    private static Download download(URI uri) throws IOException, InterruptedException {
        Path file = Files.createTempFile("mewcode-skill-", ".download");
        try {
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(60)).followRedirects(HttpClient.Redirect.NORMAL).build();
            HttpRequest request = HttpRequest.newBuilder(uri).header("User-Agent", "mewcode-skill-installer").GET().build();
            HttpResponse<java.io.InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() / 100 != 2) throw new IOException("download failed: HTTP " + response.statusCode() + " for " + uri);
            try (var in = response.body(); var out = Files.newOutputStream(file)) {
                byte[] buffer = new byte[8192]; long total = 0; int read;
                while ((read = in.read(buffer)) >= 0) {
                    total += read; if (total > MAX_BYTES) throw new IOException("skill download exceeds 50 MB");
                    out.write(buffer, 0, read);
                }
            }
            return new Download(file);
        } catch (IOException | InterruptedException e) { Files.deleteIfExists(file); throw e; }
    }

    private static boolean isZip(Path file) throws IOException {
        byte[] magic;
        try (var input = Files.newInputStream(file)) {
            magic = input.readNBytes(4);
        }
        return magic.length >= 4 && magic[0] == 'P' && magic[1] == 'K' && magic[2] == 3 && magic[3] == 4;
    }

    private static URI findZipLink(URI page, String html) {
        Matcher matcher = ZIP_LINK.matcher(html);
        return matcher.find() ? page.resolve(matcher.group(1).replace("&amp;", "&")) : null;
    }

    /** Extracts a conventional zip whose top-level directory is the Skill name. */
    private static String installZip(Path zipFile, Catalog catalog, Path workDir) throws IOException {
        try (ZipFile zip = new ZipFile(zipFile.toFile())) {
            String top = onlyTopLevel(zip);
            if (!SkillParser.NAME.matcher(top).matches()) throw new IOException("invalid skill directory name: " + top);
            extract(zip, entry -> entry.getName().replace('\\', '/').startsWith(top + "/"), top, false);
            catalog.reload(workDir); return top;
        }
    }

    /** Extracts the selected skills.sh entry from a GitHub repository archive. */
    private static String installNestedSkill(Path zipFile, String skill, Catalog catalog, Path workDir) throws IOException {
        try (ZipFile zip = new ZipFile(zipFile.toFile())) {
            String suffix = "/skills/" + skill + "/SKILL.md";
            String root = null;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                String name = safeName(entries.nextElement());
                if (name.endsWith(suffix)) {
                    String candidate = name.substring(0, name.length() - "SKILL.md".length());
                    if (root != null && !root.equals(candidate)) throw new IOException("ambiguous skill in repository archive: " + skill);
                    root = candidate;
                }
            }
            if (root == null) throw new IOException("skill " + skill + " was not found in repository archive");
            final String sourceRoot = root;
            extract(zip, entry -> entry.getName().replace('\\', '/').startsWith(sourceRoot), skill, true);
            catalog.reload(workDir); return skill;
        }
    }

    private static void extract(ZipFile zip, java.util.function.Predicate<ZipEntry> include, String targetName, boolean stripRoot) throws IOException {
        Path homeSkills = Path.of(System.getProperty("user.home"), ".mewcode", "skills").toAbsolutePath().normalize();
        Files.createDirectories(homeSkills);
        Path target = homeSkills.resolve(targetName).normalize();
        if (!target.startsWith(homeSkills)) throw new IOException("unsafe skill target");
        if (Files.exists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("skill already exists: " + targetName);
        }
        Path staging = homeSkills.resolve("." + targetName + ".tmp-" + UUID.randomUUID()).normalize();
        Files.createDirectory(staging);
        try {
            validateArchive(zip);
            Enumeration<? extends ZipEntry> entries = zip.entries();
            long totalWritten = 0;
            Set<String> outputs = new HashSet<>();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = safeName(entry);
                if (!include.test(entry) || entry.isDirectory()) continue;
                String relative;
                if (stripRoot) {
                    int slash = name.indexOf("/skills/" + targetName + "/");
                    if (slash < 0) continue;
                    relative = name.substring(slash + ("/skills/" + targetName + "/").length());
                } else {
                    int slash = name.indexOf('/');
                    relative = slash < 0 ? "" : name.substring(slash + 1);
                }
                if (relative.isBlank()) continue;
                Path out = staging.resolve(relative).normalize();
                if (!out.startsWith(staging)) throw new IOException("unsafe path in zip");
                String outputKey = staging.relativize(out).toString();
                if (!outputs.add(outputKey)) throw new IOException("duplicate file in zip: " + relative);
                Files.createDirectories(out.getParent());
                long entryWritten = 0;
                try (var input = zip.getInputStream(entry);
                     var output = Files.newOutputStream(out, java.nio.file.StandardOpenOption.CREATE_NEW,
                             java.nio.file.StandardOpenOption.WRITE)) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = input.read(buffer)) >= 0) {
                        entryWritten += read;
                        totalWritten += read;
                        if (entryWritten > MAX_ENTRY_BYTES) {
                            throw new IOException("zip entry exceeds " + MAX_ENTRY_BYTES + " bytes: " + name);
                        }
                        if (totalWritten > MAX_UNCOMPRESSED_BYTES) {
                            throw new IOException("zip exceeds " + MAX_UNCOMPRESSED_BYTES
                                    + " uncompressed bytes");
                        }
                        output.write(buffer, 0, read);
                    }
                }
            }
            try {
                Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                Files.move(staging, target);
            }
        } catch (IOException | RuntimeException error) {
            deleteTree(staging);
            throw error;
        }
    }

    private static void validateArchive(ZipFile zip) throws IOException {
        Enumeration<? extends ZipEntry> entries = zip.entries();
        int count = 0;
        long declaredTotal = 0;
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            safeName(entry);
            if (++count > MAX_ZIP_ENTRIES) {
                throw new IOException("zip contains more than " + MAX_ZIP_ENTRIES + " entries");
            }
            if (entry.isDirectory()) continue;
            long size = entry.getSize();
            long compressed = entry.getCompressedSize();
            if (size > MAX_ENTRY_BYTES) {
                throw new IOException("zip entry exceeds " + MAX_ENTRY_BYTES + " bytes: " + entry.getName());
            }
            if (size >= 0) {
                declaredTotal += size;
                if (declaredTotal > MAX_UNCOMPRESSED_BYTES) {
                    throw new IOException("zip exceeds " + MAX_UNCOMPRESSED_BYTES
                            + " uncompressed bytes");
                }
                if (size > 0 && compressed == 0
                        || compressed > 0 && size / Math.max(1, compressed) > MAX_COMPRESSION_RATIO) {
                    throw new IOException("suspicious compression ratio: " + entry.getName());
                }
            }
        }
    }

    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        try (var walk = Files.walk(root)) {
            for (Path path : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException ignored) {
            // Best-effort cleanup; the staging name remains hidden and is never loaded by Catalog.
        }
    }

    private static String onlyTopLevel(ZipFile zip) throws IOException {
        String top = null; Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            String name = safeName(entries.nextElement());
            String first = name.split("/", 2)[0];
            if (top == null) top = first; else if (!top.equals(first)) throw new IOException("zip must contain one top-level skill directory");
        }
        if (top == null) throw new IOException("empty skill zip"); return top;
    }

    private static String safeName(ZipEntry entry) throws IOException {
        String name = entry.getName().replace('\\', '/');
        if (name.startsWith("/") || name.contains("../") || name.startsWith("..")) throw new IOException("unsafe path in zip");
        return name;
    }

    private static SkillsShTarget skillsShTarget(URI uri) {
        if (!"www.skills.sh".equalsIgnoreCase(uri.getHost()) && !"skills.sh".equalsIgnoreCase(uri.getHost())) return null;
        String[] parts = uri.getPath().replaceFirst("^/", "").split("/");
        return parts.length == 3 && !parts[0].isBlank() && !parts[1].isBlank() && SkillParser.NAME.matcher(parts[2]).matches()
                ? new SkillsShTarget(parts[0], parts[1], parts[2]) : null;
    }

    private record SkillsShTarget(String owner, String repository, String skill) { }
    private record Download(Path file) implements AutoCloseable { @Override public void close() throws IOException { Files.deleteIfExists(file); } }
}
