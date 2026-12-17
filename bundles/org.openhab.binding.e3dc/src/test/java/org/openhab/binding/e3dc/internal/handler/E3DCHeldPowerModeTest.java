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
package org.openhab.binding.e3dc.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.e3dc.internal.E3DCBindingConstants;
import org.openhab.binding.e3dc.internal.E3DCCommandOptionsProvider;
import org.openhab.binding.e3dc.internal.rscp.RscpValue;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Tests that a poll's repeat of a held power mode, which waits in the command queue, cannot re-force the mode
 * after a newer command has superseded it.
 *
 * <p>
 * {@code @SuppressWarnings("null")}: Mockito is not designed with null type annotations in mind.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class E3DCHeldPowerModeTest {

    private static final ThingUID BRIDGE_UID = new ThingUID(E3DCBindingConstants.THING_TYPE_BRIDGE, "device");

    /** Collects the work handed to the executor and runs it on demand, so the order is deterministic. */
    private static final class ManualExecutor implements Executor {
        private final List<Runnable> pending = new ArrayList<>();

        @Override
        public void execute(Runnable command) {
            pending.add(command);
        }

        void runAll() {
            while (!pending.isEmpty()) {
                pending.remove(0).run();
            }
        }
    }

    /** Builds a power plant handler whose bridge acknowledges every write and whose commands wait for the test. */
    private static E3DCPowerPlantHandler createHandler(E3DCBridgeHandler bridgeHandler, E3DCCommandQueue queue) {
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        Bridge bridge = BridgeBuilder.create(E3DCBindingConstants.THING_TYPE_BRIDGE, BRIDGE_UID).build();
        bridge.setHandler(bridgeHandler);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        Thing thing = ThingBuilder
                .create(E3DCBindingConstants.THING_TYPE_POWER_PLANT,
                        new ThingUID(E3DCBindingConstants.THING_TYPE_POWER_PLANT, BRIDGE_UID, "plant"))
                .withBridge(BRIDGE_UID).build();
        E3DCPowerPlantHandler handler = new E3DCPowerPlantHandler(thing, mock(E3DCCommandOptionsProvider.class), queue);
        handler.setCallback(callback);
        return handler;
    }

    @Test
    void aQueuedRepeatOfASupersededModeDoesNotReachTheDevice() throws Exception {
        ManualExecutor executor = new ManualExecutor();
        E3DCBridgeHandler bridgeHandler = mock(E3DCBridgeHandler.class);
        when(bridgeHandler.isConnected()).thenReturn(true);
        when(bridgeHandler.getRefreshIntervalSeconds()).thenReturn(60);
        when(bridgeHandler.sendRequest(any())).thenReturn(RscpValue.container(0, List.of()));
        E3DCPowerPlantHandler handler = createHandler(bridgeHandler, new E3DCCommandQueue(executor));
        assertTrue(handler.setPowerMode("discharge:1000:5"));

        // the poll submits the repeat of the held mode, which waits in the queue
        handler.onData(RscpValue.container(0, List.of()));
        // a command that supersedes the mode is applied while the repeat is still waiting
        assertTrue(handler.setPowerMode("auto"));

        executor.runAll();

        verify(bridgeHandler, times(2)).sendRequest(any());
        handler.dispose();
    }
}
