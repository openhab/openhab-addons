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
package org.openhab.binding.zendure.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.openhab.binding.zendure.internal.ZendureBindingConstants.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.openhab.binding.zendure.internal.api.ZendureClient;
import org.openhab.binding.zendure.internal.api.ZendureException;
import org.openhab.binding.zendure.internal.api.ZendureReportDTO;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.UnDefType;

/**
 * Tests for {@link ZendureHandler}.
 *
 * @author Michael Haener - Initial contribution
 */
@NonNullByDefault
public class ZendureHandlerTest {

    private static final int TIMEOUT_MS = 10_000;
    private static final ThingUID THING_UID = new ThingUID(THING_TYPE_SOLARFLOW, "test");
    private static final ChannelUID LEVEL = new ChannelUID(THING_UID, GROUP_BATTERY, CHANNEL_LEVEL);
    private static final ChannelUID MIN_LEVEL = new ChannelUID(THING_UID, GROUP_SETTINGS, CHANNEL_MIN_LEVEL);
    private static final ChannelUID PACK_LEVEL = new ChannelUID(THING_UID, "pack1", CHANNEL_LEVEL);

    private final ZendureClient client = mock(ZendureClient.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private @NonNullByDefault({}) ZendureHandler handler;

    @BeforeEach
    public void setUp() {
        // Status changes are applied to the thing as the framework does it
        doAnswer(i -> {
            i.getArgument(0, Thing.class).setStatusInfo(i.getArgument(1));
            return null;
        }).when(callback).statusUpdated(any(), any());
        when(callback.createChannelBuilders(any(), eq(CHANNEL_GROUP_TYPE_PACK))).thenAnswer(i -> List.of(ChannelBuilder
                .create(new ChannelUID(i.getArgument(0, ChannelGroupUID.class), CHANNEL_LEVEL)).withLabel("Level")));
        handler = createHandler("battery.local");
    }

    @AfterEach
    public void tearDown() {
        handler.dispose();
    }

    private ZendureHandler createHandler(String hostname) {
        // Only the first poll is done by the scheduler, the tests do the others
        Thing thing = ThingBuilder.create(THING_TYPE_SOLARFLOW, THING_UID)
                .withConfiguration(new Configuration(Map.of(CONFIG_HOSTNAME, hostname, "refreshInterval", 3600)))
                .withChannel(ChannelBuilder.create(LEVEL).build()).build();
        ZendureHandler handler = new ZendureHandler(thing, client);
        handler.setCallback(callback);
        return handler;
    }

    private void initializeOnline() throws Exception {
        ZendureReportDTO report = ZendureStateConverterTest.readReport();
        when(client.getReport("battery.local", 80)).thenReturn(report);
        handler.initialize();
        verify(callback, timeout(TIMEOUT_MS)).stateUpdated(PACK_LEVEL, new QuantityType<>("41 %"));
    }

    private static ThingStatusInfo status(ThingStatus status) {
        return argThat(info -> info.getStatus() == status);
    }

    @Test
    public void reportUpdatesChannelsAndProperties() throws Exception {
        initializeOnline();

        Thing thing = handler.getThing();
        assertEquals(ThingStatus.ONLINE, thing.getStatus());
        verify(callback).stateUpdated(LEVEL, new QuantityType<>("42 %"));
        assertEquals("HOA1TEST0000001", thing.getProperties().get(Thing.PROPERTY_SERIAL_NUMBER));
        assertEquals("solarFlow2400AC", thing.getProperties().get(PROPERTY_PRODUCT));
        assertEquals(1, thing.getChannelsOfGroup("pack1").size());
        assertEquals("Pack 2 Level", thing.getChannelsOfGroup("pack2").getFirst().getLabel());
    }

    @Test
    public void packChannelsAreAddedOnlyOnce() throws Exception {
        initializeOnline();
        handler.poll();

        assertEquals(3, handler.getThing().getChannels().size());
        verify(callback, times(2)).createChannelBuilders(any(), any());
    }

    @Test
    public void lastValuesAreKeptUntilSeveralPollsFailed() throws Exception {
        initializeOnline();
        when(client.getReport(anyString(), anyInt())).thenThrow(new ZendureException("No answer"));

        for (int i = 1; i < ZendureHandler.MAX_FAILED_POLLS; i++) {
            handler.poll();
        }
        assertEquals(ThingStatus.ONLINE, handler.getThing().getStatus());
        verify(callback, never()).stateUpdated(any(), eq(UnDefType.UNDEF));

        handler.poll();
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, handler.getThing().getStatusInfo().getStatusDetail());
        verify(callback).stateUpdated(LEVEL, UnDefType.UNDEF);
        verify(callback).stateUpdated(PACK_LEVEL, UnDefType.UNDEF);
    }

