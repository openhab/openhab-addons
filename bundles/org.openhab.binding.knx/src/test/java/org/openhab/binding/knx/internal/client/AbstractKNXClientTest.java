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
package org.openhab.binding.knx.internal.client;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.openhab.binding.knx.internal.handler.KNXBridgeBaseThingHandler.CommandExtensionData;
import org.openhab.binding.knx.internal.monitor.ConnectionKind;
import org.openhab.binding.knx.internal.monitor.TelegramMonitor;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.util.HexUtils;

import io.calimero.FrameEvent;
import io.calimero.KNXException;
import io.calimero.cemi.CEMIFactory;
import io.calimero.link.KNXNetworkLink;
import io.calimero.secure.Security;

/**
 * Tests for {@link AbstractKNXClient}.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
class AbstractKNXClientTest {

    private static class FailTwiceClient extends AbstractKNXClient {
        private int attempts;

        FailTwiceClient(ScheduledExecutorService scheduler, StatusUpdateCallback callback) {
            super(60, new ThingUID("knx:ip:test"), 2, 50, 3, scheduler, new CommandExtensionData(new TreeMap<>()),
                    new TelegramMonitor(), Security.newSecurity(), () -> null, callback);
        }

        @Override
        protected void pauseBeforeConnecting() {
        }

        @Override
        protected ConnectionKind connectionKind() {
            return ConnectionKind.TUNNEL;
        }

        @Override
        protected KNXNetworkLink establishConnection() throws KNXException {
            switch (attempts++) {
                case 0:
                    throw new KNXException("gateway not reachable");
                case 1:
                    throw new IllegalStateException("no usable network interface");
                default:
                    return new DummyKNXNetworkLink();
            }
        }
    }

    private static class ConnectedClient extends AbstractKNXClient {
        ConnectedClient(CommandExtensionData commandExtensionData) {
            super(0, new ThingUID("knx:ip:test"), 2, 50, 3, mock(ScheduledExecutorService.class), commandExtensionData,
                    Security.newSecurity(), mock(StatusUpdateCallback.class));
        }

        @Override
        protected KNXNetworkLink establishConnection() throws KNXException {
            return new DummyKNXNetworkLink();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { //
            "2900BCE0110108010000", // group address, payload of 1 byte
            "290410020000BCE011010801", // group address, frame ends before the length of the payload
            "2904100200003CE01101080100", // extended frame to group address, empty payload
            "2904100200003CE01101000000", // extended frame as broadcast, empty payload
            "290610053000132900FD800FA0" // frame ends before the destination address
    })
    void indicationIgnoresFramesWithoutServiceCode(String frame) throws KNXException {
        CommandExtensionData commandExtensionData = new CommandExtensionData(new TreeMap<>());
        ConnectedClient client = new ConnectedClient(commandExtensionData);

        // Calimero removes a listener which throws an exception
        assertDoesNotThrow(() -> client.indication(createFrameEvent(frame)));
        assertTrue(commandExtensionData.unknownGA().isEmpty());
    }

    @Test
    void indicationRecordsSecureFrameWithoutGroupKey() throws KNXException {
        CommandExtensionData commandExtensionData = new CommandExtensionData(new TreeMap<>());
        ConnectedClient client = new ConnectedClient(commandExtensionData);

        client.indication(createFrameEvent("2900BCE011010801" + "0E" + "03F1" + "10000000000001AA01020304" + "05"));

        assertEquals(1, commandExtensionData.unknownGA().size());
        assertTrue(commandExtensionData.unknownGA().keySet().iterator().next().contains("missing group key"));
    }

    private FrameEvent createFrameEvent(String frame) throws KNXException {
        byte[] data = HexUtils.hexToBytes(frame);
        return new FrameEvent(this, CEMIFactory.create(data, 0, data.length));
    }

    @Test
    void scheduledRetryReconnectsAfterUnexpectedRuntimeException() throws Exception {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        doReturn(mock(ScheduledFuture.class)).when(scheduler).schedule(ArgumentMatchers.<Callable<Boolean>> any(),
                anyLong(), any(TimeUnit.class));
        StatusUpdateCallback callback = mock(StatusUpdateCallback.class);
        FailTwiceClient client = new FailTwiceClient(scheduler, callback);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Callable<Boolean>> retry = ArgumentCaptor.forClass(Callable.class);

        // the checked failure leaves a retry in connectJob
        client.initialize();
        verify(scheduler).schedule(retry.capture(), anyLong(), eq(TimeUnit.SECONDS));

        // the retry runs into the runtime exception and has to schedule the next attempt itself
        assertFalse(retry.getValue().call());
        verify(scheduler, times(2)).schedule(retry.capture(), anyLong(), eq(TimeUnit.SECONDS));

        assertTrue(retry.getValue().call());
        verify(callback).updateStatus(ThingStatus.ONLINE);
        assertTrue(client.isConnected());
        client.dispose();
    }
}
