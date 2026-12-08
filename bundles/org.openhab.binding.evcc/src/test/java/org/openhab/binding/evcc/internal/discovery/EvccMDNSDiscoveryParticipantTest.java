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
package org.openhab.binding.evcc.internal.discovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.openhab.binding.evcc.internal.EvccBindingConstants.CONFIG_HOST;
import static org.openhab.binding.evcc.internal.EvccBindingConstants.CONFIG_PORT;
import static org.openhab.binding.evcc.internal.EvccBindingConstants.THING_TYPE_SERVER;

import javax.jmdns.ServiceInfo;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.thing.ThingUID;

/**
 * Tests for {@link EvccMDNSDiscoveryParticipant}, covering the mDNS service instance names of old and new evcc
 * versions.
 *
 * @author Michael Weger - Initial contribution
 */
@NonNullByDefault
public class EvccMDNSDiscoveryParticipantTest {

    private final EvccMDNSDiscoveryParticipant participant = new EvccMDNSDiscoveryParticipant();

    @ParameterizedTest
    @ValueSource(strings = { "evcc", "EVCC", "evcc-1a2b3c4d", "evcc-0F9E8D7C" })
    public void discoversOldAndNewInstanceNames(String name) {
        DiscoveryResult result = participant.createResult(serviceInfo(name, "evcc.local.", 7070));

        assertNotNull(result);
        assertEquals(new ThingUID(THING_TYPE_SERVER, "evcc_local"), result.getThingUID());
        assertEquals("evcc.local", result.getProperties().get(CONFIG_HOST));
        assertEquals(7070, result.getProperties().get(CONFIG_PORT));
        assertEquals(CONFIG_HOST, result.getRepresentationProperty());
    }

    @Test
    public void thingUidDoesNotDependOnInstanceName() {
        // evcc 0.318.0 changed the instance name from "evcc" to "evcc-xxxxxxxx"; the UID of the same host must stay
        ThingUID oldUid = participant.getThingUID(serviceInfo("evcc", "evcc.local.", 7070));
        ThingUID newUid = participant.getThingUID(serviceInfo("evcc-1a2b3c4d", "evcc.local.", 7070));

        assertNotNull(oldUid);
        assertEquals(oldUid, newUid);
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "evcc2", "evccx", "my-evcc", "openHAB", "evcc_1a2b3c4d" })
    public void ignoresOtherServices(String name) {
        assertNull(participant.createResult(serviceInfo(name, "evcc.local.", 7070)));
    }

    @Test
    public void ignoresServiceWithoutName() {
        assertNull(participant.getThingUID(serviceInfo(null, "evcc.local.", 7070)));
    }

    @Test
    public void ignoresServiceWithoutHostname() {
        assertNull(participant.getThingUID(serviceInfo("evcc-1a2b3c4d", null, 7070)));
    }

    @Test
    public void usesDefaultPortIfNoneIsAdvertised() {
        DiscoveryResult result = participant.createResult(serviceInfo("evcc-1a2b3c4d", "evcc.local.", 0));

        assertNotNull(result);
        assertEquals(7070, result.getProperties().get(CONFIG_PORT));
    }

    private static ServiceInfo serviceInfo(@Nullable String name, @Nullable String server, int port) {
        ServiceInfo serviceInfo = mock(ServiceInfo.class);
        when(serviceInfo.getName()).thenReturn(name);
        when(serviceInfo.getServer()).thenReturn(server);
        when(serviceInfo.getPort()).thenReturn(port);
        return serviceInfo;
    }
}
