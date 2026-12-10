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
package org.openhab.io.openhabcloud.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpProxy;
import org.eclipse.jetty.client.ProxyConfiguration;
import org.eclipse.jetty.client.Socks5Proxy;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.items.ItemRegistry;

/**
 * Tests how {@link CloudService} sets up the clients for the connection to the openHAB Cloud.
 *
 * @author Holger Friedrich - Initial contribution
 */
@NonNullByDefault
class CloudServiceTest {

    private static final String CLOUD_URL = "https://cloud.example.org/";

    private final WebSocketClient webSocketClient = new WebSocketClient();
    private @NonNullByDefault({}) CloudService service;

    @BeforeEach
    void setUp() {
        HttpClientFactory httpClientFactory = mock(HttpClientFactory.class);
        when(httpClientFactory.createHttpClient(anyString())).thenReturn(new HttpClient());
        WebSocketFactory webSocketFactory = mock(WebSocketFactory.class);
        when(webSocketFactory.createWebSocketClient(anyString())).thenReturn(webSocketClient);
        service = new CloudService(httpClientFactory, webSocketFactory, mock(ItemRegistry.class),
                mock(EventPublisher.class));
    }

    @Test
    void usesTheHttpProxyOfTheJvmForTheCloudUrl() {
        service.configureProxy(CLOUD_URL, proxySelector(CLOUD_URL, Proxy.Type.HTTP, "proxy.example.org", 3128));

        assertEquals(List.of("proxy.example.org:3128"), proxyAddresses());
        assertInstanceOf(HttpProxy.class, proxyConfiguration().getProxies().getFirst());
    }

    @Test
    void usesTheSocksProxyOfTheJvmForTheCloudUrl() {
        service.configureProxy(CLOUD_URL, proxySelector(CLOUD_URL, Proxy.Type.SOCKS, "socks.example.org", 1080));

        assertEquals(List.of("socks.example.org:1080"), proxyAddresses());
        assertInstanceOf(Socks5Proxy.class, proxyConfiguration().getProxies().getFirst());
    }

    @Test
    void connectsDirectlyWhenThatIsPreferredOverAProxy() {
        ProxySelector proxySelector = mock(ProxySelector.class);
        when(proxySelector.select(URI.create(CLOUD_URL))).thenReturn(List.of(Proxy.NO_PROXY,
                new Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("proxy.example.org", 3128))));

        service.configureProxy(CLOUD_URL, proxySelector);

        assertEquals(List.of(), proxyAddresses());
    }

    @Test
    void connectsDirectlyWhenNoProxyAppliesToTheCloudUrl() {
        service.configureProxy(CLOUD_URL,
                proxySelector("https://other.example.org/", Proxy.Type.HTTP, "proxy.example.org", 3128));

        assertEquals(List.of(), proxyAddresses());
    }

    @Test
    void replacesTheProxyWhenConfiguredAgain() {
        service.configureProxy(CLOUD_URL, proxySelector(CLOUD_URL, Proxy.Type.HTTP, "old.example.org", 3128));
        service.configureProxy(CLOUD_URL, proxySelector(CLOUD_URL, Proxy.Type.HTTP, "new.example.org", 8080));

        assertEquals(List.of("new.example.org:8080"), proxyAddresses());

        service.configureProxy(CLOUD_URL, null);

        assertEquals(List.of(), proxyAddresses());
    }

    @Test
    void ignoresInvalidCloudUrl() {
        service.configureProxy("not a url", proxySelector(CLOUD_URL, Proxy.Type.HTTP, "proxy.example.org", 3128));

        assertEquals(List.of(), proxyAddresses());
    }

    private ProxyConfiguration proxyConfiguration() {
        return webSocketClient.getHttpClient().getProxyConfiguration();
    }

    private List<String> proxyAddresses() {
        return proxyConfiguration().getProxies().stream()
                .map(proxy -> proxy.getAddress().getHost() + ":" + proxy.getAddress().getPort()).toList();
    }

    private static ProxySelector proxySelector(String url, Proxy.Type type, String host, int port) {
        ProxySelector proxySelector = mock(ProxySelector.class);
        when(proxySelector.select(URI.create(url)))
                .thenReturn(List.of(new Proxy(type, InetSocketAddress.createUnresolved(host, port))));
        return proxySelector;
    }
}
