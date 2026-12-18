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
package org.openhab.binding.bigassfan.internal.v3;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.net.InetAddress;
import java.net.UnknownHostException;

import javax.jmdns.ServiceInfo;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.bigassfan.internal.BigAssFanBindingConstants;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;

/**
 * Tests for {@link BigAssFanV3DiscoveryParticipant}. The TXT values were announced by a Haiku H/I series fan running
 * firmware 3.3.7.
 *
 * @author Uli Joergens - Initial contribution
 */
@NonNullByDefault
class BigAssFanV3DiscoveryParticipantTest {

    private static final String UUID = "a394b849-7001-484e-b1c4-1ae647594ea6";

    private final BigAssFanV3DiscoveryParticipant participant = new BigAssFanV3DiscoveryParticipant();

    private static ServiceInfo service(@Nullable String model, @Nullable String uuid, String... addresses)
            throws UnknownHostException {
        ServiceInfo service = mock(ServiceInfo.class);
        when(service.getPropertyString("model")).thenReturn(model);
        when(service.getPropertyString("uuid")).thenReturn(uuid);
        when(service.getPropertyString("name")).thenReturn("Salon");
        when(service.getPropertyString("api version")).thenReturn("8");
        InetAddress[] inetAddresses = new InetAddress[addresses.length];
        for (int i = 0; i < addresses.length; i++) {
            inetAddresses[i] = InetAddress.getByName(addresses[i]);
        }
        when(service.getInetAddresses()).thenReturn(inetAddresses);
        return service;
    }

    @Test
    void haikuIsDiscovered() throws UnknownHostException {
        DiscoveryResult result = participant.createResult(service("Haiku H/I Series", UUID, "192.168.1.132"));

        assertNotNull(result);
        assertEquals(new ThingUID(BigAssFanBindingConstants.THING_TYPE_FAN_V3, UUID), result.getThingUID());
        assertEquals("Salon Fan", result.getLabel());
        assertEquals("uuid", result.getRepresentationProperty());
        assertEquals("192.168.1.132", result.getProperties().get("host"));
        assertEquals(UUID, result.getProperties().get("uuid"));
        assertEquals("Haiku H/I Series", result.getProperties().get(Thing.PROPERTY_MODEL_ID));
    }

    @Test
    void i6AndEs6AreDiscovered() throws UnknownHostException {
        assertNotNull(participant.createResult(service("i6", UUID, "192.168.1.10")));
        assertNotNull(participant.createResult(service("es6", UUID, "192.168.1.10")));
    }

    @Test
    void otherApiServicesAreIgnored() throws UnknownHostException {
        assertNull(participant.createResult(service("SomePrinter", UUID, "192.168.1.10")));
        assertNull(participant.createResult(service(null, UUID, "192.168.1.10")));
    }

    @Test
    void missingOrInvalidUuidIsIgnored() throws UnknownHostException {
        assertNull(participant.createResult(service("Haiku H/I Series", null, "192.168.1.10")));
        assertNull(participant.createResult(service("Haiku H/I Series", "../../etc", "192.168.1.10")));
    }

    @Test
    void ipv4IsPreferredAndAddressIsRequired() throws UnknownHostException {
        DiscoveryResult result = participant
                .createResult(service("Haiku H/I Series", UUID, "fd00::1", "192.168.1.132"));
        assertNotNull(result);
        assertEquals("192.168.1.132", result.getProperties().get("host"));

        assertNull(participant.createResult(service("Haiku H/I Series", UUID)));
    }

    @Test
    void uuidIsNormalizedToLowerCase() throws UnknownHostException {
        ThingUID uid = participant.getThingUID(service("Haiku H/I Series", UUID.toUpperCase(), "192.168.1.10"));
        assertNotNull(uid);
        assertEquals(UUID, uid.getId());
    }
}
