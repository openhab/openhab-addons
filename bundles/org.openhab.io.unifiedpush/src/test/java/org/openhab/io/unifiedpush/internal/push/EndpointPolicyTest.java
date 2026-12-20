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
package org.openhab.io.unifiedpush.internal.push;

import static org.junit.jupiter.api.Assertions.*;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.io.unifiedpush.internal.push.EndpointPolicy.EndpointNotAllowedException;

/**
 * Tests for {@link EndpointPolicy}.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
class EndpointPolicyTest {

    private final List<String> resolvedHosts = new ArrayList<>();

    @ParameterizedTest
    @ValueSource(strings = { "127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.178.20", "169.254.1.1", "0.0.0.0",
            "100.64.0.1", "100.127.255.254", "224.0.0.1", "::1", "fe80::1", "fd12:3456::1", "fc00::1", "::" })
    void localAddresses(String address) throws UnknownHostException {
        assertTrue(EndpointPolicy.isLocal(InetAddress.getByName(address)), address);
    }

    @ParameterizedTest
    @ValueSource(strings = { "93.184.215.14", "100.63.255.255", "100.128.0.1", "172.32.0.1", "2001:db8::1",
            "2a00:1450:4001:80b::200e" })
    void publicAddresses(String address) throws UnknownHostException {
        assertFalse(EndpointPolicy.isLocal(InetAddress.getByName(address)), address);
    }

    @ParameterizedTest
    @ValueSource(strings = { "/relative", "ftp://push.example.org/x", "http://push.example.org/x",
            "https://user:pw@push.example.org/x", "mailto:admin@example.org", "https:///nohost" })
    void invalidEndpointsAreNotAllowed(String endpoint) {
        assertThrows(EndpointNotAllowedException.class,
                () -> policy("93.184.215.14").check(URI.create(endpoint), false, false));
    }

    @Test
    void publicHttpsEndpointIsAllowed() throws Exception {
        policy("93.184.215.14").check(URI.create("https://Push.Example.org:8443/up?x=1"), false, false);
        assertEquals(List.of("Push.Example.org"), resolvedHosts);
    }

    @Test
    void httpIsAllowedWhenConfigured() throws Exception {
        policy("93.184.215.14").check(URI.create("http://push.example.org/up"), true, false);
    }

    @Test
    void hostWithAnyLocalAddressIsNotAllowed() {
        assertThrows(EndpointNotAllowedException.class, () -> policy("93.184.215.14", "192.168.1.2")
                .check(URI.create("https://rebind.example.org/up"), false, false));
    }

    @Test
    void privateEndpointIsAllowedWhenConfiguredWithoutResolving() throws Exception {
        policy("192.168.1.2").check(URI.create("http://ntfy.lan:8080/up"), true, true);
        assertTrue(resolvedHosts.isEmpty());
    }

    @Test
    void ipv6LiteralIsResolvedWithoutBrackets() throws Exception {
        EndpointPolicy policy = new EndpointPolicy(host -> {
            resolvedHosts.add(host);
            return InetAddress.getAllByName(host);
        });
        assertThrows(EndpointNotAllowedException.class,
                () -> policy.check(URI.create("https://[::1]:8443/up"), false, false));
        assertEquals(List.of("::1"), resolvedHosts);
    }

    private EndpointPolicy policy(String... addresses) {
        return new EndpointPolicy(host -> {
            resolvedHosts.add(host);
            InetAddress[] result = new InetAddress[addresses.length];
            for (int i = 0; i < addresses.length; i++) {
                result[i] = InetAddress.getByName(addresses[i]);
            }
            return result;
        });
    }
}
