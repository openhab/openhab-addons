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
package org.openhab.binding.lgwebos.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.lgwebos.internal.handler.LGWebOSHandler;
import org.openhab.binding.lgwebos.internal.handler.LGWebOSTVSocket;
import org.openhab.binding.lgwebos.internal.handler.LGWebOSTVSocket.State;
import org.openhab.binding.lgwebos.internal.handler.command.ServiceCommand;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests the power channel's webOS requests and state updates.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
class PowerControlPowerTest {
    private static final String CHANNEL = LGWebOSBindingConstants.CHANNEL_POWER;
    private static final String POWER_URI = "ssap://com.webos.service.tvpower/power/getPowerState";

    private final LGWebOSHandler handler = mock(LGWebOSHandler.class);
    private final LGWebOSTVSocket socket = mock(LGWebOSTVSocket.class);
    private final PowerControlPower.ConfigProvider config = mock(PowerControlPower.ConfigProvider.class);
    private final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private final PowerControlPower power = new PowerControlPower(config, scheduler);

    @BeforeEach
    void setUp() {
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID("lgwebos:WebOSTV:test"));
        when(handler.getThing()).thenReturn(thing);
        when(handler.getSocket()).thenReturn(socket);
        when(socket.getState()).thenReturn(State.REGISTERED);
        doCallRealMethod().when(socket).subscribePowerState(any());
        doCallRealMethod().when(socket).getPowerState(any());
    }

    @Test
    void registrationAndStandbyDoNotReportOn() {
        power.refreshSubscription(CHANNEL, handler);
        power.onDeviceReady(CHANNEL, handler);
        verify(handler, never()).postUpdate(any(), any());

        ServiceCommand<?> subscription = sentCommand("subscribe");
        respond(subscription, """
                {"returnValue":true,"state":"Active Standby"}
                """);
        verify(handler).postUpdate(CHANNEL, OnOffType.OFF);

        respond(subscription, """
                {"returnValue":true,"state":"Active"}
                """);
        verify(handler).postUpdate(CHANNEL, OnOffType.ON);

        respond(subscription, """
                {"returnValue":true,"state":"Screen Off"}
                """);
        verify(handler, times(2)).postUpdate(CHANNEL, OnOffType.OFF);
    }

    @Test
    void refreshUsesTheReportedState() {
        power.onReceiveCommand(CHANNEL, handler, RefreshType.REFRESH);
        verify(handler, never()).postUpdate(any(), any());

        respond(sentCommand("request"), """
                {"returnValue":true,"state":"Suspend"}
                """);
        verify(handler).postUpdate(CHANNEL, OnOffType.OFF);
    }

    @Test
    void queriesAndReportsPowerWhileTheSocketRemainsOpenDuringShutdown() {
        LGWebOSTVSocket.ConfigProvider socketConfig = mock(LGWebOSTVSocket.ConfigProvider.class);
        when(socketConfig.getKey()).thenReturn("");
        LGWebOSTVSocket realSocket = new LGWebOSTVSocket(mock(WebSocketClient.class), socketConfig, "localhost", false,
                scheduler);
        when(handler.getSocket()).thenReturn(realSocket);
        Session session = mock(Session.class);
        realSocket.onConnect(session);
        realSocket.onMessage("""
                {"type":"hello","payload":{"deviceOS":"webOS","deviceOSVersion":"6",
                "deviceOSReleaseVersion":"6","deviceUUID":"test"}}
                """);
        int registerId = lastPacket(session).get("id").getAsInt();
        realSocket.onMessage("""
                {"type":"registered","id":%d,"payload":{"client-key":"test"}}
                """.formatted(registerId));

        power.refreshSubscription(CHANNEL, handler);
        JsonObject subscription = lastPacket(session);
        assertEquals("subscribe", subscription.get("type").getAsString());
        assertEquals(POWER_URI, subscription.get("uri").getAsString());

        doCallRealMethod().when(handler).onStateChanged(State.DISCONNECTING);
        realSocket.setListener(handler);
        power.onReceiveCommand(CHANNEL, handler, OnOffType.OFF);
        JsonObject shutdown = lastPacket(session);
        assertEquals("ssap://system/turnOff", shutdown.get("uri").getAsString());
        realSocket.onMessage("""
                {"type":"response","id":%d,"payload":{"returnValue":true}}
                """.formatted(shutdown.get("id").getAsInt()));
        assertEquals(State.DISCONNECTING, realSocket.getState());
        verify(handler).onStateChanged(State.DISCONNECTING);
        verify(handler, never()).postUpdate(any(), any());
        verify(session, never()).close();

        realSocket.onMessage("""
                {"type":"response","id":%d,"payload":{"state":"Active"}}
                """.formatted(subscription.get("id").getAsInt()));
        verify(handler).postUpdate(CHANNEL, OnOffType.ON);

        power.onReceiveCommand(CHANNEL, handler, RefreshType.REFRESH);
        JsonObject refresh = lastPacket(session);
        assertEquals("request", refresh.get("type").getAsString());
        assertEquals(POWER_URI, refresh.get("uri").getAsString());
        verify(handler, never()).postUpdate(CHANNEL, OnOffType.OFF);
        realSocket.onMessage("""
                {"type":"response","id":%d,"payload":{"state":"Active Standby"}}
                """.formatted(refresh.get("id").getAsInt()));
        verify(handler).postUpdate(CHANNEL, OnOffType.OFF);
    }

    private JsonObject lastPacket(Session session) {
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(session, atLeastOnce()).sendText(captor.capture(), any(Callback.class));
        return JsonParser.parseString(captor.getValue()).getAsJsonObject();
    }

    @Test
    void unknownMalformedAndUnsupportedStatesRemainUndefined() {
        power.refreshSubscription(CHANNEL, handler);
        ServiceCommand<?> subscription = sentCommand("subscribe");
        respond(subscription, """
                {"returnValue":true,"state":"Unrecognized"}
                """);
        respond(subscription, """
                {"returnValue":true,"state":{}}
                """);
        respond(subscription, """
                {"returnValue":false,"state":"Active"}
                """);
        subscription.processError("404 no such service or method");

        verify(handler, times(4)).postUpdate(CHANNEL, UnDefType.UNDEF);
        verify(handler, never()).postUpdate(CHANNEL, OnOffType.ON);
    }

    @Test
    void ignoresLatePowerResponseAfterDisconnect() {
        power.refreshSubscription(CHANNEL, handler);
        ServiceCommand<?> subscription = sentCommand("subscribe");

        when(socket.getState()).thenReturn(State.DISCONNECTED);
        power.onDeviceRemoved(CHANNEL, handler);
        power.removeAnySubscription(handler);
        respond(subscription, """
                {"state":"Active"}
                """);

        verify(handler).postUpdate(CHANNEL, OnOffType.OFF);
        verify(handler, never()).postUpdate(CHANNEL, OnOffType.ON);
    }

    @Test
    void onCommandAttemptsWakeOnLanWithARegisteredSocket() {
        when(config.getMacAddress()).thenReturn("00:11:22:33:44:55");
        when(config.getBroadcastAddress()).thenReturn("");

        power.onReceiveCommand(CHANNEL, handler, OnOffType.ON);

        verify(scheduler, atLeastOnce()).schedule(any(Runnable.class), anyLong(), eq(TimeUnit.MILLISECONDS));
        verify(handler, never()).postUpdate(any(), any());
    }

    private ServiceCommand<?> sentCommand(String type) {
        ArgumentCaptor<ServiceCommand<?>> captor = ArgumentCaptor.captor();
        verify(socket).sendCommand(captor.capture());
        ServiceCommand<?> command = captor.getValue();
        assertEquals(POWER_URI, command.getTarget());
        assertEquals(type, command.getType());
        return command;
    }

    private void respond(ServiceCommand<?> command, String json) {
        command.processResponse(JsonParser.parseString(json).getAsJsonObject());
    }
}
