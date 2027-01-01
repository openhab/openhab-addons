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
package org.openhab.io.mcp.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.core.io.rest.Webhook;
import org.openhab.core.io.rest.WebhookService;

/**
 * Tests for {@link McpCloudWebhookService}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class McpCloudWebhookServiceTest {

    private static final String HOOK_URL = "https://myopenhab.org/api/hooks/abc-123";
    private static final String PROXY_URL = "https://myopenhab.org/api/v1/proxyurl";
    private static final String BROWSER_URL = "https://home.myopenhab.org";

    @Mock
    @Nullable
    WebhookService webhookService;

    @Mock
    @Nullable
    HttpClient httpClient;

    private final Request proxyUrlRequest = mock(Request.class);
    private final ContentResponse unavailable = mock(ContentResponse.class);
    private final ContentResponse found = mock(ContentResponse.class);
    private final AtomicLong clock = new AtomicLong(System.nanoTime());

    @BeforeEach
    void setUp() throws Exception {
        when(Objects.requireNonNull(webhookService).requestWebhook("/mcp")).thenReturn(CompletableFuture
                .completedFuture(new Webhook(URI.create(HOOK_URL).toURL(), Instant.now().plus(Duration.ofDays(30)))));
        when(Objects.requireNonNull(httpClient).newRequest(PROXY_URL)).thenReturn(proxyUrlRequest);
        when(proxyUrlRequest.method(HttpMethod.GET)).thenReturn(proxyUrlRequest);
        when(proxyUrlRequest.timeout(anyLong(), any(TimeUnit.class))).thenReturn(proxyUrlRequest);
        lenient().when(unavailable.getStatus()).thenReturn(503);
        lenient().when(found.getStatus()).thenReturn(200);
        lenient().when(found.getContentAsString()).thenReturn("{\"browserUrl\":\"" + BROWSER_URL + "\"}");
    }

    @Test
    void browserUrlLookupNeverBlocksTheCaller() throws Exception {
        CountDownLatch cloudAnswers = new CountDownLatch(1);
        when(proxyUrlRequest.send()).thenReturn(unavailable).thenAnswer(inv -> {
            assertTrue(cloudAnswers.await(20, TimeUnit.SECONDS));
            return found;
        });
        McpCloudWebhookService service = service();
        try {
            assertTrue(service.register());

            // The cloud is slow to answer now; callers must not wait for it, or start more lookups.
            for (int i = 0; i < 3; i++) {
                assertNull(assertTimeoutPreemptively(Duration.ofSeconds(5), service::deriveBrowserBaseUrl));
            }
            verify(client(), after(1000).times(2)).newRequest(PROXY_URL);
            cloudAnswers.countDown();

            assertEquals(BROWSER_URL, awaitBrowserUrl(service));
        } finally {
            service.stopRefresh();
        }
    }

    @Test
    void failedLookupIsRetriedAtMostOnceAMinute() throws Exception {
        when(proxyUrlRequest.send()).thenReturn(unavailable);
        McpCloudWebhookService service = service();
        try {
            assertTrue(service.register());
            assertNull(service.deriveBrowserBaseUrl());
            verify(client(), timeout(5000).times(2)).newRequest(PROXY_URL);

            clock.addAndGet(TimeUnit.SECONDS.toNanos(59));
            for (int i = 0; i < 3; i++) {
                assertNull(service.deriveBrowserBaseUrl());
            }
            verify(client(), after(1000).times(2)).newRequest(PROXY_URL);

            clock.addAndGet(TimeUnit.SECONDS.toNanos(2));
            awaitLookups(service, 3);
        } finally {
            service.stopRefresh();
        }
    }

    @Test
    void failedRefreshKeepsTheLastBrowserUrl() throws Exception {
        when(proxyUrlRequest.send()).thenReturn(found).thenReturn(unavailable);
        McpCloudWebhookService service = service();
        try {
            assertTrue(service.register());
            assertEquals(BROWSER_URL, service.deriveBrowserBaseUrl());

            service.refresh();

            assertEquals(BROWSER_URL, service.deriveBrowserBaseUrl());
            verify(client(), times(2)).newRequest(PROXY_URL);
        } finally {
            service.stopRefresh();
        }
    }

    @Test
    void noLookupStartsAfterTheStop() throws Exception {
        when(proxyUrlRequest.send()).thenReturn(unavailable);
        McpCloudWebhookService service = service();
        assertTrue(service.register());

        service.stopRefresh();

        assertNull(service.deriveBrowserBaseUrl());
        verify(client(), after(1000).times(1)).newRequest(PROXY_URL);
    }

    @Test
    void registrationThatFinishesAfterTheStopIsDropped() throws Exception {
        McpCloudWebhookService service = service();
        when(proxyUrlRequest.send()).thenAnswer(inv -> {
            service.stopRefresh();
            return found;
        });

        assertFalse(service.register());

        assertNull(service.getPublicUrl());
        assertNull(service.deriveBrowserBaseUrl());
        assertFalse(service.register());
        verify(client(), after(1000).times(1)).newRequest(PROXY_URL);
    }

    private HttpClient client() {
        return Objects.requireNonNull(httpClient);
    }

    private McpCloudWebhookService service() {
        WebhookService hooks = Objects.requireNonNull(webhookService);
        return new McpCloudWebhookService(() -> hooks, "/mcp", client(), clock::get);
    }

    private static @Nullable String awaitBrowserUrl(McpCloudWebhookService service) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        String url = service.deriveBrowserBaseUrl();
        while (url == null && System.nanoTime() < deadline) {
            Thread.sleep(20);
            url = service.deriveBrowserBaseUrl();
        }
        return url;
    }

    /** Keeps asking until the given number of lookups were started, as the last one may still be finishing. */
    private void awaitLookups(McpCloudWebhookService service, long count) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (lookups() < count && System.nanoTime() < deadline) {
            service.deriveBrowserBaseUrl();
            Thread.sleep(20);
        }
        verify(client(), times((int) count)).newRequest(PROXY_URL);
    }

    private long lookups() {
        return mockingDetails(client()).getInvocations().stream()
                .filter(invocation -> "newRequest".equals(invocation.getMethod().getName())).count();
    }
}
