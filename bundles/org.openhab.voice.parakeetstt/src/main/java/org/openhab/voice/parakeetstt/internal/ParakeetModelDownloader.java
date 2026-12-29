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
package org.openhab.voice.parakeetstt.internal;

import static org.openhab.voice.parakeetstt.internal.ParakeetSTTConstants.MODEL_REPOSITORY_URL;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.InputStreamResponseListener;
import org.eclipse.jetty.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link ParakeetModelDownloader} downloads missing GGUF model files from the parakeet.cpp model repository on
 * Hugging Face.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class ParakeetModelDownloader {
    private final Logger logger = LoggerFactory.getLogger(ParakeetModelDownloader.class);
    private final HttpClient httpClient;
    private final String baseUrl;
    private final Duration idleTimeout;

    ParakeetModelDownloader(HttpClient httpClient) {
        this(httpClient, MODEL_REPOSITORY_URL + "/resolve/main/", Duration.ofSeconds(60));
    }

    // Constructor for unit tests
    ParakeetModelDownloader(HttpClient httpClient, String baseUrl, Duration idleTimeout) {
        this.httpClient = httpClient;
        this.baseUrl = baseUrl;
        this.idleTimeout = idleTimeout;
    }

    /**
     * Downloads a model file unless it already exists.
     *
     * <p>
     * Synchronized, as a canceled download may still be cleaning up when the next one starts.
     *
     * @param modelPath path of the model file
     * @throws IOException if the download fails or is interrupted
     * @throws InterruptedException if interrupted while waiting for the response
     */
    synchronized void ensureAvailable(Path modelPath) throws IOException, InterruptedException {
        if (Files.isRegularFile(modelPath)) {
            return;
        }
        String filename = modelPath.getFileName().toString();
        String url = baseUrl + URLEncoder.encode(filename, StandardCharsets.UTF_8);
        // Download to a partial file first, so that the model file only ever exists completely
        Path partialPath = modelPath.resolveSibling(filename + ".part");

        logger.info("Downloading Parakeet model {}", url);
        InputStreamResponseListener listener = new InputStreamResponseListener();
        // Closing the stream aborts an incomplete download
        try (InputStream in = listener.getInputStream()) {
            // Unlike a total timeout, the idle timeout does not limit large downloads
            httpClient.newRequest(url).followRedirects(true).idleTimeout(idleTimeout.toMillis(), TimeUnit.MILLISECONDS)
                    .send(listener);
            int status = listener.get(idleTimeout.toMillis(), TimeUnit.MILLISECONDS).getStatus();
            if (status == HttpStatus.NOT_FOUND_404) {
                throw new IOException("Model '" + filename + "' does not exist in " + MODEL_REPOSITORY_URL);
            }
            if (!HttpStatus.isSuccess(status)) {
                throw new IOException("HTTP status " + status + " for " + url);
            }
            long bytes = Files.copy(in, partialPath, StandardCopyOption.REPLACE_EXISTING);
            Files.move(partialPath, modelPath);
            logger.info("Downloaded Parakeet model {} ({} bytes)", filename, bytes);
        } catch (ExecutionException | TimeoutException e) {
            throw new IOException("No response for " + url + ": " + e.getMessage(), e);
        } finally {
            Files.deleteIfExists(partialPath);
        }
    }
}
