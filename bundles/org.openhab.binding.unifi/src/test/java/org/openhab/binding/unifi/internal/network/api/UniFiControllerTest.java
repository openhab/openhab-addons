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
package org.openhab.binding.unifi.internal.network.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpMethod;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.openhab.binding.unifi.internal.api.UniFiSession;
import org.openhab.binding.unifi.internal.network.api.dto.UniFiClient;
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
}
