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
package org.openhab.binding.mhiwfrac.internal.discovery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.mhiwfrac.internal.MhiWfracBindingConstants.*;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;

import javax.jmdns.ServiceInfo;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;

/**
 * Discovery results from mDNS announcements: thing ID from the module's MAC, address and port as configuration.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
class MhiWfracDiscoveryParticipantTest {
    private final MhiWfracDiscoveryParticipant participant = new MhiWfracDiscoveryParticipant();

    private static ServiceInfo info(@Nullable String server, String name, @Nullable String ip, int port)
            throws UnknownHostException {
        ServiceInfo info = mock();
        when(info.getServer()).thenReturn(server);
        when(info.getName()).thenReturn(name);
        when(info.getQualifiedName()).thenReturn(name + "." + MDNS_SERVICE_TYPE);
        when(info.getPort()).thenReturn(port);
        when(info.getInet4Addresses()).thenReturn(
                ip == null ? new Inet4Address[0] : new Inet4Address[] { (Inet4Address) InetAddress.getByName(ip) });
        return info;
    }

    @Test
    void resultFromAnnouncement() throws UnknownHostException {
        DiscoveryResult result = participant.createResult(info("A1B2C3D4E5F6.local.", "beaver", "192.0.2.10", 51443));

        assertNotNull(result);
        assertEquals(new ThingUID(THING_TYPE_AIRCON, "a1b2c3d4e5f6"), result.getThingUID());
        assertEquals("192.0.2.10", result.getProperties().get(CONFIG_HOST));
        assertEquals(51443, result.getProperties().get(CONFIG_PORT));
        assertEquals("a1b2c3d4e5f6", result.getProperties().get(Thing.PROPERTY_MAC_ADDRESS));
        assertEquals("@text/discovery.aircon.label [\"a1b2c3d4e5f6\"]", result.getLabel());
        assertEquals(Thing.PROPERTY_MAC_ADDRESS, result.getRepresentationProperty());
    }

    @Test
    void macFromServiceNameAndDefaultPort() throws UnknownHostException {
        DiscoveryResult result = participant.createResult(info(null, "WF-RAC a1:b2:c3:d4:e5:f6", "10.0.0.5", 0));

        assertNotNull(result);
        assertEquals("a1b2c3d4e5f6", result.getThingUID().getId());
        assertEquals(DEFAULT_PORT, result.getProperties().get(CONFIG_PORT));
    }

    @Test
    void ignoredWithoutMacOrAddress() throws UnknownHostException {
        assertNull(participant.createResult(info("living-room.local.", "beaver", "10.0.0.5", 51443)));
        assertNull(participant.createResult(info("a1b2c3d4e5f6.local.", "beaver", null, 51443)));
        // longer hex runs are not a MAC
        assertNull(participant.createResult(info("a1b2c3d4e5f600.local.", "beaver", "10.0.0.5", 51443)));
    }
}
