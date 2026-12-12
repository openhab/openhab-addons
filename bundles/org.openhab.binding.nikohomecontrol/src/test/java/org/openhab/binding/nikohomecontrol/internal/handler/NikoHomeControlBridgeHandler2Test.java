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
package org.openhab.binding.nikohomecontrol.internal.handler;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.openhab.binding.nikohomecontrol.internal.NikoHomeControlBindingConstants.BRIDGEII_THING_TYPE;

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.junit.jupiter.api.Test;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.net.NetworkAddressService;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;

/**
 * Tests the http client lifecycle of {@link NikoHomeControlBridgeHandler2}.
 *
 * @author Holger Friedrich - Initial contribution
 */
@NonNullByDefault
class NikoHomeControlBridgeHandler2Test {

    @Test
    void disposeStopsHttpClientCreatedByInitialize() throws Exception {
        HttpClient firstClient = mock(HttpClient.class);
        HttpClient secondClient = mock(HttpClient.class);
        HttpClientFactory httpClientFactory = mock(HttpClientFactory.class);
        when(httpClientFactory.createHttpClient(anyString(), any(SslContextFactory.Client.class)))
                .thenReturn(firstClient, secondClient);

        Bridge bridge = BridgeBuilder.create(BRIDGEII_THING_TYPE, "controller").withConfiguration(
                new Configuration(Map.of("addr", "127.0.0.1", "port", 8884, "refresh", 0, "password", "not-a-jwt")))
                .build();
        NikoHomeControlBridgeHandler2 handler = new NikoHomeControlBridgeHandler2(bridge,
                mock(NetworkAddressService.class), mock(TimeZoneProvider.class), httpClientFactory);
        handler.setCallback(mock(ThingHandlerCallback.class));

        handler.initialize();
        handler.dispose();
        verify(firstClient).stop();

        // a re-initialization creates a new client, which must be stopped as well
        handler.initialize();
        handler.dispose();
        verify(secondClient).stop();
    }
}
