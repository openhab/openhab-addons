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
package org.openhab.voice.parakeetstt.internal.util;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openhab.voice.parakeetstt.internal.ParakeetSTTConstants;

/**
 * Unit tests for {@link ModelDownloader}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class ModelDownloaderTest {
    private static final byte[] CONTENT = "model content".getBytes();

    private @TempDir @NonNullByDefault({}) Path tempDir;
    private @NonNullByDefault({}) ModelTestServer server;
    private @NonNullByDefault({}) ModelDownloader downloader;

    @BeforeEach
    void setUp() throws Exception {
        server = new ModelTestServer();
        downloader = server.createDownloader(Duration.ofSeconds(30));
    }

    @AfterEach
    void tearDown() throws Exception {
        server.close();
    }

    private void assertNoFiles() throws IOException {
        try (Stream<Path> files = Files.list(tempDir)) {
            assertEquals(List.of(), files.toList());
        }
    }

    @Test
    void downloadsMissingFileOnlyOnce() throws Exception {
        server.files.put("model.gguf", CONTENT);
        Path modelPath = tempDir.resolve("model.gguf");

        downloader.ensureAvailable(modelPath);
        downloader.ensureAvailable(modelPath);

        assertArrayEquals(CONTENT, Files.readAllBytes(modelPath));
        assertEquals(List.of("model.gguf"), server.requests);
        try (Stream<Path> files = Files.list(tempDir)) {
            assertEquals(List.of(modelPath), files.toList());
        }
    }

    @Test
    void replacesPartialFileOfPreviousRun() throws Exception {
        server.files.put("model.gguf", CONTENT);
        Files.writeString(tempDir.resolve("model.gguf.part"), "much longer content left over by a crash");

        downloader.ensureAvailable(tempDir.resolve("model.gguf"));

        assertArrayEquals(CONTENT, Files.readAllBytes(tempDir.resolve("model.gguf")));
        assertFalse(Files.exists(tempDir.resolve("model.gguf.part")));
    }

    @Test
    void failsForFileMissingInRepository() throws Exception {
        IOException e = assertThrows(IOException.class,
                () -> downloader.ensureAvailable(tempDir.resolve("unknown.gguf")));
        assertEquals("Model 'unknown.gguf' does not exist in " + ParakeetSTTConstants.MODEL_REPOSITORY_URL,
                e.getMessage());
        assertNoFiles();
    }

    @Test
    void failsForFilenameWithSpecialCharacters() throws Exception {
        assertThrows(IOException.class, () -> downloader.ensureAvailable(tempDir.resolve("my model?x=1.gguf")));
        assertNoFiles();
    }

    @Test
    void abortsStalledDownload() throws Exception {
        server.files.put("model.gguf", CONTENT);
        server.stalledFile = "model.gguf";
        ModelDownloader impatient = server.createDownloader(Duration.ofSeconds(1));

        assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> assertThrows(IOException.class, () -> impatient.ensureAvailable(tempDir.resolve("model.gguf"))));
        assertNoFiles();
    }

    @Test
    void interruptCancelsDownload() throws Exception {
        server.files.put("model.gguf", CONTENT);
        server.stalledFile = "model.gguf";
        CompletableFuture<Throwable> result = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try {
                downloader.ensureAvailable(tempDir.resolve("model.gguf"));
                result.complete(new AssertionError("Download was not cancelled"));
            } catch (IOException e) {
                result.complete(e);
            }
        });
        thread.setDaemon(true);
        thread.start();
        assertTrue(server.stalled.await(10, TimeUnit.SECONDS));

        thread.interrupt();

        assertInstanceOf(InterruptedIOException.class, result.get(10, TimeUnit.SECONDS));
        assertNoFiles();
    }
}
