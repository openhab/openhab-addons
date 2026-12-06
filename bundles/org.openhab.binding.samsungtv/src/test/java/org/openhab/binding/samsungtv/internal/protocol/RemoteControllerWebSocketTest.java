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
package org.openhab.binding.samsungtv.internal.protocol;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.binding.samsungtv.internal.service.RemoteControllerService;
import org.openhab.core.io.net.http.WebSocketFactory;

/**
 * Tests for {@link RemoteControllerWebSocket}
 *
 * @author Martin Littkovsky - Initial contribution
 */
@ExtendWith(MockitoExtension.class)
@NonNullByDefault
public class RemoteControllerWebSocketTest {

    private static final String TIZEN_BROWSER = "org.tizen.browser";

    private @Mock @NonNullByDefault({}) RemoteControllerService service;
    private @Mock @NonNullByDefault({}) WebSocketFactory webSocketFactory;
    private @Mock @NonNullByDefault({}) WebSocketClient webSocketClient;
    private @Mock @NonNullByDefault({}) ScheduledExecutorService scheduler;
    private @NonNullByDefault({}) RemoteControllerWebSocket remoteController;
    private final AtomicBoolean connected = new AtomicBoolean(true);

    @BeforeEach
    @SuppressWarnings("null")
    public void setUp() throws Exception {
        when(webSocketFactory.createWebSocketClient(anyString())).thenReturn(webSocketClient);
        when(service.getWebSocketFactory()).thenReturn(webSocketFactory);
        lenient().when(service.getScheduler()).thenReturn(scheduler);
        lenient().doAnswer(invocation -> {
            invocation.<Runnable> getArgument(0).run();
            return null;
        }).when(scheduler).execute(any());
        remoteController = spy(new RemoteControllerWebSocket("192.168.1.10", 8002, "openHAB", "openHAB", service));
        lenient().doAnswer(invocation -> connected.get()).when(remoteController).isConnected();
    }

    @AfterEach
    public void tearDown() throws Exception {
        remoteController.close();
    }

    @Test
    public void urlLaunchesTheBrowserTheTvReportsAsInstalled() {
        when(service.isAppInstalled(anyString())).thenReturn(false);
        when(service.isAppInstalled("3201907018784")).thenReturn(true);
        when(service.launchApp("3201907018784")).thenReturn(true);

        remoteController.sendUrl("http://example.org/");

        verify(service).launchApp("3201907018784");
        verify(service, never()).launchApp("3202010022079");
        assertFalse(remoteController.manApps.containsKey(TIZEN_BROWSER));
    }

    @Test
    public void urlFallsBackToTheTizenBrowserWhenTheTvReportsNoBrowser() {
        remoteController.sendUrl("http://example.org/");

        verify(service, times(3)).isAppInstalled(anyString());
        verify(service, never()).launchApp(anyString());
        assertTrue(remoteController.manApps.containsKey(TIZEN_BROWSER));
    }

    @Test
    public void urlFallsBackToTheTizenBrowserWhenTheLaunchFails() {
        when(service.isAppInstalled(anyString())).thenReturn(false);
        when(service.isAppInstalled("3201907018784")).thenReturn(true);

        remoteController.sendUrl("http://example.org/");

        verify(service).launchApp("3201907018784");
        assertTrue(remoteController.manApps.containsKey(TIZEN_BROWSER));
    }

    @Test
    public void urlKeepsTheTizenBrowserWhereTheTvHasIt() {
        when(service.isAppInstalled(TIZEN_BROWSER)).thenReturn(true);

        remoteController.sendUrl("http://example.org/");

        verify(service, never()).isAppInstalled("3201907018784");
        verify(service, never()).launchApp(anyString());
        assertTrue(remoteController.manApps.containsKey(TIZEN_BROWSER));
    }

    @Test
    @SuppressWarnings("null")
    public void urlAsksTheTvOffTheCallingThread() {
        doNothing().when(scheduler).execute(any());

        remoteController.sendUrl("http://example.org/");

        verify(service, never()).isAppInstalled(anyString());
    }

    @Test
    public void urlLaunchesNothingOnceTheConnectionIsClosed() {
        connected.set(false);

        remoteController.sendUrl("http://example.org/");

        verify(service, never()).isAppInstalled(anyString());
        assertFalse(remoteController.manApps.containsKey(TIZEN_BROWSER));
    }

    @Test
    public void urlLaunchesNoBrowserWhenTheConnectionClosesDuringTheLookup() {
        when(service.isAppInstalled(anyString())).thenReturn(false);
        when(service.isAppInstalled("3201907018784")).thenAnswer(invocation -> {
            connected.set(false);
            return true;
        });

        remoteController.sendUrl("http://example.org/");

        verify(service, never()).launchApp(anyString());
        assertFalse(remoteController.manApps.containsKey(TIZEN_BROWSER));
    }

    @Test
    public void urlKeepsTheOldPathWhereTheTvListsItsApps() {
        remoteController.apps.put("Netflix", remoteController.new App("3201907018807", "Netflix", 2));

        remoteController.sendUrl("http://example.org/");

        verify(service, never()).isAppInstalled(anyString());
    }

    @Test
    public void sourceAppWithoutUrlLaunchesNoBrowser() {
        remoteController.sendSourceApp("1234567890123");

        verify(service, never()).isAppInstalled(anyString());
        verify(service, never()).launchApp(anyString());
    }
}
