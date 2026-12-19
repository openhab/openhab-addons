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
package org.openhab.persistence.rrd4j.internal.charts;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.time.ZoneId;
import java.util.Arrays;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.core.auth.AuthenticationException;
import org.openhab.core.auth.Role;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.io.rest.auth.AnonymousUserSecurityContext;
import org.openhab.core.io.rest.auth.AuthFilter;
import org.openhab.core.items.ItemNotFoundException;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.persistence.registry.PersistenceServiceConfigurationRegistry;
import org.openhab.core.ui.items.ItemUIRegistry;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.SecurityContext;

/**
 * Tests that {@link RRD4jChartServlet} only serves charts to requests with the user role.
 *
 * @author Dan Cunningham - Initial contribution
 */
@ExtendWith(MockitoExtension.class)
class RRD4jChartServletTest {

    private static final byte[] PNG_SIGNATURE = { (byte) 0x89, 'P', 'N', 'G' };
    private static final String KNOWN_ITEM = "KnownNumber";

    private @Mock ItemUIRegistry itemUIRegistry;
    private @Mock TimeZoneProvider timeZoneProvider;
    private @Mock PersistenceServiceConfigurationRegistry persistenceServiceConfigurationRegistry;
    private @Mock AuthFilter authFilter;
    private @Mock HttpServletRequest request;
    private @Mock HttpServletResponse response;
    private @Mock SecurityContext securityContext;

    private final ByteArrayOutputStream body = new ByteArrayOutputStream();
    private RRD4jChartServlet servlet;

    @BeforeEach
    void setUp() {
        servlet = new RRD4jChartServlet(itemUIRegistry, timeZoneProvider, persistenceServiceConfigurationRegistry,
                authFilter);
    }

    @Test
    void refusesRequestWithoutSecurityContext() throws Exception {
        when(authFilter.getSecurityContext(request, true)).thenReturn(null);

        assertRefused();
    }

    @Test
    void servesRequestWithImplicitUserRole() throws Exception {
        when(authFilter.getSecurityContext(request, true)).thenReturn(new AnonymousUserSecurityContext());

        assertChartServed();
    }

    @Test
    void servesRequestWithUserRoleFromToken() throws Exception {
        when(authFilter.getSecurityContext(request, true)).thenReturn(securityContext);
        when(securityContext.isUserInRole(Role.USER)).thenReturn(true);

        assertChartServed();
    }

    @Test
    void servesRequestWithAdministratorRoleOnly() throws Exception {
        when(authFilter.getSecurityContext(request, true)).thenReturn(securityContext);
        when(securityContext.isUserInRole(Role.USER)).thenReturn(false);
        when(securityContext.isUserInRole(Role.ADMIN)).thenReturn(true);

        assertChartServed();
    }

    @Test
    void refusesRequestWithoutRole() throws Exception {
        when(authFilter.getSecurityContext(request, true)).thenReturn(securityContext);

        assertRefused();
    }

    @Test
    void refusesRequestWithInvalidToken() throws Exception {
        when(authFilter.getSecurityContext(request, true)).thenThrow(new AuthenticationException("invalid"));

        assertRefused();
    }

    @Test
    void refusesRequestWithMalformedBasicCredentials() throws Exception {
        when(authFilter.getSecurityContext(request, true)).thenThrow(new IllegalArgumentException("not Base64"));

        assertRefused();
    }

    @Test
    void answersUnknownItemWithoutNamingIt() throws Exception {
        when(authFilter.getSecurityContext(request, true)).thenReturn(new AnonymousUserSecurityContext());
        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneId.of("UTC"));
        lenient().when(request.getParameter("items")).thenReturn("SecretItem");
        when(itemUIRegistry.getItem("SecretItem")).thenThrow(new ItemNotFoundException("SecretItem"));

        servlet.service(request, response);

        verify(response).sendError(HttpServletResponse.SC_NOT_FOUND);
        verify(response, never()).sendError(anyInt(), anyString());
    }

    @Test
    void answersRequestWithoutItemsWithBadRequest() throws Exception {
        when(authFilter.getSecurityContext(request, true)).thenReturn(new AnonymousUserSecurityContext());
        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneId.of("UTC"));

        servlet.service(request, response);

        verify(response).sendError(HttpServletResponse.SC_BAD_REQUEST);
        verify(response, never()).sendError(anyInt(), anyString());
    }

    private void assertRefused() throws Exception {
        servlet.service(request, response);

        verify(response).sendError(HttpServletResponse.SC_UNAUTHORIZED);
        verifyNoInteractions(itemUIRegistry, timeZoneProvider, persistenceServiceConfigurationRegistry);
        verify(request, never()).getParameter(anyString());
    }

    /**
     * Requests a chart of the Item whose database the build copies from the test resources.
     */
    private void assertChartServed() throws Exception {
        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneId.of("UTC"));
        lenient().when(request.getParameter("items")).thenReturn(KNOWN_ITEM);
        when(itemUIRegistry.getItem(KNOWN_ITEM)).thenReturn(new NumberItem(KNOWN_ITEM));
        when(response.getOutputStream()).thenReturn(new ServletOutputStream() {
            @Override
            public void write(int b) {
                body.write(b);
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setWriteListener(WriteListener writeListener) {
            }
        });

        servlet.service(request, response);

        verify(response, never()).sendError(anyInt());
        verify(response).setContentType("image/png");
        byte[] bytes = body.toByteArray();
        assertTrue(bytes.length > PNG_SIGNATURE.length, "no image was written");
        assertArrayEquals(PNG_SIGNATURE, Arrays.copyOf(bytes, PNG_SIGNATURE.length));
    }
}
