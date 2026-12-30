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
package org.openhab.binding.xsense.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.xsense.internal.api.CloudResponses.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.openhab.binding.xsense.internal.XSenseBindingConstants;
import org.openhab.binding.xsense.internal.config.XSenseBindingConfiguration;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;

/**
 * Tests that the {@link XSenseAccountHandler} recovers from malformed cloud responses, using scripted HTTP responses.
 *
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public class XSenseAccountHandlerTest {

    private static final long TIMEOUT_MS = 10000;
    private static final String SESSION_REJECTED = "{\"reCode\":500,\"errCode\":\"10000008\",\"reMsg\":\"rejected\"}";

    private final HttpClient httpClient = mock(HttpClient.class);
    private final Request request = mock(Request.class, RETURNS_SELF);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final List<ThingStatusInfo> statuses = new CopyOnWriteArrayList<>();
    private final XSenseBindingConfiguration bindingConfig = new XSenseBindingConfiguration();
    private final Bridge bridge = BridgeBuilder.create(XSenseBindingConstants.THING_TYPE_ACCOUNT, "test")
            .withConfiguration(new Configuration(Map.of("email", "user@example.com", "password", "pw"))).build();
    private final XSenseAccountHandler handler = new XSenseAccountHandler(bridge, httpClient, () -> bindingConfig,
            mock(TranslationProvider.class), mock(LocaleProvider.class));

    @BeforeEach
    public void setUp() {
        bindingConfig.refreshInterval = 1;
        when(httpClient.newRequest(anyString())).thenReturn(request);
        doAnswer(invocation -> statuses.add(invocation.getArgument(1))).when(callback).statusUpdated(any(), any());
        handler.setCallback(callback);
    }

    @AfterEach
    public void tearDown() {
        handler.dispose();
    }

    private static ContentResponse response(String content) {
        ContentResponse response = mock(ContentResponse.class);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn(content);
        return response;
    }

    private boolean reached(ThingStatus status, ThingStatusDetail detail) {
        return statuses.stream().anyMatch(info -> info.getStatus() == status && info.getStatusDetail() == detail);
    }

    private void assertReached(ThingStatus status, ThingStatusDetail detail) throws InterruptedException {
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        while (!reached(status, detail) && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(reached(status, detail), statuses.toString());
    }

    @Test
    public void malformedChallengeIsACommunicationErrorNotAConfigurationError() throws Exception {
        ContentResponse clientInfo = response(CLIENT_INFO_OK);
        ContentResponse challenge = response(CHALLENGE_OK.replace(SRP_B, "not-hex"));
        when(request.send()).thenReturn(clientInfo, challenge);

        handler.initialize();

        assertReached(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        assertFalse(reached(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR));
    }

    @Test
    public void houseWithoutIdKeepsTheStateOfAMissingHome() throws Exception {
        XSenseHomeHandler homeHandler = mock(XSenseHomeHandler.class);
        when(homeHandler.getHouseId()).thenReturn("h1");
        Thing home = mock(Thing.class);
        when(home.getHandler()).thenReturn(homeHandler);
        // A user label, because the default label would be extended and the spy replaced by a new thing
        Bridge account = spy(BridgeBuilder.create(XSenseBindingConstants.THING_TYPE_ACCOUNT, "test")
                .withLabel("My Alarm System").withConfiguration(bridge.getConfiguration()).build());
        doReturn(List.of(home)).when(account).getThings();
        XSenseAccountHandler accountHandler = new XSenseAccountHandler(account, httpClient, () -> bindingConfig,
                mock(TranslationProvider.class), mock(LocaleProvider.class));
        accountHandler.setCallback(callback);
        CountDownLatch incompletePolled = new CountDownLatch(1);
        accountHandler.setCloudDataListener(scanRequested -> {
            if (incompletePolled.getCount() > 0) {
                verify(homeHandler, never()).updateFromInventory(any(), any(), any());
                incompletePolled.countDown();
            }
        });
        ContentResponse clientInfo = response(CLIENT_INFO_OK);
        ContentResponse challenge = response(CHALLENGE_OK);
        ContentResponse tokens = response(authenticationResult("token", "refresh", "3600"));
        ContentResponse incomplete = response(apiResponse("[{\"houseId\":\" \"}]"));
        ContentResponse empty = response(apiResponse("[]"));
        when(request.send()).thenReturn(clientInfo, challenge, tokens, incomplete, empty);

        try {
            accountHandler.initialize();

            assertTrue(incompletePolled.await(TIMEOUT_MS, TimeUnit.MILLISECONDS));
            verify(homeHandler, timeout(TIMEOUT_MS).atLeastOnce()).updateFromInventory(isNull(), any(), any());
        } finally {
            accountHandler.dispose();
        }
    }

    @Test
    public void pollingContinuesAfterAnUnexpectedInventory() throws Exception {
        ContentResponse clientInfo = response(CLIENT_INFO_OK);
        ContentResponse challenge = response(CHALLENGE_OK);
        ContentResponse tokens = response(authenticationResult("token", "refresh", "3600"));
        ContentResponse unexpected = response(apiResponse("[null]"));
        ContentResponse valid = response(apiResponse("[]"));
        when(request.send()).thenReturn(clientInfo, challenge, tokens, unexpected, valid);

        handler.initialize();

        assertReached(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        assertReached(ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    @Test
    public void defaultLabelIsExtendedButAUserLabelIsKept() {
        assertEquals("X-Sense Account (test)", labelAfterInitialize("X-Sense Account"));
        assertEquals("My Alarm System", labelAfterInitialize("My Alarm System"));
    }

    private @Nullable String labelAfterInitialize(String label) {
        Bridge labeled = BridgeBuilder.create(XSenseBindingConstants.THING_TYPE_ACCOUNT, "test").withLabel(label)
                .withConfiguration(bridge.getConfiguration()).build();
        XSenseAccountHandler labeledHandler = createHandler(labeled, mock(ScheduledExecutorService.class));
        labeledHandler.setCallback(callback);
        labeledHandler.initialize();
        return labeledHandler.getThing().getLabel();
    }

    @Test
    public void reconnectDelayGrowsWhileTheInventoryIsRejected() throws Exception {
        ContentResponse clientInfo = response(CLIENT_INFO_OK);
        ContentResponse challenge = response(CHALLENGE_OK);
        ContentResponse tokens = response(authenticationResult("token", "refresh", "3600"));
        ContentResponse rejected = response(SESSION_REJECTED);
        ContentResponse valid = response(apiResponse("[]"));
        when(request.send()).thenReturn(clientInfo, challenge, tokens, rejected, //
                clientInfo, challenge, tokens, rejected, //
                clientInfo, challenge, tokens, valid, rejected);
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        ScheduledFuture<?> job = mock(ScheduledFuture.class);
        doReturn(job).when(scheduler).schedule(any(Runnable.class), anyLong(), any());
        doReturn(job).when(scheduler).scheduleWithFixedDelay(any(), anyLong(), anyLong(), any());
        XSenseAccountHandler scheduledHandler = createHandler(bridge, scheduler);
        scheduledHandler.setCallback(callback);

        scheduledHandler.initialize();
        ArgumentCaptor<Runnable> connect = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).execute(connect.capture());
        ArgumentCaptor<Runnable> poll = ArgumentCaptor.forClass(Runnable.class);

        connect.getValue().run();
        verify(scheduler).scheduleWithFixedDelay(poll.capture(), anyLong(), anyLong(), any());
        poll.getValue().run();
        verify(scheduler).schedule(any(Runnable.class), eq(30L), any());
        // The rejected session must not be used again before the reconnect
        poll.getValue().run();
        verify(request, times(4)).send();

        connect.getValue().run();
        poll.getValue().run();
        verify(scheduler).schedule(any(Runnable.class), eq(60L), any());

        connect.getValue().run();
        poll.getValue().run();
        assertTrue(reached(ThingStatus.ONLINE, ThingStatusDetail.NONE));
        poll.getValue().run();
        verify(scheduler, times(2)).schedule(any(Runnable.class), eq(30L), any());
        // The jobs cancel themselves here and must not interrupt their own thread
        verify(job, never()).cancel(true);
    }

    @Test
    public void scanIsAnsweredOnlyByARefreshStartedAfterwards() throws Exception {
        ContentResponse clientInfo = response(CLIENT_INFO_OK);
        ContentResponse challenge = response(CHALLENGE_OK);
        ContentResponse tokens = response(authenticationResult("token", "refresh", "3600"));
        ContentResponse valid = response(apiResponse("[]"));
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        doReturn(mock(ScheduledFuture.class)).when(scheduler).scheduleWithFixedDelay(any(), anyLong(), anyLong(),
                any());
        XSenseAccountHandler scheduledHandler = createHandler(bridge, scheduler);
        scheduledHandler.setCallback(callback);
        List<Boolean> scans = new ArrayList<>();
        scheduledHandler.setCloudDataListener(scans::add);
        when(request.send()).thenReturn(clientInfo, challenge, tokens).thenAnswer(invocation -> {
            scheduledHandler.requestScan();
            return valid;
        }).thenReturn(valid);
        scheduledHandler.initialize();
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).execute(task.capture());
        task.getValue().run();
        ArgumentCaptor<Runnable> poll = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleWithFixedDelay(poll.capture(), anyLong(), anyLong(), any());

        poll.getValue().run();
        assertEquals(List.of(false), scans);

        verify(scheduler, times(2)).execute(task.capture());
        task.getValue().run();
        poll.getValue().run();
        assertEquals(List.of(false, true, false), scans);
    }

    @Test
    public void scanIsDroppedWhenItsRefreshFails() throws Exception {
        ContentResponse clientInfo = response(CLIENT_INFO_OK);
        ContentResponse challenge = response(CHALLENGE_OK);
        ContentResponse tokens = response(authenticationResult("token", "refresh", "3600"));
        ContentResponse unexpected = response(apiResponse("[null]"));
        ContentResponse valid = response(apiResponse("[]"));
        when(request.send()).thenReturn(clientInfo, challenge, tokens, unexpected, valid);
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        doReturn(mock(ScheduledFuture.class)).when(scheduler).scheduleWithFixedDelay(any(), anyLong(), anyLong(),
                any());
        XSenseAccountHandler scheduledHandler = createHandler(bridge, scheduler);
        scheduledHandler.setCallback(callback);
        List<Boolean> scans = new ArrayList<>();
        scheduledHandler.setCloudDataListener(scans::add);
        scheduledHandler.initialize();
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).execute(task.capture());
        Runnable connect = task.getValue();

        // Not logged in yet
        scheduledHandler.requestScan();
        verify(scheduler, times(2)).execute(task.capture());
        Runnable refresh = task.getValue();
        refresh.run();
        connect.run();

        scheduledHandler.requestScan();
        refresh.run();
        assertEquals(List.of(), scans);

        refresh.run();
        assertEquals(List.of(false), scans);
    }

    @Test
    public void inventoryOfThePreviousConfigurationIsIgnored() throws Exception {
        ContentResponse clientInfo = response(CLIENT_INFO_OK);
        ContentResponse challenge = response(CHALLENGE_OK);
        ContentResponse tokens = response(authenticationResult("token", "refresh", "3600"));
        ContentResponse valid = response(apiResponse("[]"));
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        doReturn(mock(ScheduledFuture.class)).when(scheduler).scheduleWithFixedDelay(any(), anyLong(), anyLong(),
                any());
        XSenseAccountHandler scheduledHandler = createHandler(bridge, scheduler);
        scheduledHandler.setCallback(callback);
        List<Boolean> scans = new ArrayList<>();
        scheduledHandler.setCloudDataListener(scans::add);
        when(request.send()).thenReturn(clientInfo, challenge, tokens).thenAnswer(invocation -> {
            scheduledHandler.dispose();
            scheduledHandler.initialize();
            return valid;
        });
        scheduledHandler.initialize();
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).execute(task.capture());
        task.getValue().run();
        ArgumentCaptor<Runnable> poll = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleWithFixedDelay(poll.capture(), anyLong(), anyLong(), any());

        poll.getValue().run();

        assertEquals(List.of(), scans);
        assertFalse(reached(ThingStatus.ONLINE, ThingStatusDetail.NONE));
    }

    @Test
    public void configurationUpdateDoesNotWaitForACloudRequest() throws Exception {
        CountDownLatch requestStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ContentResponse clientInfo = response(CLIENT_INFO_OK);
        when(request.send()).thenAnswer(invocation -> {
            requestStarted.countDown();
            release.await(2 * TIMEOUT_MS, TimeUnit.MILLISECONDS);
            return clientInfo;
        });
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        XSenseAccountHandler scheduledHandler = createHandler(bridge, scheduler);
        scheduledHandler.setCallback(callback);
        scheduledHandler.initialize();
        ArgumentCaptor<Runnable> connect = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).execute(connect.capture());
        Thread worker = new Thread(connect.getValue());
        worker.setDaemon(true);
        worker.start();

        try {
            assertTrue(requestStarted.await(TIMEOUT_MS, TimeUnit.MILLISECONDS));
            assertTimeoutPreemptively(Duration.ofMillis(TIMEOUT_MS),
                    () -> scheduledHandler.handleConfigurationUpdate(Map.of("password", "changed")));
            assertEquals("changed", scheduledHandler.getThing().getConfiguration().get("password"));
        } finally {
            release.countDown();
            worker.join(TIMEOUT_MS);
        }
    }

    @Test
    public void changedDefaultIntervalIsAppliedToActivePolling() throws Exception {
        ContentResponse clientInfo = response(CLIENT_INFO_OK);
        ContentResponse challenge = response(CHALLENGE_OK);
        ContentResponse tokens = response(authenticationResult("token", "refresh", "3600"));
        when(request.send()).thenReturn(clientInfo, challenge, tokens);
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        doReturn(mock(ScheduledFuture.class)).when(scheduler).scheduleWithFixedDelay(any(), anyLong(), anyLong(),
                any());
        XSenseAccountHandler scheduledHandler = createHandler(bridge, scheduler);
        scheduledHandler.setCallback(callback);
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        bindingConfig.refreshInterval = 300;

        scheduledHandler.initialize();
        verify(scheduler).execute(task.capture());
        Runnable connect = task.getValue();
        scheduledHandler.defaultRefreshIntervalChanged();
        verify(scheduler, times(2)).execute(task.capture());
        Runnable restart = task.getValue();

        restart.run();
        verify(scheduler, never()).scheduleWithFixedDelay(any(), anyLong(), anyLong(), any());

        connect.run();
        verify(scheduler).scheduleWithFixedDelay(any(), anyLong(), eq(300L), any());

        bindingConfig.refreshInterval = 60;
        restart.run();
        verify(scheduler).scheduleWithFixedDelay(any(), anyLong(), eq(60L), any());
    }

    @Test
    public void changedDefaultIntervalKeepsTheIntervalOfTheAccount() {
        Bridge configured = BridgeBuilder.create(XSenseBindingConstants.THING_TYPE_ACCOUNT, "test").withConfiguration(
                new Configuration(Map.of("email", "user@example.com", "password", "pw", "refreshInterval", 120)))
                .build();
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        XSenseAccountHandler scheduledHandler = createHandler(configured, scheduler);
        scheduledHandler.setCallback(callback);
        scheduledHandler.initialize();

        scheduledHandler.defaultRefreshIntervalChanged();

        verify(scheduler).execute(any());
    }

    private XSenseAccountHandler createHandler(Bridge bridge, ScheduledExecutorService scheduler) {
        try (MockedStatic<ThreadPoolManager> pools = mockStatic(ThreadPoolManager.class)) {
            pools.when(() -> ThreadPoolManager.getScheduledPool(anyString())).thenReturn(scheduler);
            return new XSenseAccountHandler(bridge, httpClient, () -> bindingConfig, mock(TranslationProvider.class),
                    mock(LocaleProvider.class));
        }
    }
}
