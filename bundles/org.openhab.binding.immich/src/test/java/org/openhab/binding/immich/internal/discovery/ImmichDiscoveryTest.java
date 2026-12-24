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
package org.openhab.binding.immich.internal.discovery;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link ImmichDiscovery} helpers.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class ImmichDiscoveryTest {

    @Test
    public void recognizesWellKnownDocument() {
        assertThat(ImmichDiscovery.isWellKnownResponse("{\"api\":{\"endpoint\":\"/api\"}}"), is(true));
        assertThat(ImmichDiscovery.isWellKnownResponse("{\"api\":{}}"), is(false));
        assertThat(ImmichDiscovery.isWellKnownResponse("<html></html>"), is(false));
        assertThat(ImmichDiscovery.isWellKnownResponse(""), is(false));
    }

    @Test
    public void recognizesPingPong() {
        assertThat(ImmichDiscovery.isPingResponse("{\"res\":\"pong\"}"), is(true));
        assertThat(ImmichDiscovery.isPingResponse("{\"res\":\"PONG\"}"), is(true));
        assertThat(ImmichDiscovery.isPingResponse("{\"res\":\"ok\"}"), is(false));
    }

    @Test
    public void sanitizesThingIdsToOpenHabUidCharacters() {
        assertThat(ImmichDiscovery.sanitizeThingId("a1b2c3d4-e5f6-7890-abcd-ef1234567890"),
                is("a1b2c3d4-e5f6-7890-abcd-ef1234567890"));
        assertThat(ImmichDiscovery.sanitizeThingId("Family Album!"), is("Family_Album_"));
        assertThat(ImmichDiscovery.sanitizeThingId(""), is(""));
    }

    @Test
    public void buildsThingIdFromUrl() {
        assertThat(ImmichDiscovery.thingIdFromUrl("http://192.168.30.153:2283"), is("192_168_30_153"));
        assertThat(ImmichDiscovery.thingIdFromUrl("https://immich.example:443"), is("immich_example_443"));
        assertThat(ImmichDiscovery.thingIdFromUrl("http://immich.local"), is("immich_local"));
    }

    @Test
    public void labelsDiscoveredServers() {
        assertThat(ImmichDiscovery.labelForUrl("http://192.168.30.153:2283"), is("Immich Server (192.168.30.153)"));
        assertThat(ImmichDiscovery.labelForUrl("https://photos.example:8443"),
                is("Immich Server (photos.example:8443)"));
    }

    @Test
    public void expandsHintsToCandidateUrls() {
        assertThat(ImmichDiscovery.candidateUrlsForHint(""), empty());
        assertThat(ImmichDiscovery.candidateUrlsForHint("http://photos.example/"), contains("http://photos.example"));
        assertThat(ImmichDiscovery.candidateUrlsForHint("192.168.30.153"),
                contains("http://192.168.30.153:2283", "http://192.168.30.153", "https://192.168.30.153"));
        assertThat(ImmichDiscovery.candidateUrlsForHint("photos.example:8443"),
                contains("http://photos.example:8443", "https://photos.example:8443"));
    }
}
