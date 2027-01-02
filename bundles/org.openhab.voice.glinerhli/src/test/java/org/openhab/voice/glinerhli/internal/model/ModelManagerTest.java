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
package org.openhab.voice.glinerhli.internal.model;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openhab.voice.glinerhli.internal.GlinerHliConfiguration;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Tests for {@link ModelManager} downloads against a local HTTP server.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class ModelManagerTest {

    private static final String GLINER_CONFIG = """
            {"special_tokens": {}, "onnx_files": {"fp32": {"encoder": "onnx/encoder.onnx",
            "boundary": "onnx/boundary.onnx", "classifier": "onnx/classifier.onnx"}}}""";
    private static final Duration IDLE_TIMEOUT = Duration.ofSeconds(1);

    private final Map<String, String> files = new ConcurrentHashMap<>();
    /** Requests received by the server as "METHOD path". */
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final CountDownLatch releaseStalledResponses = new CountDownLatch(1);
    private @NonNullByDefault({}) HttpServer server;
    private @NonNullByDefault({}) ExecutorService serverExecutor;
    private @NonNullByDefault({}) HttpClient httpClient;
    private @NonNullByDefault({}) ModelManager modelManager;
    private @TempDir @NonNullByDefault({}) Path modelDir;

    @BeforeEach
    void setUp() throws Exception {
        files.put("/test/gliner/resolve/gliner-revision/gliner2_config.json", GLINER_CONFIG);
        for (String file : new String[] { "config.json", "tokenizer.json", "tokenizer_config.json", "onnx/encoder.onnx",
                "onnx/boundary.onnx", "onnx/classifier.onnx" }) {
            files.putIfAbsent("/test/gliner/resolve/gliner-revision/" + file, "gliner " + file);
        }
        for (String file : new String[] { "config.json", "tokenizer.json", "tokenizer_config.json",
                "onnx/model.onnx" }) {
            files.put("/test/embedding/resolve/embedding-revision/" + file, "embedding " + file);
        }

        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        serverExecutor = Executors.newCachedThreadPool();
        server.setExecutor(serverExecutor);
        server.createContext("/", this::handle);
        server.start();

        httpClient = new HttpClient();
        httpClient.start();
        modelManager = new ModelManager(httpClient, "http://127.0.0.1:" + server.getAddress().getPort() + "/",
                IDLE_TIMEOUT);
    }

    @AfterEach
    void tearDown() throws Exception {
        releaseStalledResponses.countDown();
        httpClient.stop();
        server.stop(0);
        serverExecutor.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        requests.add(exchange.getRequestMethod() + " " + path);
        String body = files.get(path);
        if (body != null && body.startsWith("HTTP ")) {
            exchange.sendResponseHeaders(Integer.parseInt(body.substring(5)), -1);
            exchange.close();
            return;
        }
        if (body == null || "HEAD".equals(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(body == null ? 404 : 200, -1);
            exchange.close();
            return;
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        boolean stall = body.startsWith("STALL");
        exchange.sendResponseHeaders(200, stall ? bytes.length + 1000 : bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
            out.flush();
            if (stall) {
                // Keep the connection open without sending the announced remainder
                releaseStalledResponses.await(30, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private GlinerHliConfiguration config(boolean autoDownload) {
        GlinerHliConfiguration config = new GlinerHliConfiguration();
        config.modelBasePath = modelDir.toString();
        config.glinerRepoId = "test/gliner";
        config.glinerRepoRevision = "gliner-revision";
        config.embeddingRepoId = "test/embedding";
        config.embeddingRepoRevision = "embedding-revision";
        config.embeddingModelRelPath = "onnx/model.onnx";
        config.glinerVariant = "fp32";
        config.autoDownloadModels = autoDownload;
        return config;
    }

    private long countTempFiles() throws IOException {
        try (Stream<Path> paths = Files.walk(modelDir)) {
            return paths.filter(path -> path.getFileName().toString().endsWith(".tmp")).count();
        }
    }

    @Test
    void downloadsAllModelFiles() throws Exception {
        ModelManager.ModelPaths paths = modelManager.ensureModelsAvailable(config(true));

        assertEquals("gliner onnx/encoder.onnx",
                Files.readString(paths.glinerDir().resolve("onnx/encoder.onnx"), StandardCharsets.UTF_8));
        assertEquals("embedding onnx/model.onnx", Files.readString(paths.embeddingModelFile(), StandardCharsets.UTF_8));
        assertEquals(0, countTempFiles());
    }

    @Test
    void abortsStalledDownloadAfterIdleTimeout() throws Exception {
        files.put("/test/gliner/resolve/gliner-revision/onnx/encoder.onnx", "STALL partial content");

        IOException e = assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> assertThrows(IOException.class, () -> modelManager.ensureModelsAvailable(config(true))));
        assertInstanceOf(TimeoutException.class, e.getCause(), String.valueOf(e));
        assertFalse(Files.exists(modelDir.resolve("gliner/test--gliner/onnx/encoder.onnx")));
        assertEquals(0, countTempFiles());
    }

    @Test
    void reusesFilesAlreadyPresent() throws Exception {
        ModelManager.ModelPaths first = modelManager.ensureModelsAvailable(config(true));
        requests.clear();

        // Without auto-download, the files already present suffice and the server is not contacted
        assertEquals(first, modelManager.ensureModelsAvailable(config(false)));
        assertEquals(List.of(), requests);

        // With auto-download, only the optional external data shard is probed again
        assertEquals(first, modelManager.ensureModelsAvailable(config(true)));
        assertEquals(List.of("HEAD /test/embedding/resolve/embedding-revision/onnx/model.onnx_data"), requests);
    }

    @Test
    void downloadsExternalDataDeclaredInModelConfig() throws Exception {
        files.put("/test/embedding/resolve/embedding-revision/config.json",
                "{\"transformers.js_config\": {\"use_external_data_format\": {\"model.onnx\": true}}}");
        files.put("/test/embedding/resolve/embedding-revision/onnx/model.onnx_data", "embedding data");

        ModelManager.ModelPaths paths = modelManager.ensureModelsAvailable(config(true));

        assertEquals("embedding data", Files.readString(paths.embeddingDir().resolve("onnx/model.onnx_data")));
        assertFalse(requests.stream().anyMatch(request -> request.startsWith("HEAD")), requests.toString());
    }

    @Test
    void downloadsExternalDataFoundByProbe() throws Exception {
        files.put("/test/embedding/resolve/embedding-revision/onnx/model.onnx_data", "embedding data");

        ModelManager.ModelPaths paths = modelManager.ensureModelsAvailable(config(true));

        assertEquals("embedding data", Files.readString(paths.embeddingDir().resolve("onnx/model.onnx_data")));
        assertTrue(requests.contains("HEAD /test/embedding/resolve/embedding-revision/onnx/model.onnx_data"),
                requests.toString());
    }

    @Test
    void retriesAProbeWithoutAnswerUntilTheModelIsDownloaded() throws Exception {
        String externalData = "/test/embedding/resolve/embedding-revision/onnx/model.onnx_data";
        // Neither found nor missing, e.g. while requests are rate limited
        files.put(externalData, "HTTP 429");

        IOException e = assertThrows(IOException.class, () -> modelManager.ensureModelsAvailable(config(true)));
        assertTrue(String.valueOf(e.getMessage()).contains("onnx/model.onnx_data"), e.getMessage());
        // Not downloaded yet, so that the next attempt probes again
        assertFalse(Files.exists(modelDir.resolve("embedding/test--embedding/onnx/model.onnx")));

        files.put(externalData, "embedding data");
        ModelManager.ModelPaths paths = modelManager.ensureModelsAvailable(config(true));
        assertEquals("embedding data", Files.readString(paths.embeddingDir().resolve("onnx/model.onnx_data")));
        assertTrue(Files.exists(paths.embeddingModelFile()));
    }

    @Test
    void usesFilesAlreadyPresentWithoutNetwork() throws Exception {
        ModelManager.ModelPaths paths = modelManager.ensureModelsAvailable(config(true));

        server.stop(0);
        assertEquals(paths, modelManager.ensureModelsAvailable(config(true)));
    }

    @Test
    void downloadsFilesWithSpecialCharactersInTheirPath() throws Exception {
        files.put("/test/embedding/resolve/embedding-revision/onnx/model q4 #1 ü%20.onnx", "embedding q4");
        GlinerHliConfiguration config = config(true);
        config.embeddingModelRelPath = "onnx/model q4 #1 ü%20.onnx";

        ModelManager.ModelPaths paths = modelManager.ensureModelsAvailable(config);

        assertEquals("embedding q4", Files.readString(paths.embeddingModelFile()));
        assertEquals(paths.embeddingDir().resolve("onnx/model q4 #1 ü%20.onnx"), paths.embeddingModelFile());
    }

    @Test
    void keepsFilesOfRepositoriesApart() throws Exception {
        ModelManager.ModelPaths first = modelManager.ensureModelsAvailable(config(true));
        files.put("/test/other/resolve/gliner-revision/gliner2_config.json", GLINER_CONFIG);
        for (String file : new String[] { "config.json", "tokenizer.json", "tokenizer_config.json", "onnx/encoder.onnx",
                "onnx/boundary.onnx", "onnx/classifier.onnx" }) {
            files.put("/test/other/resolve/gliner-revision/" + file, "other " + file);
        }
        GlinerHliConfiguration otherConfig = config(true);
        otherConfig.glinerRepoId = "test/other";

        ModelManager.ModelPaths second = modelManager.ensureModelsAvailable(otherConfig);

        // Files of the previous repository must not be reused, e.g. a tokenizer of another model
        assertNotEquals(first.glinerDir(), second.glinerDir());
        assertEquals("other tokenizer.json",
                Files.readString(second.glinerDir().resolve("tokenizer.json"), StandardCharsets.UTF_8));
        assertEquals(first.embeddingDir(), second.embeddingDir());
    }

    @Test
    void usesMainBranchForBlankRevision() throws Exception {
        for (Map.Entry<String, String> file : Map.copyOf(files).entrySet()) {
            files.remove(file.getKey());
            files.put(file.getKey().replaceFirst("/resolve/[^/]+/", "/resolve/main/"), file.getValue());
        }
        GlinerHliConfiguration config = config(true);
        config.glinerRepoRevision = "";
        config.embeddingRepoRevision = " ";

        ModelManager.ModelPaths paths = modelManager.ensureModelsAvailable(config);

        assertEquals("gliner tokenizer.json", Files.readString(paths.glinerDir().resolve("tokenizer.json")));
        assertEquals("embedding onnx/model.onnx", Files.readString(paths.embeddingModelFile()));
    }

    @Test
    void replacesFilesWhenRevisionChanges() throws Exception {
        ModelManager.ModelPaths first = modelManager.ensureModelsAvailable(config(true));
        Path unusedFile = Files.writeString(first.glinerDir().resolve("onnx/unused.onnx"), "old variant");
        for (Map.Entry<String, String> file : Map.copyOf(files).entrySet()) {
            files.put(file.getKey().replace("/gliner-revision/", "/new-revision/"),
                    file.getValue().replace("gliner ", "new "));
        }
        GlinerHliConfiguration config = config(true);
        config.glinerRepoRevision = "new-revision";
        requests.clear();

        assertEquals(first, modelManager.ensureModelsAvailable(config));

        assertEquals("new tokenizer.json", Files.readString(first.glinerDir().resolve("tokenizer.json")));
        assertEquals("new onnx/encoder.onnx", Files.readString(first.glinerDir().resolve("onnx/encoder.onnx")));
        assertFalse(Files.exists(unusedFile));
        // The other repository keeps its files
        assertFalse(requests.stream().anyMatch(request -> request.startsWith("GET /test/embedding/")),
                requests.toString());

        // The new files are kept from then on, also by a new instance after a restart
        requests.clear();
        new ModelManager(httpClient, "http://127.0.0.1:" + server.getAddress().getPort() + "/", IDLE_TIMEOUT)
                .ensureModelsAvailable(config);
        assertFalse(requests.stream().anyMatch(request -> request.startsWith("GET")), requests.toString());
    }

    @Test
    void keepsFilesOfOtherRevisionWithoutAutoDownload() throws Exception {
        ModelManager.ModelPaths first = modelManager.ensureModelsAvailable(config(true));
        GlinerHliConfiguration config = config(false);
        config.glinerRepoRevision = "new-revision";
        config.embeddingRepoRevision = "new-revision";
        requests.clear();

        assertEquals(first, modelManager.ensureModelsAvailable(config));

        assertEquals("gliner tokenizer.json", Files.readString(first.glinerDir().resolve("tokenizer.json")));
        assertEquals(List.of(), requests);
    }

    @Test
    void keepsFilesWithoutRecordedRevision() throws Exception {
        ModelManager.ModelPaths paths = modelManager.ensureModelsAvailable(config(true));
        Files.delete(paths.glinerDir().resolve(ModelManager.REVISION_FILE));
        requests.clear();

        modelManager.ensureModelsAvailable(config(true));

        assertFalse(requests.stream().anyMatch(request -> request.startsWith("GET")), requests.toString());
        assertEquals("gliner-revision", Files.readString(paths.glinerDir().resolve(ModelManager.REVISION_FILE)));
    }

    @Test
    void keepsFilesForInvalidRevision() throws Exception {
        ModelManager.ModelPaths paths = modelManager.ensureModelsAvailable(config(true));
        GlinerHliConfiguration config = config(true);
        config.glinerRepoRevision = "not valid";

        assertThrows(IOException.class, () -> modelManager.ensureModelsAvailable(config));
        assertTrue(Files.exists(paths.glinerDir().resolve("tokenizer.json")));
    }

    @Test
    void failsOnHttpError() {
        files.remove("/test/gliner/resolve/gliner-revision/tokenizer.json");

        IOException e = assertThrows(IOException.class, () -> modelManager.ensureModelsAvailable(config(true)));
        assertTrue(String.valueOf(e.getMessage()).contains("HTTP 404"), e.getMessage());
    }

    @Test
    void failsForMissingFilesWithoutAutoDownload() {
        IOException e = assertThrows(IOException.class, () -> modelManager.ensureModelsAvailable(config(false)));
        assertTrue(String.valueOf(e.getMessage()).contains("autoDownloadModels is disabled"), e.getMessage());
    }

    @Test
    void readsExternalDataFromModelConfig() throws IOException {
        Path configJson = Files.writeString(modelDir.resolve("config.json"), """
                {"transformers.js_config": {"use_external_data_format":
                {"model.onnx": true, "onnx/model_q4.onnx": 1, "model_fp16.onnx": false}}}""");

        assertTrue(ModelManager.declaresExternalData(configJson, "onnx/model.onnx"));
        assertTrue(ModelManager.declaresExternalData(configJson, "onnx/model_q4.onnx"));
        assertFalse(ModelManager.declaresExternalData(configJson, "onnx/model_fp16.onnx"));
        assertFalse(ModelManager.declaresExternalData(configJson, "onnx/other.onnx"));
        assertFalse(ModelManager.declaresExternalData(Files.writeString(modelDir.resolve("broken.json"), "{"),
                "onnx/model.onnx"));
    }

    @Test
    void declaresNoExternalDataForMissingOrUnexpectedConfig() throws IOException {
        assertFalse(ModelManager.declaresExternalData(modelDir.resolve("missing.json"), "onnx/model.onnx"));
        for (String json : new String[] { "", "{}", "{\"transformers.js_config\": {}}",
                "{\"transformers.js_config\": \"invalid\"}",
                "{\"transformers.js_config\": {\"use_external_data_format\": {\"model.onnx\": \"yes\"}}}" }) {
            Path configJson = Files.writeString(modelDir.resolve("config.json"), json);
            assertFalse(ModelManager.declaresExternalData(configJson, "onnx/model.onnx"), json);
        }
    }
}
