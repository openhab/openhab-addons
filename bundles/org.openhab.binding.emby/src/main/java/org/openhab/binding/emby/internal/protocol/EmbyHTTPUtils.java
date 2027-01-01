/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.emby.internal.protocol;

import static java.util.Objects.requireNonNull;
import static org.openhab.binding.emby.internal.EmbyBindingConstants.CONTROL_MUTE;
import static org.openhab.binding.emby.internal.EmbyBindingConstants.CONTROL_PAUSE;
import static org.openhab.binding.emby.internal.EmbyBindingConstants.CONTROL_PLAY;
import static org.openhab.binding.emby.internal.EmbyBindingConstants.CONTROL_STOP;
import static org.openhab.binding.emby.internal.EmbyBindingConstants.CONTROL_UNMUTE;

import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpMethod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * HTTP POST helper for Emby session commands.
 *
 * Uses the shared openHAB {@link HttpClient} rather than {@code HttpUtil} so
 * command retries do not call {@code Thread.sleep} on a Thing handler thread.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class EmbyHTTPUtils {
    private final Logger logger = LoggerFactory.getLogger(EmbyHTTPUtils.class);
    private final HttpClient httpClient;
    private int requestTimeout;
    private final String apiKey;
    private final String host;
    private final int port;
    private final boolean useHttps;

    public EmbyHTTPUtils(HttpClient httpClient, int requestTimeoutSeconds, String apiKey, String host, int port,
            boolean useHttps) {
        this.httpClient = requireNonNull(httpClient, "httpClient must not be null");
        this.requestTimeout = (int) TimeUnit.SECONDS.toMillis(requestTimeoutSeconds);
        this.apiKey = apiKey;
        this.host = host;
        this.port = port;
        this.useHttps = useHttps;
    }

    public void setRequestTimeout(int requestTimeoutSeconds) {
        this.requestTimeout = (int) TimeUnit.SECONDS.toMillis(requestTimeoutSeconds);
    }

    /**
     * Builds the REST URI for an Emby command path. The path is the same for HTTP
     * and HTTPS; only the scheme changes.
     */
    public static URI endpointUri(boolean useHttps, String host, int port, String path) throws URISyntaxException {
        return new URI(useHttps ? "https" : "http", null, host, port, path, null, null);
    }

    /**
     * Builds the websocket URI. The host and port are validated before the API key
     * is added so a malformed host cannot put the key into {@link URISyntaxException}.
     */
    public static URI websocketUri(boolean useHttps, String host, int port, String apiKey) throws URISyntaxException {
        URI validated = new URI(websocketScheme(useHttps), null, host, port, null, null, null);
        return new URI(validated.getScheme(), null, validated.getHost(), validated.getPort(), null, "api_key=" + apiKey,
                null);
    }

    public static String httpScheme(boolean useHttps) {
        return useHttps ? "https" : "http";
    }

    public static String websocketScheme(boolean useHttps) {
        return useHttps ? "wss" : "ws";
    }

    /**
     * After an ambiguous failure the command may already have been applied. Only
     * pause/unpause/stop/mute/unmute are retried in that case. Skip, seek,
     * {@code ToggleMute}, {@code PlayNext}/{@code PlayLast}, and other rule actions
     * are not.
     */
    static boolean isSafeToReplay(String path) {
        return path.endsWith(CONTROL_PAUSE) || path.endsWith(CONTROL_PLAY) || path.endsWith(CONTROL_STOP)
                || path.endsWith(CONTROL_MUTE) || path.endsWith(CONTROL_UNMUTE);
    }

    /**
     * True when the request is known not to have left this host (connection setup
     * failed). Timeouts and HTTP errors are not pre-delivery failures.
     */
    static boolean isPreDeliveryFailure(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof ConnectException || current instanceof UnknownHostException
                    || current instanceof NoRouteToHostException || current instanceof UnresolvedAddressException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private String doPost(String path, String payload) throws IOException, InterruptedException {
        URI uri;
        try {
            uri = endpointUri(useHttps, host, port, path);
        } catch (URISyntaxException e) {
            throw new IOException("Invalid Emby command URI", e);
        }
        logger.debug("POST {}", uri);
        try {
            // Authenticated POSTs must not follow redirects: Jetty copies
            // X-Emby-Token onto the redirected request.
            ContentResponse response = httpClient.newRequest(uri).method(HttpMethod.POST).followRedirects(false)
                    .timeout(requestTimeout, TimeUnit.MILLISECONDS)
                    .headers(headers -> headers.put("X-Emby-Token", apiKey))
                    .body(new StringRequestContent("application/json", payload, StandardCharsets.UTF_8)).send();
            int status = response.getStatus();
            if (status < 200 || status >= 300) {
                throw new IOException("Emby POST " + uri.getPath() + " returned HTTP " + status);
            }
            return response.getContentAsString();
        } catch (TimeoutException | ExecutionException e) {
            throw new IOException("Emby POST " + uri.getPath() + " failed", e);
        }
    }

    /**
     * Sends an HTTP POST request to the Emby server with retry logic.
     *
     * Failed attempts are retried immediately without blocking the caller with
     * {@code Thread.sleep}.
     *
     * @param path the endpoint path (appended to the configured host and port)
     * @param payload the JSON payload to include in the request body
     * @param retryCount the maximum number of retry attempts before failing
     * @return the response body as a string, or null if no response was received
     * @throws EmbyHttpRetryExceeded if the number of retries is exceeded or the thread is interrupted
     */
    public synchronized @Nullable String doPost(String path, String payload, int retryCount)
            throws EmbyHttpRetryExceeded {
        int attempt = 0;
        boolean safeToReplay = isSafeToReplay(path);
        while (true) {
            try {
                return doPost(path, payload);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new EmbyHttpRetryExceeded("Interrupted while sending POST request", e);
            } catch (IOException e) {
                attempt++;
                boolean retryAllowed = attempt <= retryCount && (safeToReplay || isPreDeliveryFailure(e));
                if (!retryAllowed) {
                    logger.debug("Attempt {} failed to POST {}: {}", attempt, path, e.getMessage());
                    throw new EmbyHttpRetryExceeded("The number of retry attempts was exceeded", e);
                }
                logger.debug("POST {} failed (attempt {}), retrying", path, attempt);
            }
        }
    }
}
