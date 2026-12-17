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
package org.openhab.binding.lutron.internal.discovery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.net.InetAddress;
import java.net.UnknownHostException;

import javax.jmdns.ServiceInfo;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.core.thing.ThingUID;

/**
 * Tests which bridge type {@link LutronMdnsBridgeDiscoveryService} proposes for each Lutron device class.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class LutronMdnsBridgeDiscoveryServiceTest {

    @ParameterizedTest
    @CsvSource({ "08040100, leapbridge", "081B0101, leapbridge", "08050100, ipbridge", "080E0401, ipbridge" })
    void deviceClassSelectsBridgeType(String devclass, String bridgeType) throws UnknownHostException {
        ServiceInfo service = mock(ServiceInfo.class);
        when(service.getPropertyString("DEVCLASS")).thenReturn(devclass);
        when(service.getInetAddresses()).thenReturn(new InetAddress[] {
                InetAddress.getByAddress("lutron-01f1529a.local", new byte[] { (byte) 192, (byte) 168, 1, 2 }) });

        assertEquals(new ThingUID("lutron", bridgeType, "01f1529a"),
                new LutronMdnsBridgeDiscoveryService().getThingUID(service));
    }
}
