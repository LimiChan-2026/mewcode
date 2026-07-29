package com.mewcode.skills;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import static org.junit.jupiter.api.Assertions.*;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class InstallTest {
    @TempDir Path temp;
    @Test void followsZipLinkFromHtmlCataloguePage() throws Exception {
        byte[] zip = skillZip();
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/catalog", exchange -> respond(exchange, "<a href=\"/demo.zip\">download</a>".getBytes(), "text/html"));
        server.createContext("/demo.zip", exchange -> respond(exchange, zip, "application/zip"));
        server.start();
        String oldHome = System.getProperty("user.home");
        try {
            System.setProperty("user.home", temp.resolve("home").toString());
            Catalog catalog = new Catalog();
            String name = Install.installFromUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/catalog", catalog, temp);
            assertEquals("demo", name);
            assertTrue(catalog.get("demo").isPresent());
        } finally { System.setProperty("user.home", oldHome); server.stop(0); }
    }
    @Test void rejectsZipSlipBeforeWriting() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) { zip.putNextEntry(new ZipEntry("../../bad")); zip.write(1); zip.closeEntry(); }
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/bad.zip", exchange -> respond(exchange, bytes.toByteArray(), "application/zip")); server.start();
        String oldHome = System.getProperty("user.home");
        try {
            System.setProperty("user.home", temp.resolve("home").toString());
            assertThrows(java.io.IOException.class, () -> Install.installFromUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/bad.zip", new Catalog(), temp));
        } finally { System.setProperty("user.home", oldHome); server.stop(0); }
    }
    @Test void rejectsSuspiciousCompressionRatioAndCleansStaging() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("bomb/SKILL.md"));
            zip.write("---\nname: bomb\ndescription: Test\n---\nBody".getBytes());
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("bomb/data.bin"));
            zip.write(new byte[11 * 1024 * 1024]);
            zip.closeEntry();
        }
        assertRejectedArchive(bytes.toByteArray(), "bomb");
    }
    @Test void rejectsArchivesWithTooManyEntriesAndCleansStaging() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("crowded/SKILL.md"));
            zip.write("---\nname: crowded\ndescription: Test\n---\nBody".getBytes());
            zip.closeEntry();
            for (int i = 0; i < 4_097; i++) {
                zip.putNextEntry(new ZipEntry("crowded/files/" + i));
                zip.write(i & 0xff);
                zip.closeEntry();
            }
        }
        assertRejectedArchive(bytes.toByteArray(), "crowded");
    }

    private void assertRejectedArchive(byte[] archive, String skillName) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/bad.zip",
                exchange -> respond(exchange, archive, "application/zip"));
        server.start();
        String oldHome = System.getProperty("user.home");
        Path home = temp.resolve("home-" + skillName);
        try {
            System.setProperty("user.home", home.toString());
            assertThrows(java.io.IOException.class, () -> Install.installFromUrl(
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/bad.zip",
                    new Catalog(), temp));
            assertFalse(java.nio.file.Files.exists(
                    home.resolve(".mewcode/skills").resolve(skillName)));
            Path skills = home.resolve(".mewcode/skills");
            if (java.nio.file.Files.isDirectory(skills)) {
                try (var entries = java.nio.file.Files.list(skills)) {
                    assertTrue(entries.noneMatch(path ->
                            path.getFileName().toString().startsWith("." + skillName + ".tmp-")));
                }
            }
        } finally {
            System.setProperty("user.home", oldHome);
            server.stop(0);
        }
    }
    private static byte[] skillZip() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("demo/SKILL.md")); zip.write("---\nname: demo\ndescription: Test\n---\nBody".getBytes()); zip.closeEntry();
        }
        return bytes.toByteArray();
    }
    private static void respond(com.sun.net.httpserver.HttpExchange exchange, byte[] bytes, String type) throws java.io.IOException {
        exchange.getResponseHeaders().set("Content-Type", type); exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes); exchange.close();
    }
}
