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
package org.openhab.binding.tapocontrol.internal.devices.wifi.socket;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.openhab.binding.tapocontrol.internal.constants.TapoThingConstants.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tapocontrol.internal.constants.TapoErrorCode;
import org.openhab.binding.tapocontrol.internal.devices.bridge.TapoBridgeHandler;
import org.openhab.binding.tapocontrol.internal.helpers.TapoCredentials;
import org.openhab.binding.tapocontrol.internal.helpers.TapoErrorHandler;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Tests that configuration errors found by {@link TapoSocketHandler#initialize()} are reported as Thing status.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class TapoSocketHandlerTest {
    private static final ThingUID BRIDGE_UID = new ThingUID(BRIDGE_THING_TYPE, "account");
    private static final ThingUID THING_UID = new ThingUID(P100_THING_TYPE, "socket");

    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final List<ThingStatusInfo> statuses = new CopyOnWriteArrayList<>();
    private @Nullable TapoSocketHandler handler;

    @AfterEach
    void tearDown() {
        TapoSocketHandler handler = this.handler;
        if (handler != null) {
            handler.dispose();
        }
    }

    @Test
    void missingBridgeReportsConfigurationError() {
        initialize(null, Map.of("ipAddress", "192.168.1.50"));

        assertConfigurationError(TapoErrorCode.ERR_CONFIG_NO_BRIDGE);
    }

    @Test
    void missingCredentialsReportConfigurationError() {
        initialize(new TapoCredentials(), Map.of("ipAddress", "192.168.1.50"));

        assertConfigurationError(TapoErrorCode.ERR_CONFIG_CREDENTIALS);
    }

    @Test
    void invalidIpAddressReportsConfigurationError() {
        initialize(new TapoCredentials("user", "secret"), Map.of("ipAddress", "not-an-ip"));

        assertConfigurationError(TapoErrorCode.ERR_CONFIG_IP);
    }

    @Test
    void unknownProtocolReportsConfigurationError() {
        initialize(new TapoCredentials("user", "secret"), Map.of("ipAddress", "192.168.1.50", "protocol", "BOGUS"));

        assertConfigurationError(TapoErrorCode.ERR_CONFIG_PROTOCOL);
    }

    @Test
    void noStatusUpdateAfterDispose() {
        TapoSocketHandler handler = initialize(null, Map.of("ipAddress", "192.168.1.50"));
        handler.dispose();
        this.handler = null;
        int updatesBeforeError = statuses.size();

        handler.setError(new TapoErrorHandler(TapoErrorCode.ERR_CONFIG_IP));

        assertEquals(updatesBeforeError, statuses.size());
    }

    private TapoSocketHandler initialize(@Nullable TapoCredentials credentials, Map<String, Object> config) {
        ThingBuilder builder = ThingBuilder.create(P100_THING_TYPE, THING_UID)
                .withConfiguration(new Configuration(config));
        if (credentials != null) {
            TapoBridgeHandler bridgeHandler = mock(TapoBridgeHandler.class);
            when(bridgeHandler.getCredentials()).thenReturn(credentials);
            Bridge bridge = mock(Bridge.class);
            when(bridge.getHandler()).thenReturn(bridgeHandler);
            when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
            builder.withBridge(BRIDGE_UID);
        }
        Thing thing = builder.build();
        doAnswer(invocation -> {
            ThingStatusInfo info = invocation.getArgument(1);
            statuses.add(info);
            thing.setStatusInfo(info);
            return null;
        }).when(callback).statusUpdated(any(), any());

        TapoSocketHandler handler = new TapoSocketHandler(thing);
        this.handler = handler;
        handler.setCallback(callback);
        handler.initialize();
        return handler;
    }

    private void assertConfigurationError(TapoErrorCode expectedError) {
        assertFalse(statuses.isEmpty(), "initialize() reported no Thing status");
        ThingStatusInfo last = statuses.getLast();
        assertEquals(ThingStatus.OFFLINE, last.getStatus());
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, last.getStatusDetail());
        assertEquals(new TapoErrorHandler(expectedError).getMessage(), last.getDescription());
        TapoSocketHandler handler = this.handler;
        assertNotNull(handler);
        assertEquals(expectedError, handler.getError());
    }
}
