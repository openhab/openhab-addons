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
package org.openhab.binding.dahuadoor.internal.media;

import static org.openhab.binding.dahuadoor.internal.DahuaDoorBindingConstants.SIP_CONTROL_SERVLET_PATH;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Dictionary;
import java.util.Hashtable;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.dahuadoor.internal.DahuaDoorBaseHandler;
import org.openhab.binding.dahuadoor.internal.DahuaDoorHandlerFactory;
import org.openhab.core.io.rest.auth.AuthFilter;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.servlet.whiteboard.HttpWhiteboardConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.Servlet;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Servlet for SIP call control endpoints.
 *
 * Endpoints:
 * - GET /dahuadoor/sip/assign-client?thing={thingUid}
 * - GET /dahuadoor/sip/state?thing={thingUid}
 * - POST /dahuadoor/sip/answer?thing={thingUid}
 * - POST /dahuadoor/sip/hangup?thing={thingUid}
 *
 * @author Sven Schad - Initial contribution
 * @author Leo Siepel - Apply openHAB API Security
 */
@NonNullByDefault
public class SipCallControlServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private static final Logger LOGGER = LoggerFactory.getLogger(SipCallControlServlet.class);

    private final BundleContext bundleContext;
    private final DahuaDoorHandlerFactory handlerFactory;
    private final AuthFilter authFilter;
    private @Nullable ServiceRegistration<Servlet> registration;

    public SipCallControlServlet(BundleContext bundleContext, DahuaDoorHandlerFactory handlerFactory,
            AuthFilter authFilter) {
        this.bundleContext = bundleContext;
        this.handlerFactory = handlerFactory;
        this.authFilter = authFilter;
    }

    public void activate() {
        Dictionary<String, Object> props = new Hashtable<>();
        props.put(HttpWhiteboardConstants.HTTP_WHITEBOARD_SERVLET_NAME, SIP_CONTROL_SERVLET_PATH);
        props.put(HttpWhiteboardConstants.HTTP_WHITEBOARD_SERVLET_PATTERN,
                new String[] { SIP_CONTROL_SERVLET_PATH, SIP_CONTROL_SERVLET_PATH + "/*" });
        try {
            registration = bundleContext.registerService(Servlet.class, this, props);
            LOGGER.debug("SipCallControlServlet registered at {}", SIP_CONTROL_SERVLET_PATH);
        } catch (IllegalStateException e) {
            LOGGER.error("Failed to register SipCallControlServlet: {}", e.getMessage(), e);
        }
    }

    public void deactivate() {
        ServiceRegistration<Servlet> localRegistration = registration;
        registration = null;
        if (localRegistration != null) {
            try {
                localRegistration.unregister();
                LOGGER.debug("SipCallControlServlet unregistered");
            } catch (IllegalStateException e) {
                LOGGER.trace("SipCallControlServlet was not registered: {}", e.getMessage());
            }
        }
    }

    @Override
    @NonNullByDefault({})
    protected void doGet(@Nullable HttpServletRequest req, @Nullable HttpServletResponse resp) throws IOException {
        if (req == null || resp == null) {
            return;
        }
        if (!MediaRequestAuthorization.authorize(authFilter, req, resp)) {
            return;
        }
        addCorsHeaders(resp);

        String action = getAction(req);
        DahuaDoorBaseHandler handler = resolveHandler(req, resp);
        if (handler == null) {
            return;
        }

        String sessionId = req.getSession().getId();

        if ("assign-client".equals(action)) {
            @Nullable
            String clientId = handler.assignClientForSession(sessionId);
            if (clientId == null) {
                resp.sendError(HttpServletResponse.SC_CONFLICT, "No free outgoing SIP client available");
                return;
            }
            String callState = handler.getSipCallStateForSession(sessionId);
            @Nullable
            String webRtcUrl = handler.getWebRtcUrlForClientId(clientId);
            writeJson(resp, HttpServletResponse.SC_OK,
                    "{\"clientId\":\"" + escapeJson(clientId) + "\",\"callState\":\"" + escapeJson(callState)
                            + "\",\"webrtcUrl\":\"" + escapeJson(webRtcUrl != null ? webRtcUrl : "") + "\"}");
            return;
        }

        if ("state".equals(action)) {
            @Nullable
            String clientId = handler.getAssignedClientForSession(sessionId);
            if (clientId == null) {
                clientId = handler.assignClientForSession(sessionId);
            }
            if (clientId == null) {
                resp.sendError(HttpServletResponse.SC_CONFLICT, "No free outgoing SIP client available");
                return;
            }
            String callState = handler.getSipCallStateForSession(sessionId);
            @Nullable
            String caller = handler.getSipCallerForSession(sessionId);
            String callerValue = caller != null ? caller : "";
            @Nullable
            SipBackchannelSession session = handler.getSipBackchannelSessionForSession(sessionId);

            StringBuilder json = new StringBuilder(384);
            json.append("{\"clientId\":\"").append(escapeJson(clientId)).append("\",\"callState\":\"")
                    .append(escapeJson(callState)).append("\",\"caller\":\"").append(escapeJson(callerValue))
                    .append("\"");
            if (session != null) {
                json.append(",\"session\":{\"sessionId\":\"").append(escapeJson(session.getSessionId()))
                        .append("\",\"clientId\":\"").append(escapeJson(session.getClientId()))
                        .append("\",\"thingUid\":\"").append(escapeJson(session.getThingUid()))
                        .append("\",\"callerId\":\"").append(escapeJson(session.getCallerId()))
                        .append("\",\"callState\":\"").append(escapeJson(session.getCallState())).append("\"");
                @Nullable
                String inviteSdp = session.getInviteSdp();
                if (inviteSdp != null) {
                    json.append(",\"inviteSdp\":\"").append(escapeJson(inviteSdp)).append("\"");
                }
                json.append(",\"createdAtMs\":").append(session.getCreatedAtMs()).append(",\"updatedAtMs\":")
                        .append(session.getUpdatedAtMs()).append("}");
            }
            json.append('}');

            writeJson(resp, HttpServletResponse.SC_OK, json.toString());
            return;
        }

        resp.sendError(HttpServletResponse.SC_NOT_FOUND, "Unknown SIP control endpoint");
    }

    @Override
    @NonNullByDefault({})
    protected void doPost(@Nullable HttpServletRequest req, @Nullable HttpServletResponse resp) throws IOException {
        if (req == null || resp == null) {
            return;
        }
        if (!MediaRequestAuthorization.authorize(authFilter, req, resp)) {
            return;
        }
        addCorsHeaders(resp);

        String action = getAction(req);
        DahuaDoorBaseHandler handler = resolveHandler(req, resp);
        if (handler == null) {
            return;
        }

        String sessionId = req.getSession().getId();

        if ("answer".equals(action)) {
            @Nullable
            String clientId = handler.assignClientForSession(sessionId);
            if (clientId == null) {
                resp.sendError(HttpServletResponse.SC_CONFLICT, "No free outgoing SIP client available");
                return;
            }
            boolean success = handler.answerSipCallForSession(sessionId);
            String callState = handler.getSipCallStateForSession(sessionId);
            writeJson(resp, success ? HttpServletResponse.SC_OK : HttpServletResponse.SC_CONFLICT,
                    "{\"success\":" + success + ",\"clientId\":\"" + escapeJson(clientId) + "\",\"callState\":\""
                            + escapeJson(callState) + "\"}");
            return;
        }

        if ("hangup".equals(action)) {
            @Nullable
            String clientId = handler.assignClientForSession(sessionId);
            if (clientId == null) {
                resp.sendError(HttpServletResponse.SC_CONFLICT, "No free outgoing SIP client available");
                return;
            }
            boolean success = handler.hangupSipCallForSession(sessionId);
            String callState = handler.getSipCallStateForSession(sessionId);
            writeJson(resp, success ? HttpServletResponse.SC_OK : HttpServletResponse.SC_CONFLICT,
                    "{\"success\":" + success + ",\"clientId\":\"" + escapeJson(clientId) + "\",\"callState\":\""
                            + escapeJson(callState) + "\"}");
            return;
        }

        if ("call".equals(action)) {
            String target = req.getParameter("target");
            if (target == null || target.isBlank()) {
                resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Missing parameter: target");
                return;
            }
            if (!target.matches("^[a-zA-Z0-9.#%_\\-]{1,64}$")) {
                resp.sendError(HttpServletResponse.SC_BAD_REQUEST,
                        "Invalid target format (allowed: [a-zA-Z0-9.#%_-]{1,64})");
                return;
            }

            DahuaDoorBaseHandler.OutgoingCallResult result = handler.startOutgoingCallForSession(sessionId, target);
            @Nullable
            String resultClientId = result.clientId();
            if (resultClientId == null) {
                resp.sendError(HttpServletResponse.SC_CONFLICT, "No free outgoing SIP client available");
                return;
            }
            writeJson(resp, result.success() ? HttpServletResponse.SC_OK : HttpServletResponse.SC_CONFLICT,
                    "{\"success\":" + result.success() + ",\"clientId\":\"" + escapeJson(resultClientId)
                            + "\",\"callState\":\"" + escapeJson(result.callState()) + "\"}");
            return;
        }

        resp.sendError(HttpServletResponse.SC_NOT_FOUND, "Unknown SIP control endpoint");
    }

    @Override
    @NonNullByDefault({})
    protected void doOptions(@Nullable HttpServletRequest req, @Nullable HttpServletResponse resp)
            throws ServletException, IOException {
        if (resp == null) {
            return;
        }
        addCorsHeaders(resp);
        resp.setStatus(HttpServletResponse.SC_OK);
    }

    private static String getAction(HttpServletRequest req) {
        String pathInfo = req.getPathInfo();
        if (pathInfo == null || pathInfo.isBlank() || "/".equals(pathInfo)) {
            return "";
        }
        return pathInfo.startsWith("/") ? pathInfo.substring(1) : pathInfo;
    }

    private @Nullable DahuaDoorBaseHandler resolveHandler(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String thingUid = req.getParameter("thing");
        if (thingUid == null || thingUid.isBlank()) {
            resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Missing thing parameter");
            return null;
        }

        try {
            new org.openhab.core.thing.ThingUID(thingUid);
        } catch (IllegalArgumentException e) {
            resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid thing UID format: " + thingUid);
            return null;
        }
        DahuaDoorBaseHandler handler = handlerFactory.getDahuaHandler(thingUid);
        if (handler == null) {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND, "Thing not found or not initialized: " + thingUid);
            return null;
        }
        return handler;
    }

    private static void writeJson(HttpServletResponse resp, int status, String body) throws IOException {
        resp.setStatus(status);
        resp.setContentType("application/json");
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        resp.getWriter().write(body);
    }

    private static String escapeJson(String text) {
        StringBuilder escaped = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            switch (ch) {
                case '\\':
                    escaped.append("\\\\");
                    break;
                case '"':
                    escaped.append("\\\"");
                    break;
                case '\b':
                    escaped.append("\\b");
                    break;
                case '\f':
                    escaped.append("\\f");
                    break;
                case '\n':
                    escaped.append("\\n");
                    break;
                case '\r':
                    escaped.append("\\r");
                    break;
                case '\t':
                    escaped.append("\\t");
                    break;
                default:
                    if (ch < 0x20) {
                        escaped.append(String.format("\\u%04x", (int) ch));
                    } else {
                        escaped.append(ch);
                    }
                    break;
            }
        }
        return escaped.toString();
    }

    private static void addCorsHeaders(HttpServletResponse resp) {
        resp.setHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        resp.setHeader("Access-Control-Allow-Headers", "Content-Type");
    }
}
