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
package org.openhab.binding.roborock.internal.transport;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.roborock.internal.RoborockBindingConstants.COMMAND_GET_MAP;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.openhab.binding.roborock.internal.RoborockAccountHandler;
import org.openhab.binding.roborock.internal.util.RequestCorrelationTracker;

/**
 * @author Leo Siepel - Initial contribution
 */
class CloudMqttTransportTest {

    @Test
    void publishesDistinctMapKeysAndTracksThemBeforeSending() throws Exception {
        RequestCorrelationTracker requests = new RequestCorrelationTracker();
        RoborockAccountHandler account = mock(RoborockAccountHandler.class);
        CloudMqttTransport transport = new CloudMqttTransport(account, "device", requests, false, false, false);
        when(account.sendRPCCommand(eq(COMMAND_GET_MAP), eq("[]"), eq("device"), eq(""), any(byte[].class), anyInt()))
                .thenAnswer(invocation -> {
                    byte[] publishedKey = invocation.getArgument(4);
                    int requestId = invocation.getArgument(5);
                    assertArrayEquals(publishedKey, requests.findMapKey(requestId));
                    return requestId;
                });

        assertTrue(requests.register(COMMAND_GET_MAP, 12345));
        assertTrue(requests.register(COMMAND_GET_MAP, 12346));
        assertEquals(12345, transport.sendCommand(COMMAND_GET_MAP, "[]", 12345));
        assertEquals(12346, transport.sendCommand(COMMAND_GET_MAP, "[]", 12346));

        byte[] firstKey = requests.findMapKey(12345);
        byte[] secondKey = requests.findMapKey(12346);
        assertNotNull(firstKey);
        assertNotNull(secondKey);
        assertFalse(Arrays.equals(firstKey, secondKey));
    }

    @Test
    void skipsMapRequestWhenCorrelationNoLongerExists() throws Exception {
        RequestCorrelationTracker requests = new RequestCorrelationTracker();
        RoborockAccountHandler account = mock(RoborockAccountHandler.class);
        CloudMqttTransport transport = new CloudMqttTransport(account, "device", requests, false, false, false);

        assertEquals(-1, transport.sendCommand(COMMAND_GET_MAP, "[]", 12345));

        verifyNoInteractions(account);
    }
}
