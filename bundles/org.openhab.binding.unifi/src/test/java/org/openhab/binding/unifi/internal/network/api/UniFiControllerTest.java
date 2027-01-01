/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.unifi.internal.network.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.lang.reflect.Array;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpMethod;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.openhab.binding.unifi.internal.api.UniFiException.AuthState;
import org.openhab.binding.unifi.internal.api.UniFiSession;
import org.openhab.binding.unifi.internal.network.api.cache.UniFiControllerCache;
import org.openhab.binding.unifi.internal.network.api.dto.UniFiClient;
import org.openhab.binding.unifi.internal.network.api.dto.UniFiDevice;
import org.openhab.binding.unifi.internal.network.api.dto.UniFiPortTable;
import org.openhab.binding.unifi.internal.network.api.dto.UniFiPortTuple;
import org.openhab.binding.unifi.internal.network.api.dto.UniFiSite;

/**
 * Tests that requests the controller answers with a server error are retried once, but only when they do not change
 * state on the controller.
 *
 * @author Arne Seime - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("rawtypes")
public class UniFiControllerTest {

    private final UniFiController controller = new UniFiController(mock(HttpClient.class), mock(UniFiSession.class),
            true, 5);

    private UniFiClient[] connectedClients = {};
    private UniFiClient[] knownClients = {};

    @Test
    public void getRequestIsRetriedAfterServerError() throws UniFiException {
        try (MockedConstruction<UniFiControllerRequest> requests = mockConstruction(UniFiControllerRequest.class,
                (request, context) -> {
                    when(request.getMethod())
                            .thenReturn((HttpMethod) Objects.requireNonNull(context.arguments().get(4)));
                    when(request.execute()).thenThrow(new UniFiServerException(500)).thenReturn(new UniFiSite[0]);
                })) {
            assertDoesNotThrow(controller::refresh);

            verify(requests.constructed().getFirst(), times(2)).execute();
        }
    }

    @Test
    public void repeatedServerErrorIsThrown() throws UniFiException {
        try (MockedConstruction<UniFiControllerRequest> requests = mockConstruction(UniFiControllerRequest.class,
                (request, context) -> {
                    when(request.getMethod())
                            .thenReturn((HttpMethod) Objects.requireNonNull(context.arguments().get(4)));
                    when(request.execute()).thenThrow(new UniFiServerException(500));
                })) {
            UniFiServerException e = assertThrows(UniFiServerException.class, controller::refresh);

            assertEquals(500, e.getStatus());
            verify(requests.constructed().getFirst(), times(2)).execute();
        }
    }

    @Test
    public void commandIsNotRetriedAfterServerError() throws UniFiException {
        UniFiClient client = mock(UniFiClient.class);
        UniFiSite site = mock(UniFiSite.class);
        when(client.getSite()).thenReturn(site);
        when(site.getName()).thenReturn("default");
        when(client.getMac()).thenReturn("aa:bb:cc:dd:ee:ff");
        try (MockedConstruction<UniFiControllerRequest> requests = mockConstruction(UniFiControllerRequest.class,
                (request, context) -> {
                    when(request.getMethod())
                            .thenReturn((HttpMethod) Objects.requireNonNull(context.arguments().get(4)));
                    when(request.execute()).thenThrow(new UniFiServerException(500));
                })) {
            assertThrows(UniFiServerException.class, () -> controller.block(client, true));

            assertEquals(HttpMethod.POST, requests.constructed().getFirst().getMethod());
            verify(requests.constructed().getFirst(), times(1)).execute();
        }
    }

    @Test
    public void failedRefreshKeepsTheLastCompleteCache() throws UniFiException {
        UniFiSite site = mock(UniFiSite.class);
        when(site.getId()).thenReturn("site1");
        when(site.getName()).thenReturn("default");
        UniFiClient client = mock(UniFiClient.class);
        when(client.getId()).thenReturn("client1");
        when(client.getMac()).thenReturn("aa:bb:cc:dd:ee:ff");
        AtomicBoolean failClients = new AtomicBoolean();
        try (MockedConstruction<UniFiControllerRequest> requests = mockConstruction(UniFiControllerRequest.class,
                (request, context) -> {
                    Class<?> type = (Class<?>) Objects.requireNonNull(context.arguments().getFirst());
                    when(request.getMethod())
                            .thenReturn((HttpMethod) Objects.requireNonNull(context.arguments().get(4)));
                    if (type == UniFiSite[].class) {
                        when(request.execute()).thenReturn(new UniFiSite[] { site });
                    } else if (type == UniFiClient[].class) {
                        if (failClients.get()) {
                            when(request.execute()).thenThrow(new UniFiServerException(500));
                        } else {
                            when(request.execute()).thenReturn(new UniFiClient[] { client });
                        }
                    } else {
                        when(request.execute()).thenReturn(Array.newInstance(type.getComponentType(), 0));
                    }
                })) {
            controller.refresh();
            UniFiControllerCache complete = controller.getCache();
            assertNotNull(complete.getClient("client1"));

            // the client list fails after the sites were requested again
            failClients.set(true);
            assertThrows(UniFiServerException.class, controller::refresh);

            assertSame(complete, controller.getCache());
            assertNotNull(controller.getCache().getSite("site1"));
            assertSame(client, controller.getCache().getClient("client1"));
        }
    }

    @Test
    public void disconnectedClientIsStillFoundByItsIpAddress() throws UniFiException {
        UniFiClient connected = client("client1", "aa:bb:cc:dd:ee:01", "192.168.0.28", null, null);
        // the controller returns known clients without their IP address
        UniFiClient known = client("client1", "aa:bb:cc:dd:ee:01", null, null, null);
        try (MockedConstruction<UniFiControllerRequest> requests = mockClientRequests()) {
            refreshWith(List.of(connected), List.of(known));
            assertSame(connected, controller.getCache().getClient("192.168.0.28"));

            refreshWith(List.of(), List.of(known));
            assertSame(known, controller.getCache().getClient("192.168.0.28"));

            // also after more than one refresh without the client
            refreshWith(List.of(), List.of(known));
            assertSame(known, controller.getCache().getClient("192.168.0.28"));
        }
    }

    @Test
    public void connectedClientWithoutIpAddressIsStillFoundByItsLastOne() throws UniFiException {
        UniFiClient withIp = client("client1", "aa:bb:cc:dd:ee:01", "192.168.0.28", null, null);
        UniFiClient withoutIp = client("client1", "aa:bb:cc:dd:ee:01", null, null, null);
        try (MockedConstruction<UniFiControllerRequest> requests = mockClientRequests()) {
            refreshWith(List.of(withIp), List.of());
            refreshWith(List.of(withoutIp), List.of());

            assertSame(withoutIp, controller.getCache().getClient("192.168.0.28"));
        }
    }

    @Test
    public void clientIsNotFoundByAnIpAddressItNoLongerHas() throws UniFiException {
        UniFiClient before = client("client1", "aa:bb:cc:dd:ee:01", "192.168.0.28", null, null);
        UniFiClient after = client("client1", "aa:bb:cc:dd:ee:01", "192.168.0.31", null, null);
        try (MockedConstruction<UniFiControllerRequest> requests = mockClientRequests()) {
            refreshWith(List.of(before), List.of());
            refreshWith(List.of(after), List.of());

            assertNull(controller.getCache().getClient("192.168.0.28"));
            assertSame(after, controller.getCache().getClient("192.168.0.31"));
        }
    }

    @Test
    public void ipAddressRefersToTheClientThatTookItOver() throws UniFiException {
        UniFiClient first = client("client1", "aa:bb:cc:dd:ee:01", "192.168.0.28", null, null);
        UniFiClient firstKnown = client("client1", "aa:bb:cc:dd:ee:01", null, null, null);
        UniFiClient second = client("client2", "aa:bb:cc:dd:ee:02", "192.168.0.28", null, null);
        try (MockedConstruction<UniFiControllerRequest> requests = mockClientRequests()) {
            refreshWith(List.of(first), List.of(firstKnown));
            refreshWith(List.of(second), List.of(firstKnown));

            assertSame(second, controller.getCache().getClient("192.168.0.28"));
        }
    }

    @Test
    public void formerHostnameDoesNotHideTheClientWithThatName() throws UniFiException {
        UniFiClient replaced = client("client1", "aa:bb:cc:dd:ee:01", "192.168.0.28", "phone", null);
        UniFiClient replacement = client("client2", "aa:bb:cc:dd:ee:02", "192.168.0.29", "other", "phone");
        try (MockedConstruction<UniFiControllerRequest> requests = mockClientRequests()) {
            refreshWith(List.of(replaced), List.of());
            refreshWith(List.of(replacement), List.of());

            assertSame(replacement, controller.getCache().getClient("phone"));
        }
    }

    @Test
    public void disconnectedClientWithANewIdIsFoundByItsMacAddress() throws UniFiException {
        UniFiClient connected = client("client1", "aa:bb:cc:dd:ee:01", "192.168.0.28", null, null);
        UniFiClient addedAgain = client("client2", "aa:bb:cc:dd:ee:01", null, null, null);
        try (MockedConstruction<UniFiControllerRequest> requests = mockClientRequests()) {
            refreshWith(List.of(connected), List.of());
            refreshWith(List.of(), List.of(addedAgain));

            assertSame(addedAgain, controller.getCache().getClient("aa:bb:cc:dd:ee:01"));
        }
    }

    private void refreshWith(List<UniFiClient> connected, List<UniFiClient> known) throws UniFiException {
        connectedClients = connected.toArray(UniFiClient[]::new);
        knownClients = known.toArray(UniFiClient[]::new);
        controller.refresh();
    }

    private static UniFiClient client(String id, String mac, @Nullable String ip, @Nullable String hostname,
            @Nullable String name) {
        UniFiClient client = mock(UniFiClient.class);
        when(client.getId()).thenReturn(id);
        when(client.getMac()).thenReturn(mac);
        when(client.getIp()).thenReturn(ip);
        when(client.getHostname()).thenReturn(hostname);
        when(client.getName()).thenReturn(name);
        return client;
    }

    /**
     * Mocks a controller with one site that returns {@link #connectedClients} and {@link #knownClients}.
     */
    private MockedConstruction<UniFiControllerRequest> mockClientRequests() {
        UniFiSite site = mock(UniFiSite.class);
        when(site.getId()).thenReturn("site1");
        when(site.getName()).thenReturn("default");
        return mockConstruction(UniFiControllerRequest.class, (request, context) -> {
            Class<?> type = (Class<?>) Objects.requireNonNull(context.arguments().getFirst());
            AtomicReference<String> path = new AtomicReference<>("");
            doAnswer(invocation -> {
                path.set(invocation.getArgument(0));
                return null;
            }).when(request).setAPIPath(anyString());
            when(request.execute()).thenAnswer(invocation -> {
                if (type == UniFiSite[].class) {
                    return new UniFiSite[] { site };
                } else if (path.get().endsWith("/stat/sta")) {
                    return connectedClients;
                } else if (path.get().endsWith("/stat/alluser")) {
                    return knownClients;
                }
                return Array.newInstance(type.getComponentType(), 0);
            });
        });
    }

    @Test
    public void portDataIsKeptWhenARefreshOmitsIt() throws UniFiException {
        UniFiSite site = mock(UniFiSite.class);
        when(site.getId()).thenReturn("site1");
        when(site.getName()).thenReturn("default");
        UniFiPortTable port = mock(UniFiPortTable.class);
        when(port.getPortIdx()).thenReturn(1);
        UniFiDevice withPorts = mock(UniFiDevice.class);
        when(withPorts.getId()).thenReturn("device1");
        when(withPorts.getMac()).thenReturn("aa:bb:cc:dd:ee:01");
        when(withPorts.getPortTable()).thenReturn(new UniFiPortTable[] { port });
        UniFiDevice withoutPorts = mock(UniFiDevice.class);
        when(withoutPorts.getId()).thenReturn("device1");
        when(withoutPorts.getMac()).thenReturn("aa:bb:cc:dd:ee:01");
        AtomicReference<UniFiDevice> device = new AtomicReference<>(withPorts);
        try (MockedConstruction<UniFiControllerRequest> requests = mockConstruction(UniFiControllerRequest.class,
                (request, context) -> {
                    Class<?> type = (Class<?>) Objects.requireNonNull(context.arguments().getFirst());
                    when(request.getMethod())
                            .thenReturn((HttpMethod) Objects.requireNonNull(context.arguments().get(4)));
                    if (type == UniFiSite[].class) {
                        when(request.execute()).thenReturn(new UniFiSite[] { site });
                    } else if (type == UniFiDevice[].class) {
                        when(request.execute()).thenReturn(new UniFiDevice[] { device.get() });
                    } else {
                        when(request.execute()).thenReturn(Array.newInstance(type.getComponentType(), 0));
                    }
                })) {
            controller.refresh();
            UniFiControllerCache first = controller.getCache();
            assertSame(port, first.getSwitchPorts("aa:bb:cc:dd:ee:01").getPort(1).getTable());

            // the controller does not always return the port table
            device.set(withoutPorts);
            controller.refresh();

            assertNotSame(first, controller.getCache());
            UniFiPortTuple kept = controller.getCache().getSwitchPorts("aa:bb:cc:dd:ee:01").getPort(1);
            assertSame(port, kept.getTable());
            // the kept data refers to the device of this refresh, which refers to this cache, not to the previous one
            assertSame(withoutPorts, kept.getDevice());
        }
    }

    @Test
    public void rejectedLoginAfterExpiredSessionIsInvalidCredentials() throws UniFiException {
        UniFiSession session = mock(UniFiSession.class);
        when(session.reauthenticate()).thenReturn(CompletableFuture.failedFuture(
                new org.openhab.binding.unifi.internal.api.UniFiException("rejected", AuthState.REJECTED)));
        UniFiController rejectingController = new UniFiController(mock(HttpClient.class), session, true, 5);
        try (MockedConstruction<UniFiControllerRequest> requests = mockConstruction(UniFiControllerRequest.class,
                (request, context) -> {
                    when(request.getMethod())
                            .thenReturn((HttpMethod) Objects.requireNonNull(context.arguments().get(4)));
                    when(request.execute()).thenThrow(new UniFiExpiredSessionException("expired"));
                })) {
            assertThrows(UniFiInvalidCredentialsException.class, rejectingController::refresh);
        }
    }
}
