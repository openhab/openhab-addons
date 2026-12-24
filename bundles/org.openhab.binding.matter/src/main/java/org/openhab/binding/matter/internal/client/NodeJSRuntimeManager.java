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

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.lang.ProcessBuilder.Redirect;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.InputStreamResponseListener;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.core.OpenHAB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

/**
 * Manages the Node.js runtime for the Matter binding
 *
 * This class provides methods for checking the system installed version of Node.js,
 * downloading and extracting the latest version of Node.js, and finding the Node.js
 * executable.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class NodeJSRuntimeManager {
    private final Logger logger = LoggerFactory.getLogger(NodeJSRuntimeManager.class);

    private static final String NODE_BASE_VERSION = "v24";
    private static final String NODE_DEFAULT_VERSION = "v24.21.0";
    // Node.js 24 has no 32-bit ARM builds
    private static final String NODE_ARMV7L_BASE_VERSION = "v22";
    private static final String NODE_ARMV7L_DEFAULT_VERSION = "v22.24.0";
    // The engines field of matter.js: >=20.19.0 <21.0.0 || >=22.13.0
    private static final String NODE_20_MIN_VERSION = "20.19.0";
    private static final String NODE_21_VERSION = "21.0.0";
    private static final String NODE_MIN_VERSION = "22.13.0";

    private static final String BASE_URL = "https://nodejs.org/dist/";
    private static final int REQUEST_TIMEOUT_SECONDS = 30;
    // A download that receives no data for this long is cancelled
    private static final int DOWNLOAD_IDLE_TIMEOUT_SECONDS = 60;
    private static final int VERSION_TIMEOUT_SECONDS = 30;
    private static final int EXTRACT_TIMEOUT_MINUTES = 10;
    private static final String CACHE_DIR = Paths
            .get(OpenHAB.getUserDataFolder(), "cache", "org.openhab.binding.matter", "node_cache").toString();
    private static final String TEMP_DIR_PREFIX = ".download-";
    private static final Duration TEMP_DIR_MAX_AGE = Duration.ofHours(1);
    private static final int MOVE_ATTEMPTS = 10;
    private static final int MAX_TAR_OUTPUT = 500;
    private static final Pattern VERSION_PATTERN = Pattern.compile("v(\\d{1,9})\\.(\\d{1,9})\\.(\\d{1,9})(-.*)?");

    private String platform = "";
    private String arch = "";
    private String nodeExecutable = "";
    private String baseVersion = NODE_BASE_VERSION;
    private String defaultVersion = NODE_DEFAULT_VERSION;
    private org.eclipse.jetty.client.HttpClient client;
    private final String baseUrl;
    // A downloaded version that does not run here. It is not downloaded again until the binding restarts.
    private volatile @Nullable String unusableVersion;

    public NodeJSRuntimeManager(HttpClient client) {
        this(client, BASE_URL);
    }

    NodeJSRuntimeManager(HttpClient client, String baseUrl) {
        this.client = client;
        this.baseUrl = baseUrl;
        detectPlatformAndArch();
    }

    public synchronized String getNodePath() throws IOException {
        String systemVersion = null;
        try {
            systemVersion = readVersion(nodeExecutable);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException e) {
            logger.debug("Not using the system installed Node.js: {}", e.getMessage());
        }
        return getNodePath(Paths.get(CACHE_DIR, platform + "-" + arch), systemVersion);
    }

    /**
     * Node.js 20 has reached end of life. A system installed Node.js 20 is only used when no other is available.
     */
    String getNodePath(Path platformDir, @Nullable String systemVersion) throws IOException {
        if (systemVersion != null && compareVersions(systemVersion, NODE_MIN_VERSION) >= 0) {
            logger.debug("Using system installed Node.js {}", systemVersion);
            return nodeExecutable;
        }
        Path nodePath;
        try {
            nodePath = getDownloadedNode(platformDir);
        } catch (IOException e) {
            // A cancelled start is interrupted
            if (!Thread.currentThread().isInterrupted() && systemVersion != null && isSupportedVersion(systemVersion)) {
                logger.debug("Using system installed Node.js {}, no other is available: {}", systemVersion,
                        e.getMessage());
                return nodeExecutable;
            }
            throw e;
        }
        logger.debug("Using Node.js {}", nodePath);
        return nodePath.toString();
    }

    /**
     * Returns the latest release, downloading it if needed, or else the newest install that runs.
     */
    Path getDownloadedNode(Path platformDir) throws IOException {
        String version = getLatestVersion();
        if (version == null) {
            // A newer release than the default may already be cached
            Path installed = findNewestInstalled(platformDir);
            if (installed != null) {
                return installed;
            }
            version = defaultVersion;
        }
        Path nodePath = findInstalled(platformDir.resolve(version), version);
        if (nodePath != null) {
            return nodePath;
        }
        try {
            if (version.equals(unusableVersion)) {
                throw new IOException("Node.js " + version + " does not run on this system");
            }
            return install(platformDir, version);
        } catch (IOException e) {
            if (Thread.currentThread().isInterrupted()) {
                throw e;
            }
            // For example without internet access
            Path installed;
            try {
                installed = findNewestInstalled(platformDir);
            } catch (IOException fallbackError) {
                e.addSuppressed(fallbackError);
                throw e;
            }
            if (installed == null) {
                throw e;
            }
            logger.debug("Could not install Node.js {}, using {}: {}", version, installed, e.getMessage());
            return installed;
        }
    }

    /**
     * Same range as the engines field of matter.js
     */
    static boolean isSupportedVersion(String version) {
        return (compareVersions(version, NODE_20_MIN_VERSION) >= 0 && compareVersions(version, NODE_21_VERSION) < 0)
                || compareVersions(version, NODE_MIN_VERSION) >= 0;
    }

    /**
     * Returns major.minor.patch from a version such as "v24.21.0" or "v25.0.0-rc.1", or null if it is not one.
     */
    static @Nullable String parseVersion(@Nullable String version) {
        if (version == null) {
            return null;
        }
        Matcher matcher = VERSION_PATTERN.matcher(version.trim());
        return matcher.matches() ? matcher.group(1) + "." + matcher.group(2) + "." + matcher.group(3) : null;
    }

    private void detectPlatformAndArch() {
        String os = Optional.ofNullable(System.getProperty("os.name")).orElseGet(() -> "unknown")
                .toLowerCase(Locale.ROOT);
        String arch = Optional.ofNullable(System.getProperty("os.arch")).orElseGet(() -> "unknown")
                .toLowerCase(Locale.ROOT);

        if (os.contains("win")) {
            platform = "win";
            nodeExecutable = "node.exe";
        } else if (os.contains("mac")) {
            platform = "darwin";
            nodeExecutable = "node";
        } else if (os.contains("nux")) {
            platform = "linux";
            nodeExecutable = "node";
        } else {
            throw new UnsupportedOperationException("Unsupported operating system");
        }

        if (arch.contains("amd64") || arch.contains("x86_64")) {
            this.arch = "x64";
        } else if (arch.contains("aarch64") || arch.contains("arm64")) {
            this.arch = "arm64";
        } else if (arch.contains("arm")) {
            this.arch = "armv7l";
            baseVersion = NODE_ARMV7L_BASE_VERSION;
            defaultVersion = NODE_ARMV7L_DEFAULT_VERSION;
        } else {
            throw new UnsupportedOperationException("Unsupported architecture");
        }
    }

    /**
     * Returns the latest release from the Node.js index, or null if the index is not available.
     */
    private @Nullable String getLatestVersion() throws IOException {
        try {
            ContentResponse response = client.newRequest(baseUrl + "index.json").method(HttpMethod.GET)
                    .timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS).send();
            String json = response.getContentAsString();
            Gson gson = new Gson();
            Type listType = new TypeToken<List<NodeVersion>>() {
            }.getType();
            List<NodeVersion> versions = gson.fromJson(json, listType);
            if (versions != null) {
                NodeVersion latest = versions.stream().filter(v -> v.version.startsWith(baseVersion + "."))
                        .max((a, b) -> compareVersions(a.version, b.version)).orElse(null);
                if (latest != null) {
                    return latest.version;
                }
            }
            logger.debug("Could not find the latest Node.js {} release in the index", baseVersion);
        } catch (InterruptedException e) {
            // The start was cancelled. Stop here instead of downloading.
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while fetching the latest Node.js version", e);
        } catch (Exception e) {
            logger.debug("Could not fetch the latest Node.js version", e);
        }
        return null;
    }

    /**
     * Returns the Node.js executable of an install, or null if it does not run here or does not answer in time.
     * The cache may have been copied from another system or be on a disk that does not allow running programs.
     */
    @Nullable
    Path findInstalled(Path versionDir, String version) throws IOException {
        Path nodePath = findExecutable(versionDir, version, nodeExecutable);
        try {
            return reportsVersion(nodePath, version) ? nodePath : null;
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException e) {
            logger.debug("Skipping cached Node.js {}: {}", version, e.getMessage());
            return null;
        }
    }

    /**
     * Returns the Node.js executable of the newest install that runs and that matter.js supports, or null.
     */
    @Nullable
    Path findNewestInstalled(Path platformDir) throws IOException {
        if (!Files.isDirectory(platformDir)) {
            return null;
        }
        List<String> versions;
        try (Stream<Path> dirs = Files.list(platformDir)) {
            // Only release folders such as v24.21.0, not v24.21.0-old
            versions = dirs.map(dir -> String.valueOf(dir.getFileName())).filter(name -> {
                String version = parseVersion(name);
                return version != null && name.equals("v" + version) && isSupportedVersion(version);
            }).sorted((a, b) -> compareVersions(b, a)).toList();
        } catch (UncheckedIOException e) {
            throw Objects.requireNonNull(e.getCause());
        }
        for (String version : versions) {
            Path nodePath = findInstalled(platformDir.resolve(version), version);
            if (nodePath != null) {
                return nodePath;
            }
        }
        return null;
    }

    private static @Nullable Path findExecutable(Path versionDir, String version, String nodeExecutable)
            throws IOException {
        if (!Files.isDirectory(versionDir)) {
            return null;
        }

        try (DirectoryStream<Path> stream = Files.newDirectoryStream(versionDir)) {
            for (Path path : stream) {
                if (Files.isDirectory(path) && path.getFileName().toString().startsWith("node-" + version)) {
                    Path execPath = path.resolve("bin").resolve(nodeExecutable);
                    if (Files.exists(execPath)) {
                        return execPath;
                    }

                    // windows does not have a 'bin' directory
                    execPath = path.resolve(nodeExecutable);
                    if (Files.exists(execPath)) {
                        return execPath;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Downloads and extracts into a temporary folder that is moved into place once complete.
     * A download that is cut off or fails its checksum never ends up in the version folder.
     */
    Path install(Path platformDir, String version) throws IOException {
        String fileName = archiveName(version);
        Path versionDir = platformDir.resolve(version);
        Files.createDirectories(platformDir);
        deleteTempDirs(platformDir);
        Path tempDir = Files.createTempDirectory(platformDir, TEMP_DIR_PREFIX);
        try {
            Path archive = tempDir.resolve(fileName);
            download(baseUrl + version + "/" + fileName, archive, getChecksum(version, fileName));

            logger.debug("Extracting Node.js");
            if ("win".equals(platform)) {
                unzip(archive, tempDir);
            } else {
                untar(archive, tempDir, version);
            }
            Files.delete(archive);
            // For example a glibc build on Alpine, or a userdata folder that does not allow running programs
            if (!reportsVersion(findExecutable(tempDir, version, nodeExecutable), version)) {
                unusableVersion = version;
                throw new IOException("Node.js " + version + " does not run on this system");
            }

            if (Files.exists(versionDir)) {
                // Another start of the binding may have finished the same install meanwhile
                Path installed = findInstalled(versionDir, version);
                if (installed != null) {
                    return installed;
                }
                logger.debug("Replacing Node.js install that does not run in {}", versionDir);
                deleteRecursively(versionDir);
            }
            moveIntoPlace(tempDir, versionDir);
        } finally {
            if (Files.exists(tempDir)) {
                try {
                    deleteRecursively(tempDir);
                } catch (IOException e) {
                    logger.debug("Failed to remove {}", tempDir, e);
                }
            }
        }

        Path nodePath = findExecutable(versionDir, version, nodeExecutable);
        if (nodePath == null) {
            throw new IOException("Unable to locate Node.js executable after download and extraction");
        }
        return nodePath;
    }

    /**
     * On Windows a virus scanner can hold the new files open for a moment, which blocks renaming their folder.
     */
    private void moveIntoPlace(Path source, Path target) throws IOException {
        for (int attempt = 1;; attempt++) {
            try {
                Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
                return;
            } catch (FileSystemException e) {
                if (!"win".equals(platform) || attempt >= MOVE_ATTEMPTS) {
                    throw e;
                }
                logger.debug("Could not move {} to {}, trying again: {}", source, target, e.getMessage());
            }
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while moving " + source, e);
            }
        }
    }

    String archiveName(String version) {
        return "node-" + version + "-" + platform + "-" + arch + ("win".equals(platform) ? ".zip" : ".tar.gz");
    }

    /**
     * Removes downloads left behind when openHAB stopped in the middle of an install.
     * Newer ones may still be in use by another start of the binding.
     */
    private void deleteTempDirs(Path platformDir) {
        Instant cutoff = Instant.now().minus(TEMP_DIR_MAX_AGE);
        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(platformDir, TEMP_DIR_PREFIX + "*")) {
            for (Path dir : dirs) {
                if (Files.getLastModifiedTime(dir).toInstant().isBefore(cutoff)) {
                    deleteRecursively(dir);
                }
            }
        } catch (IOException e) {
            logger.debug("Failed to remove old Node.js downloads in {}", platformDir, e);
        }
    }

    private void download(String url, Path target, String expectedChecksum) throws IOException {
        logger.info("Downloading Node.js from: {}", url);
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        Request request = client.newRequest(url).method(HttpMethod.GET).idleTimeout(DOWNLOAD_IDLE_TIMEOUT_SECONDS,
                TimeUnit.SECONDS);
        InputStreamResponseListener listener = new InputStreamResponseListener();
        request.send(listener);
        try {
            Response response = listener.get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            // Closing the stream also releases the connection of a failed response
            try (InputStream responseContent = new DigestInputStream(listener.getInputStream(), digest)) {
                if (response.getStatus() != HttpStatus.OK_200) {
                    throw new IOException("Failed to download Node.js: HTTP " + response.getStatus());
                }
                Files.copy(responseContent, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (InterruptedIOException e) {
            // Jetty reports an interrupt while reading this way and clears the interrupt flag
            Thread.currentThread().interrupt();
            throw e;
        } catch (InterruptedException e) {
            request.abort(e);
            Thread.currentThread().interrupt();
            throw new IOException("Download interrupted", e);
        } catch (TimeoutException | ExecutionException e) {
            request.abort(e);
            throw new IOException("Failed to download Node.js", e);
        }

        if (!HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(expectedChecksum)) {
            throw new IOException("Checksum mismatch for " + url);
        }
    }

    private String getChecksum(String version, String fileName) throws IOException {
        String url = baseUrl + version + "/SHASUMS256.txt";
        try {
            ContentResponse response = client.newRequest(url).method(HttpMethod.GET)
                    .timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS).send();
            if (response.getStatus() != HttpStatus.OK_200) {
                throw new IOException("Failed to download " + url + ": HTTP " + response.getStatus());
            }
            String checksum = findChecksum(response.getContentAsString(), fileName);
            if (checksum == null) {
                throw new IOException("No checksum for " + fileName + " in " + url);
            }
            return checksum;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Download interrupted", e);
        } catch (TimeoutException | ExecutionException e) {
            throw new IOException("Failed to download " + url, e);
        }
    }

    /**
     * SHASUMS256.txt has one "checksum file name" line per file.
     */
    static @Nullable String findChecksum(String checksums, String fileName) {
        return checksums.lines().map(line -> line.trim().split("\\s+"))
                .filter(parts -> parts.length == 2 && parts[1].equals(fileName)).map(parts -> parts[0]).findFirst()
                .orElse(null);
    }

    static void unzip(Path zipFile, Path destDir) throws IOException {
        Path root = destDir.normalize();
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile.toFile()))) {
            ZipEntry zipEntry;
            while ((zipEntry = zis.getNextEntry()) != null) {
                Path newPath = root.resolve(zipEntry.getName()).normalize();
                if (!newPath.startsWith(root)) {
                    throw new IOException("Zip entry outside of the target folder: " + zipEntry.getName());
                }
                if (zipEntry.isDirectory()) {
                    Files.createDirectories(newPath);
                } else {
                    Files.createDirectories(newPath.getParent());
                    Files.copy(zis, newPath, StandardCopyOption.REPLACE_EXISTING);
                }
                zis.closeEntry();
            }
        }
    }

    private void untar(Path tarFile, Path destDir, String version) throws IOException {
        // Reading tar's output directly would block until tar exits, even when the start is cancelled
        Path log = tarFile.resolveSibling(tarFile.getFileName() + ".log");
        Process process = new ProcessBuilder("tar", "-xzf", tarFile.toString(), "-C", destDir.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            if (!process.waitFor(EXTRACT_TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                throw new IOException(
                        "Extracting Node.js did not finish within " + EXTRACT_TIMEOUT_MINUTES + " minutes");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while extracting Node.js");
        } finally {
            process.destroyForcibly();
        }
        String output;
        // tar can print a line for each of the thousands of files
        try (InputStream in = Files.newInputStream(log)) {
            output = new String(in.readNBytes(MAX_TAR_OUTPUT), StandardCharsets.UTF_8).trim();
        }
        Files.delete(log);
        int exitCode = process.exitValue();
        if (exitCode != 0) {
            // tar also fails when it cannot create the npm symlinks or set file owners. Node.js may still be fine.
            if (!reportsVersion(findExecutable(destDir, version, nodeExecutable), version)) {
                throw new IOException("Extracting Node.js failed with exit code " + exitCode + ": " + output);
            }
            logger.debug("tar exited with code {}, but Node.js {} runs: {}", exitCode, version, output);
        }
    }

    private static void deleteRecursively(Path dir) throws IOException {
        try (Stream<Path> paths = Files.walk(dir)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        } catch (UncheckedIOException e) {
            throw Objects.requireNonNull(e.getCause());
        }
    }

    private boolean reportsVersion(@Nullable Path nodePath, String version) throws IOException {
        String reported = nodePath == null ? null : readVersion(nodePath.toString());
        return reported != null && ("v" + reported).equals(version);
    }

    /**
     * Returns major.minor.patch, or null if the executable does not run.
     * Throws if it does not exit in time or the start is cancelled. It may still run when tried again.
     */
    private @Nullable String readVersion(String executable) throws IOException {
        Process process;
        try {
            process = new ProcessBuilder(executable, "--version").redirectError(Redirect.DISCARD).start();
        } catch (IOException e) {
            return null;
        }
        try {
            if (!process.waitFor(VERSION_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IOException(
                        executable + " --version did not exit within " + VERSION_TIMEOUT_SECONDS + " seconds");
            }
            try (BufferedReader reader = process.inputReader(StandardCharsets.UTF_8)) {
                String versionLine = reader.readLine();
                String version = parseVersion(versionLine);
                if (version == null) {
                    logger.debug("unexpected node output {}", versionLine);
                }
                return version;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while checking the Node.js version");
        } finally {
            process.destroyForcibly();
        }
    }

    static int compareVersions(String version1, String version2) {
        if (version1.indexOf("v") == 0) {
            version1 = version1.substring(1);
        }
        if (version2.indexOf("v") == 0) {
            version2 = version2.substring(1);
        }
        String[] parts1 = version1.split("\\.");
        String[] parts2 = version2.split("\\.");

        int length = Math.max(parts1.length, parts2.length);
        for (int i = 0; i < length; i++) {
            int v1 = i < parts1.length ? Integer.parseInt(parts1[i]) : 0;
            int v2 = i < parts2.length ? Integer.parseInt(parts2[i]) : 0;

            if (v1 != v2) {
                return Integer.compare(v1, v2);
            }
        }
        return 0;
    }

    static class NodeVersion {
        public String version = "";

        @Override
        public String toString() {
            return version;
        }
    }
}
