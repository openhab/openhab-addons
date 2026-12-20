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
package org.openhab.binding.miio.internal.handler;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.miio.internal.MiIoBindingConstants;
import org.openhab.binding.miio.internal.cloud.CloudConnector;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Tests the status handling of {@link MiIoCloudThingHandler}.
 *
 * @author Thomas Lauterbach - Initial contribution
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@NonNullByDefault
public class MiIoCloudThingHandlerTest {

    private @Mock @NonNullByDefault({}) Thing thing;
    private @Mock @NonNullByDefault({}) CloudConnector cloudConnector;
    private @Mock @NonNullByDefault({}) ThingHandlerCallback callback;

    private final Configuration configuration = new Configuration();
    private @NonNullByDefault({}) MiIoCloudThingHandler handler;

    @BeforeEach
    public void setUp() {
        configuration.put(MiIoBindingConstants.CONFIG_CLIENT_ID, "abcdef");
        configuration.put(MiIoBindingConstants.CONFIG_USER_ID, "123456");
        configuration.put(MiIoBindingConstants.CONFIG_SERVICE_TOKEN, "token");
        configuration.put(MiIoBindingConstants.CONFIG_SSECURITY, "ssecurity");
        when(thing.getConfiguration()).thenReturn(configuration);
        when(thing.getUID()).thenReturn(new ThingUID(MiIoBindingConstants.THING_TYPE_CLOUD, "test"));
        when(thing.getStatus()).thenReturn(ThingStatus.OFFLINE);

        handler = new MiIoCloudThingHandler(thing, cloudConnector);
        handler.setCallback(callback);
    }

    @AfterEach
    public void tearDown() {
        handler.dispose();
    }

    @Test
    public void goesOnlineWhenConnectorIsAlreadyLoggedIn() {
        // The shared connector already holds a token: isConnected(true) returns true without notifying listeners
        when(cloudConnector.isConnected(true)).thenReturn(true);
        when(cloudConnector.hasLoginToken()).thenReturn(true);

        handler.initialize();

        verify(callback, timeout(5000)).statusUpdated(eq(thing),
                argThat(status -> status.getStatus() == ThingStatus.ONLINE));
    }

    @Test
    public void staysOfflineWhenTokenWasRejectedAfterLogin() {
        // Login succeeded, but the cloud rejected the token afterwards (ACCESS_DENIED cleared it)
        when(cloudConnector.isConnected(true)).thenReturn(true);
        when(cloudConnector.hasLoginToken()).thenReturn(false);

        handler.initialize();

        verify(cloudConnector, timeout(5000)).isConnected(true);
        verify(callback, never()).statusUpdated(eq(thing), argThat(status -> status.getStatus() == ThingStatus.ONLINE));
    }

    @Test
    public void staysOfflineWhenConnectorIsNotLoggedIn() {
        when(cloudConnector.isConnected(true)).thenReturn(false);

        handler.initialize();

        verify(cloudConnector, timeout(5000)).isConnected(true);
        verify(callback, never()).statusUpdated(eq(thing), argThat(status -> status.getStatus() == ThingStatus.ONLINE));
    }
}
