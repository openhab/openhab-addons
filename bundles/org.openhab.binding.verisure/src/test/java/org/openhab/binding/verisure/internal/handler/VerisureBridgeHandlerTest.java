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
package org.openhab.binding.verisure.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.verisure.internal.VerisureBindingConstants;
import org.openhab.binding.verisure.internal.api.VerisureApiClient;
import org.openhab.binding.verisure.internal.api.VerisureAuthManager;
import org.openhab.binding.verisure.internal.api.VerisureAuthManager.AuthState;
import org.openhab.binding.verisure.internal.api.exception.VerisureMfaRequiredException;
import org.openhab.binding.verisure.internal.session.VerisureSession;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.storage.Storage;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;

/**
 * Unit tests for {@link VerisureBridgeHandler}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class VerisureBridgeHandlerTest {

    @Test
    void rejectsMissingCredentialsWithConfigurationError() {
        Bridge bridge = BridgeBuilder
                .create(VerisureBindingConstants.THING_TYPE_BRIDGE, new ThingUID("verisure:bridge:test"))
                .withConfiguration(new Configuration(Map.of("username", "", "password", "", "refresh", 600))).build();

        Storage<String> storage = mock(Storage.class);
        VerisureBridgeHandler handler = new VerisureBridgeHandler(bridge, mock(HttpClient.class), storage, null, null);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        handler.setCallback(callback);

        handler.initialize();

        ArgumentCaptor<ThingStatusInfo> captor = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback).statusUpdated(eq(bridge), captor.capture());
        assertEquals(ThingStatus.OFFLINE, captor.getValue().getStatus());
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, captor.getValue().getStatusDetail());
    }

    @Test
    void transitionsToConfigurationPendingWhenMfaIsRequired() throws Exception {
        Bridge bridge = BridgeBuilder
                .create(VerisureBindingConstants.THING_TYPE_BRIDGE, new ThingUID("verisure:bridge:mfa"))
                .withConfiguration(
                        new Configuration(Map.of("username", "u@example.com", "password", "secret", "refresh", 600)))
                .build();

        VerisureSession session = mock(VerisureSession.class);
        VerisureAuthManager authManager = mock(VerisureAuthManager.class);
        VerisureApiClient apiClient = mock(VerisureApiClient.class);
        when(session.getAuthManager()).thenReturn(authManager);
        when(session.getApiClient()).thenReturn(apiClient);
        when(session.getInstallations()).thenReturn(List.of());
        when(authManager.getAuthState()).thenReturn(AuthState.MFA_AWAITING_CODE);
        when(authManager.getStatusMessage()).thenReturn("Verification code sent via phone.");
        when(apiClient.getActiveServer()).thenReturn("https://automation01.verisure.com");
        doThrow(new VerisureMfaRequiredException("MFA required", false)).when(session).initialize();

        Storage<String> storage = mock(Storage.class);
        VerisureBridgeHandler handler = new VerisureBridgeHandler(bridge, mock(HttpClient.class), storage, null,
                session);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        handler.setCallback(callback);

        handler.initialize();

        verify(callback, timeout(2000).atLeastOnce()).statusUpdated(eq(bridge),
                argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                        && info.getStatusDetail() == ThingStatusDetail.CONFIGURATION_PENDING));
        verify(authManager, timeout(2000)).requestMfa("auto");
        handler.dispose();
    }

    @Test
    void goesOnlineAfterSuccessfulInitialPoll() throws Exception {
        Bridge bridge = BridgeBuilder
                .create(VerisureBindingConstants.THING_TYPE_BRIDGE, new ThingUID("verisure:bridge:ok"))
                .withConfiguration(
                        new Configuration(Map.of("username", "u@example.com", "password", "secret", "refresh", 600)))
                .build();

        VerisureSession session = mock(VerisureSession.class);
        VerisureAuthManager authManager = mock(VerisureAuthManager.class);
        VerisureApiClient apiClient = mock(VerisureApiClient.class);
        when(session.getAuthManager()).thenReturn(authManager);
        when(session.getApiClient()).thenReturn(apiClient);
        when(session.getInstallations()).thenReturn(List.of());
        when(authManager.getAuthState()).thenReturn(AuthState.AUTHENTICATED);
        when(apiClient.getActiveServer()).thenReturn("https://automation01.verisure.com");

        Storage<String> storage = mock(Storage.class);
        VerisureBridgeHandler handler = new VerisureBridgeHandler(bridge, mock(HttpClient.class), storage, null,
                session);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        handler.setCallback(callback);

        handler.initialize();

        verify(callback, timeout(2000).atLeastOnce()).statusUpdated(eq(bridge),
                argThat(info -> info.getStatus() == ThingStatus.ONLINE));
        handler.dispose();
    }

    @Test
    void computesExponentialBackoffForCommunicationErrors() {
        assertEquals(30L, VerisureBridgeHandler.computeCommErrorRetryDelaySeconds(0, 600));
        assertEquals(60L, VerisureBridgeHandler.computeCommErrorRetryDelaySeconds(1, 600));
        assertEquals(120L, VerisureBridgeHandler.computeCommErrorRetryDelaySeconds(2, 600));
        assertEquals(300L, VerisureBridgeHandler.computeCommErrorRetryDelaySeconds(3, 600));
        assertEquals(300L, VerisureBridgeHandler.computeCommErrorRetryDelaySeconds(10, 600));
        // Never slower than configured refresh interval
        assertEquals(45L, VerisureBridgeHandler.computeCommErrorRetryDelaySeconds(2, 45));
    }
}
