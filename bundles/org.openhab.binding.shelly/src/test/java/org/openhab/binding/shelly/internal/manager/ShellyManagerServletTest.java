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
package org.openhab.binding.shelly.internal.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;
import static org.openhab.binding.shelly.internal.manager.ShellyManagerConstants.SHELLY_MGR_OTA_URI;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.openhab.binding.shelly.internal.manager.ShellyManagerPage.ShellyMgrResponse;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests the HTTP response sent by the Shelly Manager servlet.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class ShellyManagerServletTest {

    @ParameterizedTest
    @ValueSource(ints = { HttpServletResponse.SC_BAD_REQUEST, HttpServletResponse.SC_BAD_GATEWAY })
    void sendsOtaErrorStatusAndBody(int status) throws Exception {
        String errorBody = "Firmware unavailable";
        ShellyManager manager = mock(ShellyManager.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        StringWriter body = new StringWriter();
        when(request.getRequestURI()).thenReturn(SHELLY_MGR_OTA_URI);
        when(request.getParameterMap()).thenReturn(Map.of());
        when(manager.generateContent(SHELLY_MGR_OTA_URI, Map.of()))
                .thenReturn(new ShellyMgrResponse(errorBody, status));
        when(response.getWriter()).thenReturn(new PrintWriter(body));

        new ShellyManagerServlet(manager).service(request, response);

        InOrder order = inOrder(response);
        order.verify(response).setStatus(status);
        order.verify(response).getWriter();
        assertEquals(errorBody, body.toString());
    }
}
