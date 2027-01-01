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
package org.openhab.binding.threedprinter.internal.discovery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.threedprinter.internal.ThreedprinterBindingConstants.*;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import javax.jmdns.ServiceInfo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingRegistry;
import org.openhab.core.thing.ThingUID;

/**
 * @author Martin Grześlowski - Initial contribution
 */
class SnapmakerMDNSDiscoveryParticipantTest {
    private static final String SERVICE_TYPE = "_snapmaker._tcp.local.";
    private static final String SERIAL_NUMBER = "U1-ABC123";
    private static final String ID = "snapmaker-u1-abc123";
    private static final ThingUID UID = new ThingUID(THING_TYPE_KLIPPER, ID);

    private final ThingRegistry registry = mock(ThingRegistry.class);
    private final SnapmakerMDNSDiscoveryParticipant participant = new SnapmakerMDNSDiscoveryParticipant(registry);

    @Test
    void discoversStockU1UsingTheMoonrakerHttpPort() throws Exception {
        ServiceInfo service = announcement("Snapmaker U1", SERIAL_NUMBER, "Workshop U1", "192.0.2.21");
        DiscoveryResult result = participant.createResult(service);

        assertNotNull(result);
        assertEquals(SERVICE_TYPE, participant.getServiceType());
        assertEquals(Set.of(THING_TYPE_KLIPPER), participant.getSupportedThingTypeUIDs());
        assertEquals(UID, result.getThingUID());
        assertEquals("Workshop U1", result.getLabel());
        assertEquals("http://192.0.2.21:7125", result.getProperties().get(CONFIG_URL));
        assertEquals(PROPERTY_INSTANCE_ID, result.getRepresentationProperty());
        assertEquals(ID, result.getProperties().get(PROPERTY_INSTANCE_ID));
        assertEquals(2, result.getProperties().size());
    }

    @Test
    void keepsTheSameIdentityIfTheAddressOrNameChanges() throws Exception {
        ServiceInfo service = announcement("Snapmaker U1", "u1-abc123", "", "192.0.2.22");
        DiscoveryResult result = participant.createResult(service);

        assertNotNull(result);
        assertEquals(UID, result.getThingUID());
        assertEquals("Snapmaker U1", result.getLabel());
        assertEquals("http://192.0.2.22:7125", result.getProperties().get(CONFIG_URL));
    }

    @Test
    void leavesAnExistingThingAndItsConfigurationAlone() throws Exception {
        ServiceInfo service = announcement("Snapmaker U1", SERIAL_NUMBER, "Workshop U1", "192.0.2.22");
        when(registry.get(UID)).thenReturn(mock(Thing.class));
        assertNull(participant.createResult(service));
    }

    @Test
    void ignoresOtherServicesAndSnapmakerModels() throws Exception {
        ServiceInfo otherModel = announcement("Snapmaker 2.0", SERIAL_NUMBER, "Workshop", "192.0.2.21");
        assertNull(participant.getThingUID(otherModel));

        ServiceInfo otherService = announcement("Snapmaker U1", SERIAL_NUMBER, "Workshop U1", "192.0.2.21");
        doReturn("_moonraker._tcp.local.").when(otherService).getType();
        assertNull(participant.getThingUID(otherService));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "--", "U1:ABC", "U1.123", "U1 A" })
    void ignoresMissingOrMalformedSerialNumbers(String serialNumber) throws Exception {
        ServiceInfo service = announcement("Snapmaker U1", serialNumber, "Workshop U1", "192.0.2.21");
        assertNull(participant.getThingUID(service));
        assertNull(participant.createResult(service));
    }

    @Test
    void ignoresUnavailableOrLocalOnlyAddresses() throws Exception {
        ServiceInfo service = announcement("Snapmaker U1", SERIAL_NUMBER, "Workshop U1", "127.0.0.1");
        assertNull(participant.createResult(service));
        doReturn(new Inet4Address[0]).when(service).getInet4Addresses();
        assertNull(participant.createResult(service));
    }

    private static ServiceInfo announcement(String model, String serialNumber, String name, String address)
            throws UnknownHostException {
        Map<String, String> txt = new HashMap<>(Map.of("machine_type", model, "device_name", name));
        if (serialNumber != null) {
            txt.put("sn", serialNumber);
        }
        ServiceInfo service = spy(ServiceInfo.create(SERVICE_TYPE, "U1-instance", 1884, 0, 0, txt));
        doReturn(new Inet4Address[] { (Inet4Address) InetAddress.getByName(address) }).when(service)
                .getInet4Addresses();
        return service;
    }
}
