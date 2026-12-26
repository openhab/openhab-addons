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
package org.openhab.binding.freeathome.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.net.InetAddress;
import java.net.URI;
import java.util.Map;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.jupnp.model.meta.DeviceDetails;
import org.jupnp.model.meta.ManufacturerDetails;
import org.jupnp.model.meta.ModelDetails;
import org.jupnp.model.meta.RemoteDevice;
import org.jupnp.model.meta.RemoteDeviceIdentity;
import org.jupnp.model.meta.RemoteService;
import org.jupnp.model.types.DeviceType;
import org.jupnp.model.types.UDN;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.thing.ThingUID;

/**
 * Tests the discovery of System Access Points, with the description that a SysAP with firmware 3.6.2 sends.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class FreeAtHomeGatewayDiscoveryParticipantTest {

    private static final String SYSAP_TYPE = "urn:busch-jaeger:device:SysAP:1";
    private static final String SUBDEVICE_TYPE = "urn:busch-jaeger-de:device:SysAPLike:1";
    private static final String SERIAL_NUMBER = "ABB700000000";
    private static final String IP_ADDRESS = "192.0.2.25";

    private final FreeAtHomeGatewayDiscoveryParticipant participant = new FreeAtHomeGatewayDiscoveryParticipant();

    @Test
    public void sysApIsFoundWithItsAddress() throws Exception {
        DiscoveryResult result = Objects.requireNonNull(participant.createResult(device(SYSAP_TYPE, SERIAL_NUMBER)));

        assertEquals(new ThingUID(FreeAtHomeBindingConstants.BRIDGE_TYPE_UID, SERIAL_NUMBER), result.getThingUID());
        assertEquals(Map.of("ipAddress", IP_ADDRESS), result.getProperties());
        assertEquals("ipAddress", result.getRepresentationProperty());
    }

    @Test
    public void otherDeviceTypeIsIgnored() throws Exception {
        assertNull(participant.createResult(device(SUBDEVICE_TYPE, SERIAL_NUMBER)));
    }

    @Test
    public void sysApWithoutSerialNumberIsIgnored() throws Exception {
        assertNull(participant.createResult(device(SYSAP_TYPE, null)));
    }

    private static RemoteDevice device(String type, @Nullable String serialNumber) throws Exception {
        RemoteDeviceIdentity identity = new RemoteDeviceIdentity(new UDN("sysap"), 1800,
                URI.create("http://" + IP_ADDRESS + ":80/sysap.upnp").toURL(), null, InetAddress.getLoopbackAddress());
        DeviceDetails details = new DeviceDetails("free@home: System-Access-Point",
                new ManufacturerDetails("Busch-Jaeger Elektro"), new ModelDetails("System Access Point"), serialNumber,
                null);
        return new RemoteDevice(identity, DeviceType.valueOf(type), details, (RemoteService) null);
    }
}
