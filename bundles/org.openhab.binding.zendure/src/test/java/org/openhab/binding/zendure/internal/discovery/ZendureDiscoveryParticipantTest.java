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
package org.openhab.binding.zendure.internal.discovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.openhab.binding.zendure.internal.ZendureBindingConstants.THING_TYPE_SOLARFLOW;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Map;
import java.util.Objects;

import javax.jmdns.ServiceInfo;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.thing.ThingUID;

/**
 * Tests for {@link ZendureDiscoveryParticipant}.
 *
 * @author Michael Haener - Initial contribution
 */
@NonNullByDefault
public class ZendureDiscoveryParticipantTest {

    private final ZendureDiscoveryParticipant participant = new ZendureDiscoveryParticipant();

    private static ServiceInfo service(String name, String... addresses) throws UnknownHostException {
        Inet4Address[] inetAddresses = new Inet4Address[addresses.length];
        for (int i = 0; i < addresses.length; i++) {
            inetAddresses[i] = (Inet4Address) InetAddress.getByName(addresses[i]);
        }
        ServiceInfo service = mock(ServiceInfo.class);
        when(service.getName()).thenReturn(name);
        when(service.getPort()).thenReturn(80);
        when(service.getInet4Addresses()).thenReturn(inetAddresses);
        return service;
    }

    @Test
    public void discoversSolarFlow() throws UnknownHostException {
        ServiceInfo service = service("Zendure-solarFlow2400AC-HOA1TEST0000001", "192.0.2.10");
        ThingUID thingUID = new ThingUID(THING_TYPE_SOLARFLOW, "HOA1TEST0000001");

        DiscoveryResult result = Objects.requireNonNull(participant.createResult(service));

        assertEquals(thingUID, participant.getThingUID(service));
        assertEquals(thingUID, result.getThingUID());
        assertEquals("Zendure SolarFlow 2400AC", result.getLabel());
        assertEquals(Map.of("hostname", "192.0.2.10", "port", 80, "serialNumber", "HOA1TEST0000001"),
                result.getProperties());
        assertEquals("serialNumber", result.getRepresentationProperty());
    }

    @Test
    public void ignoresOtherServices() throws UnknownHostException {
        for (String name : new String[] { "", "Printer", "Zendure-smartMeter3CT-ABC123", "Zendure-solarFlow2400AC" }) {
            ServiceInfo service = service(name, "192.0.2.10");
            assertNull(participant.createResult(service), name);
            assertNull(participant.getThingUID(service), name);
        }
    }

    @Test
    public void ignoresServiceWithoutAddress() throws UnknownHostException {
        assertNull(participant.createResult(service("Zendure-solarFlow2400AC-HOA1TEST0000001")));
    }
}
