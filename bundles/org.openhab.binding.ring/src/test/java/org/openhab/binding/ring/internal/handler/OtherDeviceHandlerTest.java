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
package org.openhab.binding.ring.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.ring.RingBindingConstants.*;

import java.util.concurrent.ScheduledFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.ring.internal.api.RingDeviceTO;
import org.openhab.binding.ring.internal.device.OtherDevice;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Tests for {@link OtherDeviceHandler}.
 *
 * @author Lukas Brinias - Initial contribution
 */
@NonNullByDefault
public class OtherDeviceHandlerTest {

    private final AccountHandler account = mock(AccountHandler.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);

    @Test
    public void intercomIsLinkedWhenTheDeviceListArrivesLate() {
        var handler = initializedHandler();
        when(account.getDevice("12345")).thenReturn(intercom());

        handler.minuteTick();

        var thing = handler.getThing();
        assertNotNull(thing.getChannel(CHANNEL_CONTROL_OPENDOOR));
        verify(callback).stateUpdated(new ChannelUID(thing.getUID(), CHANNEL_STATUS_BATTERY), new DecimalType(82));
    }

    @Test
    public void tickDoesNotRestartTheRefreshWhenDisposedMeanwhile() {
        var handler = initializedHandler();
        when(account.getDevice("12345")).thenAnswer(invocation -> {
            handler.dispose();
            return intercom();
        });

        handler.minuteTick();

        assertNull(handler.refreshJob);
    }

    private OtherDeviceHandler initializedHandler() {
        var bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(account);
        var bridgeUID = new ThingUID(BINDING_ID, "account", "home");
        when(callback.getBridge(bridgeUID)).thenReturn(bridge);

        // No id configured, only in the UID
        var type = new ThingTypeUID(BINDING_ID, "otherdevice");
        var thing = ThingBuilder.create(type, new ThingUID(type, bridgeUID, "12345")).withBridge(bridgeUID).build();
        var handler = new OtherDeviceHandler(thing, mock(TimeZoneProvider.class)) {
            @Override
            protected void startAutomaticRefresh(int refreshInterval) {
                refreshJob = mock(ScheduledFuture.class); // the test calls minuteTick() itself
            }
        };
        handler.setCallback(callback);
        handler.initialize();
        return handler;
    }

    private OtherDevice intercom() {
        var deviceTO = new RingDeviceTO();
        deviceTO.kind = "intercom_handset_audio";
        deviceTO.health.batteryPercentage = 82;
        return new OtherDevice(deviceTO);
    }
}
