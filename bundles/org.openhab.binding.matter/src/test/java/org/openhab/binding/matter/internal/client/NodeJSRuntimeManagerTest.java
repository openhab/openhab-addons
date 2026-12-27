/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.matter.internal.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.ProcessBuilder.Redirect;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Tests for {@link NodeJSRuntimeManager}
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
@DisabledOnOs(OS.WINDOWS)
class NodeJSRuntimeManagerTest {
    private static final String RELEASE = "v24.99.0";
    // 32-bit ARM gets the latest Node.js 22 instead of 24
    private static final String INDEX = "[{\"version\":\"v24.99.0\"},{\"version\":\"v22.99.0\"}]";

    @TempDir
    @NonNullByDefault({})
    Path tempDir;

    // Request path to response body. Anything else gets a 404.
    private final Map<String, byte[]> served = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private @NonNullByDefault({}) HttpServer server;
    private @NonNullByDefault({}) HttpClient client;
    private @NonNullByDefault({}) NodeJSRuntimeManager manager;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
        client = new HttpClient();
        client.start();
        manager = new NodeJSRuntimeManager(client, "http://127.0.0.1:" + server.getAddress().getPort() + "/");
    }

    @AfterEach
    void tearDown() throws Exception {
        client.stop();
        server.stop(0);
    }

    @Test
    void supportedVersionsMatchMatterJs() {
        assertFalse(NodeJSRuntimeManager.isSupportedVersion("18.20.4"));
        assertFalse(NodeJSRuntimeManager.isSupportedVersion("20.18.3"));
        assertTrue(NodeJSRuntimeManager.isSupportedVersion("20.19.0"));
        assertTrue(NodeJSRuntimeManager.isSupportedVersion("20.19.2"));
        assertFalse(NodeJSRuntimeManager.isSupportedVersion("21.7.3"));
        assertFalse(NodeJSRuntimeManager.isSupportedVersion("22.9.0"));
        assertFalse(NodeJSRuntimeManager.isSupportedVersion("22.12.0"));
        assertTrue(NodeJSRuntimeManager.isSupportedVersion("22.13.0"));
        assertTrue(NodeJSRuntimeManager.isSupportedVersion("24.21.0"));
    }

    @Test
    void parseVersionIgnoresPreReleaseSuffix() {
        assertEquals("24.21.0", NodeJSRuntimeManager.parseVersion("v24.21.0"));
        assertEquals("24.0.0", NodeJSRuntimeManager.parseVersion("v24.0.0-rc.1"));
        assertEquals("25.0.0", NodeJSRuntimeManager.parseVersion("v25.0.0-nightly20261201abc"));
        assertNull(NodeJSRuntimeManager.parseVersion("24.21.0"));
        assertNull(NodeJSRuntimeManager.parseVersion("command not found"));
        assertNull(NodeJSRuntimeManager.parseVersion(".download-123"));
        assertNull(NodeJSRuntimeManager.parseVersion(null));
    }

    @Test
    void versionsCompareByNumber() {
        assertTrue(NodeJSRuntimeManager.compareVersions("v22.9.0", "v22.24.0") < 0);
        assertTrue(NodeJSRuntimeManager.compareVersions("v24.0.0", "v22.24.0") > 0);
        assertEquals(0, NodeJSRuntimeManager.compareVersions("v22.13.0", "22.13.0"));
    }

    @Test
    void findChecksumMatchesWholeFileName() {
        String checksums = """
                aaaa  node-v22.24.0-linux-armv7l.tar.xz
                bbbb  node-v22.24.0-linux-armv7l.tar.gz
                cccc  node-v22.24.0-linux-arm64.tar.gz
                """;
        assertEquals("bbbb", NodeJSRuntimeManager.findChecksum(checksums, "node-v22.24.0-linux-armv7l.tar.gz"));
        assertNull(NodeJSRuntimeManager.findChecksum(checksums, "node-v22.24.0-linux-x64.tar.gz"));
    }

    @Test
    void installThatRunsIsUsed() throws IOException {
        Path versionDir = tempDir.resolve("v24.21.0");
        Path node = createNode(versionDir, "v24.21.0", "v24.21.0");

        assertEquals(node, manager.findInstalled(versionDir, "v24.21.0"));
    }

    @Test
    void installThatDoesNotRunIsIgnored() throws IOException {
        Path versionDir = tempDir.resolve("v24.21.0");
        createNode(versionDir, "v24.21.0", null);

        assertNull(manager.findInstalled(versionDir, "v24.21.0"));
    }

    @Test
    void installReportingAnotherVersionIsIgnored() throws IOException {
        Path versionDir = tempDir.resolve("v24.21.0");
        createNode(versionDir, "v24.21.0", "v24.20.0");

        assertNull(manager.findInstalled(versionDir, "v24.21.0"));
    }

    @Test
    void newestSupportedInstallIsUsed() throws IOException {
        createNode(tempDir.resolve("v22.9.0"), "v22.9.0", "v22.9.0");
        Path expected = createNode(tempDir.resolve("v24.21.0"), "v24.21.0", "v24.21.0");
        createNode(tempDir.resolve("v24.24.0"), "v24.24.0", null);
        Files.createDirectories(tempDir.resolve("v24.30.0-old"));
        Files.createDirectories(tempDir.resolve(".download-123"));

        assertEquals(expected, manager.findNewestInstalled(tempDir));
        assertNull(manager.findNewestInstalled(tempDir.resolve("missing")));
    }

    @Test
    void newerSystemNodeIsUsed() throws IOException {
        assertEquals("node", manager.getNodePath(tempDir.resolve("cache"), "22.13.0"));
    }

    @Test
    void systemNode20IsReplacedByADownload() throws Exception {
        served.put("/index.json", INDEX.getBytes(StandardCharsets.UTF_8));
        serveRelease("v24.99.0", null, true);
        serveRelease("v22.99.0", null, true);
        Path platformDir = tempDir.resolve("cache");

        assertTrue(Path.of(manager.getNodePath(platformDir, "20.19.2")).startsWith(platformDir));
    }

    @Test
    void downloadThatDoesNotRunIsNotUsed() throws Exception {
        served.put("/index.json", INDEX.getBytes(StandardCharsets.UTF_8));
        serveRelease("v24.99.0", null, false);
        serveRelease("v22.99.0", null, false);
        Path platformDir = tempDir.resolve("cache");

        assertEquals("node", manager.getNodePath(platformDir, "20.19.2"));
        assertEquals(0, countEntries(platformDir));

        // It is not downloaded again
        assertEquals("node", manager.getNodePath(platformDir, "20.19.2"));
        assertEquals(1, requests.stream().filter(path -> path.endsWith(".tar.gz")).count());
    }

    @Test
    void systemNode20IsUsedWhenNoOtherIsAvailable() throws IOException {
        // Nothing is served, as without internet access
        Path platformDir = tempDir.resolve("cache");
        assertEquals("node", manager.getNodePath(platformDir, "20.19.2"));
        assertThrows(IOException.class, () -> manager.getNodePath(platformDir, "20.18.3"));
        assertThrows(IOException.class, () -> manager.getNodePath(platformDir, null));

        Path installed = createNode(platformDir.resolve("v24.20.0"), "v24.20.0", "v24.20.0");
        assertEquals(installed.toString(), manager.getNodePath(platformDir, "20.19.2"));
    }

    @Test
    void cachedInstallThatDoesNotRunIsNotUsed() throws IOException {
        served.put("/index.json", INDEX.getBytes(StandardCharsets.UTF_8));
        Path platformDir = tempDir.resolve("cache");
        // For example a cache copied from another system
        createNode(platformDir.resolve(RELEASE), RELEASE, null);

        assertEquals("node", manager.getNodePath(platformDir, "20.19.2"));
    }

    @Test
    void downloadIsInstalled() throws Exception {
        serveRelease(RELEASE, null, true);
        Path platformDir = tempDir.resolve("cache");

        Path node = manager.install(platformDir, RELEASE);

        Path versionDir = platformDir.resolve(RELEASE);
        assertTrue(node.startsWith(versionDir));
        assertEquals(node, manager.findInstalled(versionDir, RELEASE));
        assertEquals(1, countEntries(platformDir));
    }

    @Test
    void downloadWithWrongChecksumIsNotInstalled() throws Exception {
        serveRelease(RELEASE, "0".repeat(64), true);
        Path platformDir = tempDir.resolve("cache");

        assertThrows(IOException.class, () -> manager.install(platformDir, RELEASE));

        assertEquals(0, countEntries(platformDir));
    }

    @Test
    void finishedInstallIsNotReplaced() throws Exception {
        serveRelease(RELEASE, null, true);
        Path platformDir = tempDir.resolve("cache");
        Path versionDir = platformDir.resolve(RELEASE);
        Path existing = createNode(versionDir, RELEASE, RELEASE);
        Path kept = Files.createFile(versionDir.resolve("kept"));

        assertEquals(existing, manager.install(platformDir, RELEASE));
        assertTrue(Files.exists(kept));
        assertEquals(1, countEntries(platformDir));
    }

    @Test
    void onlyOldDownloadsAreRemoved() throws Exception {
        serveRelease(RELEASE, null, true);
        Path platformDir = tempDir.resolve("cache");
        Path oldDownload = Files.createDirectories(platformDir.resolve(".download-1"));
        Files.setLastModifiedTime(oldDownload, FileTime.from(Instant.now().minus(Duration.ofHours(2))));
        Path newDownload = Files.createDirectories(platformDir.resolve(".download-2"));

        manager.install(platformDir, RELEASE);

        assertFalse(Files.exists(oldDownload));
        assertTrue(Files.exists(newDownload));
    }

    @Test
    void cancelledStartDoesNotDownload() throws Exception {
        serveRelease(RELEASE, null, true);
        Path platformDir = tempDir.resolve("cache");

        Thread.currentThread().interrupt();
        try {
            // Not even a system installed Node.js 20 is returned
            assertThrows(IOException.class, () -> manager.getNodePath(platformDir, "20.19.2"));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        assertFalse(Files.exists(platformDir));
    }

    @Test
    void cancelledVersionCheckDoesNotBlockTheRelease() throws Exception {
        served.put("/index.json", INDEX.getBytes(StandardCharsets.UTF_8));
        Path started = tempDir.resolve("started");
        // A node that hangs until the check is cancelled
        serveRelease(RELEASE, null, "touch '" + started + "'\nexec sleep 60");
        Path platformDir = tempDir.resolve("cache");

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Path> install = executor.submit(() -> manager.install(platformDir, RELEASE));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (!Files.exists(started)) {
                assertFalse(install.isDone(), "The install finished before the version check");
                assertTrue(System.nanoTime() < deadline, "The version check did not start");
                Thread.sleep(50);
            }
            install.cancel(true);
            executor.shutdown();
            assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }

        serveRelease(RELEASE, null, true);
        serveRelease("v22.99.0", null, true);
        assertTrue(Path.of(manager.getNodePath(platformDir, null)).startsWith(platformDir));
    }

    @Test
    void failedDownloadFallsBackToNewestInstall() throws Exception {
        // Nothing is served, as without internet access
        Path platformDir = tempDir.resolve("cache");
        assertThrows(IOException.class, () -> manager.getDownloadedNode(platformDir));

        Path installed = createNode(platformDir.resolve("v24.20.0"), "v24.20.0", "v24.20.0");
        assertEquals(installed, manager.getDownloadedNode(platformDir));
    }

    @Test
    void newerCachedReleaseIsUsedWithoutTheIndex() throws IOException {
        // Nothing is served, as without internet access
        Path platformDir = tempDir.resolve("cache");
        // The releases used when the index is not available
        createNode(platformDir.resolve("v24.21.0"), "v24.21.0", "v24.21.0");
        createNode(platformDir.resolve("v22.24.0"), "v22.24.0", "v22.24.0");
        Path newest = createNode(platformDir.resolve(RELEASE), RELEASE, RELEASE);

        assertEquals(newest, manager.getDownloadedNode(platformDir));
        assertEquals(List.of("/index.json"), requests);
    }

    @Test
    void zipEntryOutsideTheTargetIsRejected() throws IOException {
        Path zip = tempDir.resolve("node.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("../outside.txt"));
            out.write(1);
            out.closeEntry();
        }
        Path target = Files.createDirectories(tempDir.resolve("target"));

        assertThrows(IOException.class, () -> NodeJSRuntimeManager.unzip(zip, target));
        assertFalse(Files.exists(tempDir.resolve("outside.txt")));
    }

    /**
     * Creates a node executable in the layout of the Node.js archives. With a reported version it is a script that
     * prints that version, otherwise an empty file that does not run.
     */
    private Path createNode(Path versionDir, String version, @Nullable String reportedVersion) throws IOException {
        return writeNode(versionDir, version, reportedVersion == null ? null : "echo " + reportedVersion);
    }

    private Path writeNode(Path versionDir, String version, @Nullable String script) throws IOException {
        Path node = versionDir.resolve("node-" + version + "-test").resolve("bin").resolve("node");
        Files.createDirectories(node.getParent());
        Files.writeString(node, script == null ? "" : "#!/bin/sh\n" + script + "\n");
        if (script != null) {
            Files.setPosixFilePermissions(node, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        return node;
    }

    private void serveRelease(String version, @Nullable String checksum, boolean runs) throws Exception {
        serveRelease(version, checksum, runs ? "echo " + version : null);
    }

    /**
     * Serves a Node.js archive and its SHASUMS256.txt, with the given checksum or the right one.
     */
    private void serveRelease(String version, @Nullable String checksum, @Nullable String script) throws Exception {
        Path source = tempDir.resolve("source");
        writeNode(source, version, script);
        Path archive = tempDir.resolve("node.tar.gz");
        Process tar = new ProcessBuilder("tar", "-czf", archive.toString(), "-C", source.toString(),
                "node-" + version + "-test").redirectErrorStream(true).redirectOutput(Redirect.DISCARD).start();
        assertTrue(tar.waitFor(30, TimeUnit.SECONDS));
        assertEquals(0, tar.exitValue());

        byte[] bytes = Files.readAllBytes(archive);
        String fileName = manager.archiveName(version);
        String sha256 = checksum != null ? checksum
                : HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        served.put("/" + version + "/" + fileName, bytes);
        served.put("/" + version + "/SHASUMS256.txt",
                (sha256 + "  " + fileName + "\n").getBytes(StandardCharsets.UTF_8));
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.add(exchange.getRequestURI().getPath());
        byte[] body = served.get(exchange.getRequestURI().getPath());
        if (body == null) {
            exchange.sendResponseHeaders(404, -1);
        } else {
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }
        exchange.close();
    }

    private static long countEntries(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        try (Stream<Path> entries = Files.list(dir)) {
            return entries.count();
        }
    }
}
