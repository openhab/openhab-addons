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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.shelly.internal.manager.ShellyManagerConstants.*;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.openhab.binding.shelly.internal.manager.ShellyManagerPage.ShellyMgrResponse;
import org.openhab.core.auth.AuthenticationException;
import org.openhab.core.auth.Role;
import org.openhab.core.io.rest.auth.AuthFilter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.ws.rs.core.SecurityContext;

/**
 * Tests authentication and CSRF protection at the Shelly Manager servlet boundary.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class ShellyManagerServletTest {
    private static final String LOGIN = SHELLY_MANAGER_URI + "/login";
    private static final String ACCESS_TOKEN = "test-access-token";
    private static final int OK = HttpServletResponse.SC_OK;

    private final ShellyManager manager = mock(ShellyManager.class);
    private final AuthFilter authFilter = mock(AuthFilter.class);
    private final HttpSession session = mock(HttpSession.class);
    private final Map<String, Object> attributes = new HashMap<>();
    private final ShellyManagerServlet servlet = new ShellyManagerServlet(manager, authFilter);

    @BeforeEach
    void setUp() {
        when(session.getAttribute(anyString())).thenAnswer(call -> attributes.get(call.getArgument(0)));
        doAnswer(call -> {
            attributes.put(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(session).setAttribute(anyString(), any());
        doAnswer(call -> {
            attributes.remove(call.getArgument(0));
            return null;
        }).when(session).removeAttribute(anyString());
    }

    @Test
    void anonymousUserCanOnlyStartLogin() throws Exception {
        HttpServletResponse response = mock(HttpServletResponse.class);
        servlet.service(request("GET", SHELLY_MANAGER_URI), response);
        verify(response).sendRedirect(LOGIN);

        HttpServletResponse actionResponse = mock(HttpServletResponse.class);
        servlet.service(request("POST", SHELLY_MGR_ACTION_URI), actionResponse);
        verify(actionResponse).sendError(HttpServletResponse.SC_UNAUTHORIZED);
        verifyNoInteractions(manager);
    }

    @Test
    void loginRequiresMatchingState() throws Exception {
        beginLogin();
        HttpServletResponse response = mock(HttpServletResponse.class);
        servlet.service(loginRequest("wrong-state"), response);

        verify(response).sendError(HttpServletResponse.SC_FORBIDDEN);
        verifyNoInteractions(authFilter, manager);
    }

    @Test
    void loginRequiresAnAdministrator() throws Exception {
        mockToken(false);
        HttpServletRequest request = loginRequest(beginLogin());
        HttpServletResponse response = mock(HttpServletResponse.class);
        servlet.service(request, response);

        verify(response).sendError(HttpServletResponse.SC_FORBIDDEN);
        verify(request, never()).changeSessionId();
        verifyNoInteractions(manager);
    }

    @Test
    void administratorCanViewManagerAndExpiredTokenLosesAccess() throws Exception {
        signIn();
        when(manager.generateContent(SHELLY_MANAGER_URI, Map.of()))
                .thenReturn(new ShellyMgrResponse("csrf:" + ShellyManagerAuth.CSRF_PLACEHOLDER, OK));

        Captured view = capture(request("GET", SHELLY_MANAGER_URI));
        verify(view.response()).setStatus(OK);
        assertTrue(view.body().toString().matches("csrf:[A-Za-z0-9_-]{43}"));

        when(authFilter.getSecurityContext(ACCESS_TOKEN)).thenThrow(new AuthenticationException("Expired"));
        HttpServletResponse expired = mock(HttpServletResponse.class);
        servlet.service(request("GET", SHELLY_MANAGER_URI), expired);
        verify(expired).sendRedirect(LOGIN);
        verify(manager, times(1)).generateContent(SHELLY_MANAGER_URI, Map.of());
    }

    @Test
    void managementActionsRequirePostAndSessionCsrfToken() throws Exception {
        signIn();
        Map<String, String[]> action = Map.of(URLPARM_ACTION, new String[] { ACTION_PROTECT });
        HttpServletRequest get = request("GET", SHELLY_MGR_ACTION_URI);
        when(get.getParameterMap()).thenReturn(action);
        HttpServletResponse getResponse = mock(HttpServletResponse.class);
        servlet.service(get, getResponse);
        verify(getResponse).sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);

        HttpServletRequest post = request("POST", SHELLY_MGR_ACTION_URI);
        when(post.getParameterMap()).thenReturn(action);
        HttpServletResponse denied = mock(HttpServletResponse.class);
        servlet.service(post, denied);
        verify(denied).sendError(HttpServletResponse.SC_FORBIDDEN);
        verifyNoInteractions(manager);

        when(manager.generateContent(SHELLY_MANAGER_URI, Map.of()))
                .thenReturn(new ShellyMgrResponse(ShellyManagerAuth.CSRF_PLACEHOLDER, OK));
        String csrf = capture(request("GET", SHELLY_MANAGER_URI)).body().toString();
        when(post.getParameter(ShellyManagerAuth.CSRF_PARAMETER)).thenReturn(csrf);
        Map<String, String[]> form = new HashMap<>(action);
        form.put(ShellyManagerAuth.CSRF_PARAMETER, new String[] { csrf });
        when(post.getParameterMap()).thenReturn(form);
        when(manager.generateContent(SHELLY_MGR_ACTION_URI, action)).thenReturn(new ShellyMgrResponse("submitted", OK));

        Captured accepted = capture(post);
        assertEquals("submitted", accepted.body().toString());
        verify(manager).generateContent(SHELLY_MGR_ACTION_URI, action);
    }

    @Test
    void onlyExactOtaPathIsAvailableForDeviceDownloads() throws Exception {
        when(manager.generateContent(SHELLY_MGR_OTA_URI, Map.of()))
                .thenReturn(new ShellyMgrResponse("Invalid ticket", HttpServletResponse.SC_FORBIDDEN));
        Captured ota = capture(request("GET", SHELLY_MGR_OTA_URI));
        verify(ota.response()).setStatus(HttpServletResponse.SC_FORBIDDEN);

        HttpServletResponse other = mock(HttpServletResponse.class);
        servlet.service(request("GET", SHELLY_MGR_OTA_URI + "/other"), other);
        verify(other).sendError(HttpServletResponse.SC_UNAUTHORIZED);
        verify(manager).generateContent(SHELLY_MGR_OTA_URI, Map.of());
        verifyNoMoreInteractions(manager);
    }

    @ParameterizedTest
    @ValueSource(ints = { HttpServletResponse.SC_BAD_REQUEST, HttpServletResponse.SC_BAD_GATEWAY })
    void sendsOtaErrorStatusAndBody(int status) throws Exception {
        String errorBody = "Firmware unavailable";
        when(manager.generateContent(SHELLY_MGR_OTA_URI, Map.of()))
                .thenReturn(new ShellyMgrResponse(errorBody, status));

        Captured captured = capture(request("GET", SHELLY_MGR_OTA_URI));

        InOrder order = inOrder(captured.response());
        order.verify(captured.response()).setStatus(status);
        order.verify(captured.response()).getWriter();
        assertEquals(errorBody, captured.body().toString());
    }

    private HttpServletRequest request(String method, String path) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(method);
        when(request.getRequestURI()).thenReturn(path);
        when(request.getParameterMap()).thenReturn(Map.of());
        when(request.getSession()).thenReturn(session);
        when(request.getSession(false)).thenReturn(session);
        return request;
    }

    private String beginLogin() throws Exception {
        String page = capture(request("GET", LOGIN)).body().toString();
        var state = Pattern.compile("state: '([A-Za-z0-9_-]{43})'").matcher(page);
        assertTrue(state.find());
        return state.group(1);
    }

    private HttpServletRequest loginRequest(String state) {
        HttpServletRequest request = request("POST", LOGIN);
        when(request.getHeader("X-Shelly-Login-State")).thenReturn(state);
        when(request.getHeader("X-OPENHAB-TOKEN")).thenReturn(ACCESS_TOKEN);
        return request;
    }

    private void mockToken(boolean admin) throws AuthenticationException {
        SecurityContext context = mock(SecurityContext.class);
        when(context.getUserPrincipal()).thenReturn(() -> "test-user");
        when(context.isUserInRole(Role.ADMIN)).thenReturn(admin);
        when(authFilter.getSecurityContext(ACCESS_TOKEN)).thenReturn(context);
    }

    private void signIn() throws Exception {
        mockToken(true);
        HttpServletRequest request = loginRequest(beginLogin());
        HttpServletResponse response = mock(HttpServletResponse.class);
        servlet.service(request, response);
        verify(request).changeSessionId();
        verify(response).setStatus(HttpServletResponse.SC_NO_CONTENT);
    }

    private Captured capture(HttpServletRequest request) throws Exception {
        HttpServletResponse response = mock(HttpServletResponse.class);
        StringWriter body = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(body));
        servlet.service(request, response);
        return new Captured(response, body);
    }

    private record Captured(HttpServletResponse response, StringWriter body) {
    }
}
