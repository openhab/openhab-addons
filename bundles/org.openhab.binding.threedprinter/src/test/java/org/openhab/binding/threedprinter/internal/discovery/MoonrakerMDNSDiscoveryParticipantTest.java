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
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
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
class MoonrakerMDNSDiscoveryParticipantTest {
    private static final String SERVICE_TYPE = "_moonraker._tcp.local.";
    private static final String ID = "7ba46b35514c4039991c0733422822bf";
    private static final ThingUID UID = new ThingUID(THING_TYPE_KLIPPER, ID);
    private final ThingRegistry registry = mock(ThingRegistry.class);
    private final MoonrakerMDNSDiscoveryParticipant participant = new MoonrakerMDNSDiscoveryParticipant(registry);

    @Test
    void discoversThePrinterWithItsAdvertisedPortAndEncodedPrefix() throws Exception {
        ServiceInfo service = announcement();
        when(service.getInet4Addresses()).thenReturn(ipv4("192.0.2.21"));
        when(service.getPropertyBytes("route_prefix"))
                .thenReturn("/print%20farm/unit-one/".getBytes(StandardCharsets.UTF_8));
        DiscoveryResult result = participant.createResult(service);

        assertNotNull(result);
        assertEquals(Set.of(THING_TYPE_KLIPPER), participant.getSupportedThingTypeUIDs());
        assertEquals(SERVICE_TYPE, participant.getServiceType());
        assertEquals(UID, result.getThingUID());
        assertEquals("Moonraker @ workshop", result.getLabel());
        assertEquals("http://192.0.2.21:7126/print%20farm/unit-one", result.getProperties().get(CONFIG_URL));
        assertEquals(PROPERTY_INSTANCE_ID, result.getRepresentationProperty());
        assertEquals(ID, result.getProperties().get(PROPERTY_INSTANCE_ID));
        assertEquals(2, result.getProperties().size());
    }

    @Test
    void treatsEmptyJmDnsTxtEntriesAsHttpWithNoPrefix() throws Exception {
        ServiceInfo service = spy(ServiceInfo.create(SERVICE_TYPE, "Moonraker @ workshop", 7125, 0, 0,
                Map.of("uuid", ID, "https_port", "", "route_prefix", "")));
        doReturn(ipv4("192.0.2.21")).when(service).getInet4Addresses();

        DiscoveryResult result = participant.createResult(service);

        assertNotNull(result);
        assertEquals("http://192.0.2.21:7125", result.getProperties().get(CONFIG_URL));
    }

    @Test
    void prefersAdvertisedHttpsAndUsesTheDnsNameForCertificateValidation() {
        ServiceInfo service = announcement();
        when(service.getPropertyBytes("https_port")).thenReturn("7130".getBytes(StandardCharsets.UTF_8));
        when(service.getServer()).thenReturn("workshop.local.");
        DiscoveryResult result = participant.createResult(service);
        assertNotNull(result);
        assertEquals("https://workshop.local:7130", result.getProperties().get(CONFIG_URL));
    }

    @Test
    void fallsBackToAnIpv6Address() throws Exception {
        ServiceInfo service = announcement();
        when(service.getInet4Addresses()).thenReturn(ipv4("127.0.0.1"));
        when(service.getInet6Addresses())
                .thenReturn(new Inet6Address[] { (Inet6Address) InetAddress.getByName("fe80::1"),
                        (Inet6Address) InetAddress.getByName("2001:db8::11") });
        DiscoveryResult result = participant.createResult(service);
        assertNotNull(result);
        assertEquals("http://[2001:db8:0:0:0:0:0:11]:7126", result.getProperties().get(CONFIG_URL));
    }

    @Test
    void deduplicatesAChangedAddressAndKeepsSeparateInstancesOnTheSameHost() throws Exception {
        ServiceInfo original = announcement();
        when(original.getInet4Addresses()).thenReturn(ipv4("192.0.2.21"));
        ServiceInfo changed = announcement();
        when(changed.getInet4Addresses()).thenReturn(ipv4("192.0.2.22"));
        when(changed.getName()).thenReturn("Renamed host");
        when(changed.getPropertyString("uuid")).thenReturn("7BA46B35-514C-4039-991C-0733422822BF");
        assertEquals(participant.getThingUID(original), participant.getThingUID(changed));
        when(changed.getPropertyString("uuid")).thenReturn("d67300e9cbb54c0f945c3f56aa147037");
        when(changed.getInet4Addresses()).thenReturn(ipv4("192.0.2.21"));
        assertNotEquals(participant.getThingUID(original), participant.getThingUID(changed));
    }

    @Test
    void leavesTheUrlOfAnExistingThingAlone() throws Exception {
        ServiceInfo service = announcement();
        when(service.getInet4Addresses()).thenReturn(ipv4("192.0.2.99"));
        when(registry.get(UID)).thenReturn(mock(Thing.class));
        assertNull(participant.createResult(service));
        assertEquals(UID, participant.getThingUID(service));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "printer.local", "7ba46b35514c4039991c0733422822b", "7ba46b35-514c-4039-991c" })
    void ignoresMissingOrMalformedInstanceIds(String id) {
        ServiceInfo service = announcement();
        when(service.getPropertyString("uuid")).thenReturn(id);
        assertNull(participant.getThingUID(service));
        assertNull(participant.createResult(service));
    }

    @ParameterizedTest
    @ValueSource(strings = { "print", "//other.local/test", "/printing?mode=x", "/printing#section", "/percent%xx" })
    void ignoresMalformedPrefixes(String prefix) throws Exception {
        ServiceInfo service = announcement();
        when(service.getInet4Addresses()).thenReturn(ipv4("192.0.2.21"));
        when(service.getPropertyBytes("route_prefix")).thenReturn(prefix.getBytes(StandardCharsets.UTF_8));
        assertNull(participant.createResult(service));
    }

    @Test
    void ignoresOtherServicesAndIncompleteAddresses() throws Exception {
        ServiceInfo service = announcement();
        assertNull(participant.createResult(service));

        when(service.getInet4Addresses()).thenReturn(ipv4("192.0.2.21"));
        when(service.getPort()).thenReturn(0);
        assertNull(participant.createResult(service));

        when(service.getType()).thenReturn("_ipp._tcp.local.");
        assertNull(participant.getThingUID(service));
    }

    @ParameterizedTest
    @ValueSource(strings = { "invalid", "true", "0", "65536" })
    void ignoresAnInvalidHttpsPort(String port) throws Exception {
        ServiceInfo service = announcement();
        when(service.getInet4Addresses()).thenReturn(ipv4("192.0.2.21"));
        when(service.getPropertyBytes("https_port")).thenReturn(port.getBytes(StandardCharsets.UTF_8));
        assertNull(participant.createResult(service));
    }

    private static ServiceInfo announcement() {
        ServiceInfo service = mock(ServiceInfo.class);
        when(service.getType()).thenReturn(SERVICE_TYPE);
        when(service.getName()).thenReturn("Moonraker @ workshop");
        when(service.getPropertyString("uuid")).thenReturn(ID);
        when(service.getPort()).thenReturn(7126);
        when(service.getInet4Addresses()).thenReturn(new Inet4Address[0]);
        when(service.getInet6Addresses()).thenReturn(new Inet6Address[0]);
        return service;
    }

    private static Inet4Address[] ipv4(String address) throws UnknownHostException {
        return new Inet4Address[] { (Inet4Address) InetAddress.getByName(address) };
    }
}