    @Test
    public void recoversAfterFailure() throws Exception {
        ZendureReportDTO report = ZendureStateConverterTest.readReport();
        when(client.getReport(anyString(), anyInt())).thenThrow(new ZendureException("No answer")).thenReturn(report);

        handler.initialize();
        verify(callback, timeout(TIMEOUT_MS)).statusUpdated(any(), status(ThingStatus.OFFLINE));
        verify(callback, timeout(TIMEOUT_MS)).stateUpdated(LEVEL, UnDefType.UNDEF);

        handler.poll();
        assertEquals(ThingStatus.ONLINE, handler.getThing().getStatus());
        verify(callback).stateUpdated(LEVEL, new QuantityType<>("42 %"));
    }

    @Test
    public void resultAfterDisposeIsIgnored() throws Exception {
        initializeOnline();
        ZendureReportDTO report = ZendureStateConverterTest.readReport();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch disposed = new CountDownLatch(1);
        when(client.getReport(anyString(), anyInt())).thenAnswer(i -> {
            started.countDown();
            disposed.await(TIMEOUT_MS, TimeUnit.MILLISECONDS);
            return report;
        });
        clearInvocations(callback);

        Thread poll = new Thread(handler::poll);
        poll.setDaemon(true);
        poll.start();
        started.await(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        handler.dispose();
        disposed.countDown();
        poll.join(TIMEOUT_MS);

        assertFalse(poll.isAlive());
        verify(callback, never()).stateUpdated(any(), any());
        verify(callback, never()).statusUpdated(any(), any());
    }

    @Test
    public void refreshUsesTheLastReport() throws Exception {
        initializeOnline();
        clearInvocations(client, callback);

        handler.handleCommand(LEVEL, RefreshType.REFRESH);
        verify(callback).stateUpdated(LEVEL, new QuantityType<>("42 %"));
        verifyNoInteractions(client);
    }

    @Test
    public void commandIsWrittenAndReadBack() throws Exception {
        initializeOnline();
        clearInvocations(client);

        handler.handleCommand(MIN_LEVEL, new QuantityType<>("30 %"));
        InOrder order = inOrder(client);
        order.verify(client, timeout(TIMEOUT_MS)).writeProperties("battery.local", 80, "HOA1TEST0000001",
                Map.of("minSoc", 300));
        order.verify(client, timeout(TIMEOUT_MS)).getReport("battery.local", 80);
    }

    @Test
    public void failedCommandIsReadBack() throws Exception {
        initializeOnline();
        clearInvocations(client);
        doThrow(new ZendureException("No answer")).when(client).writeProperties(any(), anyInt(), any(), any());

        handler.handleCommand(MIN_LEVEL, new QuantityType<>("30 %"));
        verify(client, timeout(TIMEOUT_MS)).getReport("battery.local", 80);
        assertEquals(ThingStatus.ONLINE, handler.getThing().getStatus());
    }

    @Test
    public void invalidAndReadOnlyCommandsAreNotWritten() throws Exception {
        initializeOnline();

        handler.handleCommand(LEVEL, OnOffType.ON);
        handler.handleCommand(MIN_LEVEL, new QuantityType<>("90 %"));
        // The commands are processed in order, so the others are done when this one is written
        handler.handleCommand(MIN_LEVEL, new QuantityType<>("20 %"));

        verify(client, timeout(TIMEOUT_MS)).writeProperties(any(), anyInt(), any(), any());
        verify(client).writeProperties("battery.local", 80, "HOA1TEST0000001", Map.of("minSoc", 200));
    }

    @Test
    public void commandsAreNotWrittenWhileOffline() throws Exception {
        CountDownLatch commandSent = new CountDownLatch(1);
        when(client.getReport(anyString(), anyInt())).thenAnswer(i -> {
            commandSent.await(TIMEOUT_MS, TimeUnit.MILLISECONDS);
            throw new ZendureException("No answer");
        }).thenReturn(ZendureStateConverterTest.readReport());

        handler.initialize();
        handler.handleCommand(MIN_LEVEL, new QuantityType<>("30 %"));
        commandSent.countDown();
        verify(callback, timeout(TIMEOUT_MS)).stateUpdated(LEVEL, UnDefType.UNDEF);
        handler.dispose();

        verify(client, never()).writeProperties(any(), anyInt(), any(), any());
    }

    @Test
    public void missingHostnameIsAConfigurationError() {
        ZendureHandler handler = createHandler(" ");
        handler.initialize();

        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, handler.getThing().getStatusInfo().getStatusDetail());
        verifyNoInteractions(client);
    }
}
