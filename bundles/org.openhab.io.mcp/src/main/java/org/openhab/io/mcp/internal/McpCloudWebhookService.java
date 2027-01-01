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
package org.openhab.io.mcp.internal;

import java.io.IOException;
import java.net.URI;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpMethod;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.io.rest.Webhook;
import org.openhab.core.io.rest.WebhookService;
import org.openhab.io.mcp.internal.tools.McpToolUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Registers the MCP servlet path with the openHAB Cloud {@link WebhookService},
 * exposing it publicly at {@code https://<cloudhost>/api/hooks/<uuid>/...} so remote
 * MCP clients can reach this openHAB instance without port forwarding or a reverse
 * proxy.
 * <p>
 * The {@link WebhookService} interface lives in {@code org.openhab.core.io.rest}, so no
 * compile-time dependency on the openHAB Cloud add-on is required. The provider OSGi
 * service is injected into {@link McpService} as an optional/dynamic reference and
 * handed to this class via a supplier; if no provider is installed we skip registration
 * silently.
 * <p>
 * Registrations have a 30-day TTL on the cloud side; a scheduled daily refresh keeps
 * the mapping alive as long as the MCP bundle is active.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class McpCloudWebhookService {

    private static final long REFRESH_INTERVAL_HOURS = 24;
    private static final int REQUEST_TIMEOUT_SECONDS = 30;
    private static final long LOOKUP_RETRY_SECONDS = 60;
    private static final String PROXY_URL_PATH = "/api/v1/proxyurl";

    private final Logger logger = LoggerFactory.getLogger(McpCloudWebhookService.class);
    private final ObjectMapper jackson = McpToolUtils.jackson();

    private final Supplier<@Nullable WebhookService> webhookServiceSupplier;
    private final String localPath;
    private final HttpClient httpClient;
    private final ScheduledExecutorService scheduler;
    private final LongSupplier nanoClock;
    private final Object lock = new Object();
    /** Separate from {@link #lock}, which is held during registration's network calls. */
    private final Object fetchLock = new Object();

    private volatile boolean stopped;
    private volatile @Nullable String publicUrl;
    private volatile @Nullable String browserBaseUrl;
    private @Nullable ScheduledFuture<?> refreshTask;
    private @Nullable Future<?> browserUrlFetch;
    private long browserUrlFetchStartNanos;

    public McpCloudWebhookService(Supplier<@Nullable WebhookService> webhookServiceSupplier, String localPath,
            HttpClient httpClient) {
        this(webhookServiceSupplier, localPath, httpClient, System::nanoTime);
    }

    McpCloudWebhookService(Supplier<@Nullable WebhookService> webhookServiceSupplier, String localPath,
            HttpClient httpClient, LongSupplier nanoClock) {
        this.webhookServiceSupplier = webhookServiceSupplier;
        this.localPath = localPath;
        this.httpClient = httpClient;
        this.nanoClock = nanoClock;
        this.scheduler = ThreadPoolManager.getScheduledPool("mcp-cloud-webhook");
    }

    /**
     * Registers the webhook with openHAB Cloud. Starts a daily refresh task the first
     * time a URL comes back.
     *
     * @return {@code true} if the path was successfully registered, {@code false} if not or if this service was
     *         stopped.
     */
    public boolean register() {
        synchronized (lock) {
            if (stopped) {
                return false;
            }
            String url = fetchWebhookUrl();
            if (url == null) {
                logger.debug("MCP cloud webhook for {} unavailable (openHAB Cloud service not connected?)", localPath);
                return false;
            }
            String browserUrl = fetchBrowserBaseUrl(url);
            if (stopped) {
                return false;
            }
            publicUrl = url;
            browserBaseUrl = browserUrl;
            logger.debug("MCP cloud webhook registered for {} (browser URL known: {})", localPath, browserUrl != null);
            if (refreshTask == null) {
                refreshTask = scheduler.scheduleWithFixedDelay(this::refresh, REFRESH_INTERVAL_HOURS,
                        REFRESH_INTERVAL_HOURS, TimeUnit.HOURS);
            }
            return true;
        }
    }

    /**
     * Unregisters the webhook and cancels the refresh task. Only call this when the
     * feature is being explicitly turned off by the user — not on normal bundle /
     * service lifecycle transitions, because removing a hook causes the Cloud to mint
     * a new UUID on the next registration, which breaks any client that saved the
     * previous URL.
     */
    public void unregister() {
        synchronized (lock) {
            stopRefresh();
            WebhookService ws = webhookServiceSupplier.get();
            if (ws != null) {
                removeHook(ws);
            }
            publicUrl = null;
            browserBaseUrl = null;
        }
    }

    /**
     * Cancels the daily refresh task and any browser URL lookup, without removing
     * the hook. Used on normal service shutdown so the Cloud-side registration
     * persists (same UUID on next startup). The Cloud's 30-day TTL will eventually
     * expire abandoned hooks. This instance can't be used again afterwards.
     */
    public void stopRefresh() {
        // Before taking the locks, so that a registration that holds one notices it.
        stopped = true;
        synchronized (lock) {
            ScheduledFuture<?> task = refreshTask;
            if (task != null) {
                task.cancel(true);
                refreshTask = null;
            }
        }
        synchronized (fetchLock) {
            Future<?> fetch = browserUrlFetch;
            if (fetch != null) {
                fetch.cancel(true);
                browserUrlFetch = null;
            }
        }
    }

    /**
     * @return whether {@link #stopRefresh()} was called.
     */
    public boolean isStopped() {
        return stopped;
    }

    /**
     * @return the public hook URL, or {@code null} if no hook is registered.
     */
    public @Nullable String getPublicUrl() {
        return publicUrl;
    }

    /**
     * Browser-facing URL that the user's browser is redirected to for OAuth consent.
     * Sourced from the Cloud service's {@code /api/v1/proxyurl} endpoint
     * ({@code browserUrl} field), so the Cloud operator controls the host.
     * <p>
     * Returns at once, as it is called on unauthenticated metadata requests. If the
     * value wasn't cached at registration time (Cloud service not up yet, transient
     * failure, …) a fetch is started in the background and {@code null} is returned
     * until it succeeds. A failed fetch is retried at most once a minute.
     */
    public @Nullable String deriveBrowserBaseUrl() {
        String cached = browserBaseUrl;
        if (cached == null) {
            fetchBrowserBaseUrlInBackground();
        }
        return cached;
    }

    private void fetchBrowserBaseUrlInBackground() {
        String hookUrl = publicUrl;
        if (hookUrl == null) {
            return;
        }
        synchronized (fetchLock) {
            if (stopped) {
                return;
            }
            Future<?> last = browserUrlFetch;
            long now = nanoClock.getAsLong();
            if (last != null && (!last.isDone()
                    || now - browserUrlFetchStartNanos < TimeUnit.SECONDS.toNanos(LOOKUP_RETRY_SECONDS))) {
                return;
            }
            browserUrlFetchStartNanos = now;
            browserUrlFetch = scheduler.submit(() -> {
                String fresh = fetchBrowserBaseUrl(hookUrl);
                // The hook may have changed or gone away while the request ran.
                if (fresh != null && !stopped && hookUrl.equals(publicUrl)) {
                    browserBaseUrl = fresh;
                }
            });
        }
    }

    void refresh() {
        String url = fetchWebhookUrl();
        if (url != null && !stopped) {
            publicUrl = url;
            String browserUrl = fetchBrowserBaseUrl(url);
            // A failed lookup says nothing about the last good value.
            if (browserUrl != null && !stopped) {
                browserBaseUrl = browserUrl;
            }
            logger.trace("MCP cloud webhook refreshed for {}", localPath);
        }
    }

    /**
     * Queries {@code <cloudbase>/api/v1/proxyurl} for the browser-facing URL. The
     * cloud base is derived from the hook URL's scheme+host+port.
     */
    private @Nullable String fetchBrowserBaseUrl(String hookUrl) {
        try {
            URI uri = URI.create(hookUrl);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) {
                return null;
            }
            int port = uri.getPort();
            String base = scheme + "://" + host + (port > 0 ? ":" + port : "");
            ContentResponse resp = httpClient.newRequest(base + PROXY_URL_PATH).method(HttpMethod.GET)
                    .timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS).send();
            if (resp.getStatus() != 200) {
                logger.debug("Cloud {} returned {} {}", PROXY_URL_PATH, resp.getStatus(), resp.getReason());
                return null;
            }
            JsonNode body = jackson.readTree(resp.getContentAsString());
            JsonNode browserUrl = body.get("browserUrl");
            return browserUrl != null && browserUrl.isTextual() ? browserUrl.asText() : null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.debug("Interrupted while fetching browser URL from cloud {}", PROXY_URL_PATH);
            return null;
        } catch (TimeoutException | ExecutionException | IOException e) {
            logger.debug("Failed to fetch browser URL from cloud {}: {}", PROXY_URL_PATH, e.getMessage());
            return null;
        }
    }

    private @Nullable String fetchWebhookUrl() {
        WebhookService ws = webhookServiceSupplier.get();
        if (ws == null) {
            return null;
        }
        try {
            Webhook hook = ws.requestWebhook(localPath).get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return hook.url().toString();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            logger.debug("Failed to request cloud webhook for {}: {}", localPath, e.getMessage());
            return null;
        }
    }

    private void removeHook(WebhookService webhookService) {
        try {
            webhookService.removeWebhook(localPath).get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            logger.debug("Failed to remove cloud webhook for {}: {}", localPath, e.getMessage());
        }
    }
}
