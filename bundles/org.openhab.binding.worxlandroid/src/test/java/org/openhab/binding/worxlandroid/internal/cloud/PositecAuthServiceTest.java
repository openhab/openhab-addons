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
package org.openhab.binding.worxlandroid.internal.cloud;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Unit tests for {@link PositecAuthService}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class PositecAuthServiceTest {
    private HttpClient httpClient = mock(HttpClient.class);
    private Request request = mock(Request.class);
    private ContentResponse response = mock(ContentResponse.class);
    private ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private ScheduledFuture<?> scheduledFuture = mock(ScheduledFuture.class);

    @BeforeEach
    void setUp() throws Exception {
        when(httpClient.newRequest(anyString())).thenReturn(request);
        when(request.method(any(HttpMethod.class))).thenReturn(request);
        when(request.timeout(anyLong(), any(TimeUnit.class))).thenReturn(request);
        when(request.headers(any())).thenReturn(request);
        when(request.body(any())).thenReturn(request);
        when(request.send()).thenReturn(response);
        doReturn(scheduledFuture).when(scheduler).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));
    }

    @Test
    void authenticateStoresTokenAndSchedulesProactiveRefresh() throws Exception {
        Clock clock = Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString())
                .thenReturn("{\"access_token\":\"hdr.pay.sig\",\"refresh_token\":\"ref1\",\"expires_in\":7200}");

        PositecAuthService auth = new PositecAuthService(httpClient, CloudType.WORX, scheduler, clock);
        String token = auth.authenticate("user@example.com", "secret");

        assertEquals("hdr.pay.sig", token);
        assertEquals(Instant.parse("2026-06-01T14:00:00Z"), auth.getTokenExpiresAt());
        verify(scheduler).schedule(any(Runnable.class), eq(5400L), eq(TimeUnit.SECONDS));
    }

    @Test
    void getValidAccessTokenProactivelyRefreshesWithinMargin() throws Exception {
        Instant t0 = Instant.parse("2026-06-01T12:00:00Z");
        AtomicReference<Instant> currentInstant = new AtomicReference<>(t0);
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(@Nullable ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentInstant.get();
            }
        };

        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString())
                .thenReturn("{\"access_token\":\"tok1\",\"refresh_token\":\"ref1\",\"expires_in\":3600}")
                .thenReturn("{\"access_token\":\"tok2\",\"refresh_token\":\"ref2\",\"expires_in\":3600}");

        PositecAuthService auth = new PositecAuthService(httpClient, CloudType.KRESS, scheduler, mutableClock);
        AtomicReference<String> notified = new AtomicReference<>("");
        auth.setTokenRefreshListener(notified::set);

        assertEquals("tok1", auth.authenticate("user@example.com", "secret"));
        // Still outside 30-min margin -> no refresh
        currentInstant.set(t0.plusSeconds(1000));
        assertEquals("tok1", auth.getValidAccessToken());
        assertEquals("", notified.get());

        // Inside 30-min margin -> refreshes and notifies listener
        currentInstant.set(t0.plusSeconds(1900));
        assertEquals("tok2", auth.getValidAccessToken());
        assertEquals("tok2", notified.get());
    }

    @Test
    void forceRefreshFallsBackToPasswordGrantWhenRefreshTokenRejected() throws Exception {
        Clock clock = Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC);
        when(response.getStatus()).thenReturn(200, 401, 200);
        when(response.getContentAsString())
                .thenReturn("{\"access_token\":\"tok1\",\"refresh_token\":\"ref1\",\"expires_in\":3600}")
                .thenReturn("{\"error\":\"invalid_grant\"}")
                .thenReturn("{\"access_token\":\"tok3\",\"refresh_token\":\"ref3\",\"expires_in\":3600}");

        PositecAuthService auth = new PositecAuthService(httpClient, CloudType.LANDXCAPE, scheduler, clock);
        auth.authenticate("user@example.com", "secret");

        String refreshed = auth.forceRefresh();
        assertEquals("tok3", refreshed);
        verify(request, times(3)).send();
    }

    @Test
    void scheduledRefreshRetriesWithBackoffOnTransientFailure() throws Exception {
        Clock clock = Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC);
        when(response.getStatus()).thenReturn(200, 503);
        when(response.getContentAsString())
                .thenReturn("{\"access_token\":\"tok1\",\"refresh_token\":\"ref1\",\"expires_in\":3600}")
                .thenReturn("Service Unavailable");

        PositecAuthService auth = new PositecAuthService(httpClient, CloudType.WORX, scheduler, clock);
        auth.authenticate("user@example.com", "secret");

        ArgumentCaptor<Runnable> taskCaptor = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).schedule(taskCaptor.capture(), eq(1800L), eq(TimeUnit.SECONDS));

        taskCaptor.getValue().run();
        verify(scheduler).schedule(any(Runnable.class), eq(60L), eq(TimeUnit.SECONDS));

        auth.dispose();
        verify(scheduledFuture, atLeastOnce()).cancel(false);
    }
}
