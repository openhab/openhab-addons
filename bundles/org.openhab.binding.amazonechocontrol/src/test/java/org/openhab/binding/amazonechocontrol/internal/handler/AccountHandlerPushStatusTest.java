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
package org.openhab.binding.amazonechocontrol.internal.handler;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.ConnectException;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http2.api.Session;
import org.eclipse.jetty.http2.client.HTTP2Client;
import org.eclipse.jetty.util.Promise;
import org.eclipse.jetty.util.ssl.SslContextFactory.Client;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.amazonechocontrol.internal.AmazonEchoControlCommandDescriptionProvider;
import org.openhab.binding.amazonechocontrol.internal.ConnectionException;
import org.openhab.binding.amazonechocontrol.internal.connection.Connection;
import org.openhab.binding.amazonechocontrol.internal.push.PushConnection;
import org.openhab.core.storage.Storage;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

import com.google.gson.Gson;

/**
 * Tests that the status of the account shows a failed push connection.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null") // Mockito carries no null annotations
public class AccountHandlerPushStatusTest {
    private final Bridge bridge = mock(Bridge.class);
    private final HTTP2Client http2Client = mock(HTTP2Client.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final Connection connection = mock(Connection.class, RETURNS_DEEP_STUBS);

    @BeforeEach
    public void logIn() throws ConnectionException {
        when(bridge.getUID()).thenReturn(new ThingUID("amazonechocontrol", "account", "test"));
        when(connection.isLoggedIn()).thenReturn(true);
        when(connection.getRetailDomain()).thenReturn("amazon.de");
        when(connection.getAccessToken()).thenReturn("token");
        when(connection.getDeviceList()).thenReturn(List.of());
        when(connection.getWakeWords()).thenReturn(List.of());
    }

    @Test
    public void aFailedPushConnectionShowsInTheStatusOfTheOnlineAccount() {
        AccountHandler handler = createHandler();
        refuseConnects();

        handler.checkLoginAndData();
        verify(callback).statusUpdated(bridge, online(null));
        clearInvocations(callback);
        handler.checkLoginAndData();

        verify(callback).statusUpdated(bridge,
                online("@text/online.push-connection-failed [\"java.net.ConnectException: Connection refused\"]"));
    }

    @Test
    public void aNewPushConnectionForcesALoginCheck() throws ConnectionException {
        AccountHandler handler = createHandler();
        handler.checkLoginAndData();
        handler.checkLoginAndData();
        verify(connection).renewTokens();

        handler.onPushConnectionStateChange(PushConnection.State.CONNECTED);
        handler.checkLoginAndData();

        verify(connection, times(2)).renewTokens();
    }

    @SuppressWarnings("unchecked")
    private AccountHandler createHandler() {
        AccountHandler handler = new AccountHandler(bridge, mock(Storage.class), new Gson(), mock(HttpClient.class),
                http2Client, mock(AmazonEchoControlCommandDescriptionProvider.class));
        handler.setCallback(callback);
        handler.setConnection(connection);
        return handler;
    }

    private void refuseConnects() {
        doAnswer(invocation -> {
            Promise<Session> promise = invocation.getArgument(3);
            promise.failed(new ConnectException("Connection refused"));
            return null;
        }).when(http2Client).connect(nullable(Client.class), any(), any(), any());
    }

    private static ThingStatusInfo online(@Nullable String description) {
        return new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, description);
    }
}
