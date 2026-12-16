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

package org.openhab.binding.tedee.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tedee.internal.TedeeBindingConstants;
import org.openhab.binding.tedee.internal.api.TedeeKeypad;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * Tests state updates performed by the Tedee keypad handler.
 *
 * @author Alexander Goll - Linked-lock state coverage
 */
@NonNullByDefault
class TedeeKeypadHandlerTest {

    @Test
    void shouldClearConnectedLockWhenKeypadIsUnlinked() {
        TestableTedeeKeypadHandler handler = new TestableTedeeKeypadHandler();
        TedeeKeypad keypad = new TedeeKeypad();
        keypad.isConnected = true;

        handler.updateKeypadData(keypad, null);

        assertEquals(OnOffType.ON, handler.connectedState);
        assertEquals(UnDefType.UNDEF, handler.connectedLockState);
    }

    @Test
    void shouldPublishUndefWhenConnectionAndBatteryAreUnknown() {
        TestableTedeeKeypadHandler handler = new TestableTedeeKeypadHandler();
        TedeeKeypad keypad = new TedeeKeypad();

        handler.updateKeypadData(keypad, "Front door");

        assertEquals(UnDefType.UNDEF, handler.connectedState);
        assertEquals(UnDefType.UNDEF, handler.batteryState);
        assertEquals(ThingStatus.UNKNOWN, handler.lastStatus);
    }

    @Test
    void shouldGoOnlineAndPublishBatteryWhenConnected() {
        TestableTedeeKeypadHandler handler = new TestableTedeeKeypadHandler();
        TedeeKeypad keypad = new TedeeKeypad();
        keypad.isConnected = true;
        keypad.batteryLevel = 80;

        handler.updateKeypadData(keypad, "Front door");

        assertEquals(new DecimalType(80), handler.batteryState);
        assertEquals(ThingStatus.ONLINE, handler.lastStatus);
    }

    @Test
    void shouldReportCommunicationErrorWhenDisconnected() {
        TestableTedeeKeypadHandler handler = new TestableTedeeKeypadHandler();
        TedeeKeypad keypad = new TedeeKeypad();
        keypad.isConnected = false;

        handler.updateKeypadData(keypad, null);

        assertEquals(OnOffType.OFF, handler.connectedState);
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, handler.lastDetail);
    }

    @Test
    void shouldMarkKeypadMissingFromAccountAsGone() {
        TestableTedeeKeypadHandler handler = new TestableTedeeKeypadHandler();

        handler.updateKeypadMissing();

        assertEquals(ThingStatusDetail.GONE, handler.lastDetail);
    }

    private static final class TestableTedeeKeypadHandler extends TedeeKeypadHandler {
        private State connectedState = UnDefType.UNDEF;
        private State connectedLockState = UnDefType.UNDEF;
        private State batteryState = OnOffType.OFF;
        private @Nullable ThingStatus lastStatus;
        private @Nullable ThingStatusDetail lastDetail;

        TestableTedeeKeypadHandler() {
            super(mock(Thing.class));
        }

        @Override
        protected void updateState(String channelId, State state) {
            if (TedeeBindingConstants.C_KEYPAD_CONNECTED.equals(channelId)) {
                connectedState = state;
            } else if (TedeeBindingConstants.C_KEYPAD_CONNECTED_LOCK.equals(channelId)) {
                connectedLockState = state;
            } else if (TedeeBindingConstants.C_KEYPAD_BATTERY.equals(channelId)) {
                batteryState = state;
            }
        }

        @Override
        protected void updateStatus(ThingStatusDetail detail, @Nullable String description) {
            lastDetail = detail;
        }

        @Override
        protected void updateStatus(ThingStatus status, ThingStatusDetail detail) {
        }

        @Override
        protected void updateStatus(ThingStatus status) {
            lastStatus = status;
        }
    }
}
