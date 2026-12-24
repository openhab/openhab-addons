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
package org.openhab.binding.immich.internal.config;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link ImmichServerConnection}.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class ImmichServerConnectionTest {

    @Test
    public void buildsUrlFromHostAndPort() {
        ImmichServerConnection connection = new ImmichServerConnection("192.168.30.153", 2283, false);
        assertThat(connection.baseUrl(), is("http://192.168.30.153:2283"));
    }

    @Test
    public void usesDefaultImmichPortWhenHttpUrlOmitsPort() {
        ImmichServerConnection connection = ImmichServerConnection.parse("http://192.168.30.153", 2283, false)
                .orElseThrow();
        assertThat(connection.host(), is("192.168.30.153"));
        assertThat(connection.port(), is(2283));
        assertThat(connection.baseUrl(), is("http://192.168.30.153:2283"));
    }

    @Test
    public void keepsExplicitPortFromUrl() {
        ImmichServerConnection connection = ImmichServerConnection.parse("http://192.168.30.153:2283", 80, false)
                .orElseThrow();
        assertThat(connection.port(), is(2283));
    }

    @Test
    public void parsesHostFieldThatIncludesAPort() {
        ImmichServerConnection connection = ImmichServerConnection.parse("192.168.30.153:2283", 80, false)
                .orElseThrow();
        assertThat(connection.host(), is("192.168.30.153"));
        assertThat(connection.port(), is(2283));
        assertThat(connection.useHttps(), is(false));
    }

    @Test
    public void parsesHttpsUrl() {
        ImmichServerConnection connection = ImmichServerConnection.parse("https://photos.example", 0, false)
                .orElseThrow();
        assertThat(connection.host(), is("photos.example"));
        assertThat(connection.port(), is(443));
        assertThat(connection.useHttps(), is(true));
        assertThat(connection.baseUrl(), is("https://photos.example:443"));
    }

    @Test
    public void migratesLegacyCombinedUrlConfig() {
        ImmichServerConfiguration config = new ImmichServerConfiguration();
        config.url = "http://192.168.30.153:2283";
        ImmichServerConnection connection = ImmichServerConnection.from(config).orElseThrow();
        assertThat(connection.host(), is("192.168.30.153"));
        assertThat(connection.port(), is(2283));
        assertThat(connection.baseUrl(), is("http://192.168.30.153:2283"));
    }
}
