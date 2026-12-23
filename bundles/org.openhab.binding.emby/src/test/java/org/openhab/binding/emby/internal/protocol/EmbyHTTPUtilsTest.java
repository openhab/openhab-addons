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
package org.openhab.binding.emby.internal.protocol;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import java.net.URI;
import java.net.URISyntaxException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class EmbyHTTPUtilsTest {

    @Test
    public void endpointUriUsesHttpByDefault() throws URISyntaxException {
        URI uri = EmbyHTTPUtils.endpointUri(false, "192.168.30.152", 8096, "/Sessions/abc/Playing/Pause");
        assertThat(uri.toString(), is("http://192.168.30.152:8096/Sessions/abc/Playing/Pause"));
    }

    @Test
    public void endpointUriUsesHttpsWhenConfigured() throws URISyntaxException {
        URI uri = EmbyHTTPUtils.endpointUri(true, "emby.local", 8920, "/Sessions/x");
        assertThat(uri.getScheme(), is("https"));
        assertThat(uri.getPort(), is(8920));
        assertThat(uri.getPath(), is("/Sessions/x"));
    }

    @Test
    public void websocketSchemeFollowsHttpsFlag() {
        assertThat(EmbyHTTPUtils.websocketScheme(false), is("ws"));
        assertThat(EmbyHTTPUtils.websocketScheme(true), is("wss"));
        assertThat(EmbyHTTPUtils.httpScheme(true), is("https"));
    }
}
