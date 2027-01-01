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
package org.openhab.io.mcp.internal.servlet;

import java.io.IOException;
import java.io.PrintWriter;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.auth.UserSession;
import org.openhab.io.mcp.internal.tools.McpToolUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Minimal OAuth 2.0 Dynamic Client Registration (RFC 7591) endpoint. openHAB core's
 * authorization flow treats {@code client_id == redirect_uri} as the implicit
 * registration model, so there's no real per-client state to store — we just echo
 * the caller's redirect URI back as the assigned {@code client_id}. That's enough
 * to satisfy MCP clients (Claude Desktop, ChatGPT's Connectors, mcp-remote, …) that
 * require a DCR endpoint in the AS metadata before they'll attempt the
 * authorization-code flow.
 * <p>
 * As OAuth 2.1 requires, redirect URIs must use https, or plain http to a loopback
 * address for clients running on the user's machine, without user info or fragment.
 * <p>
 * Lives under {@code /mcp/*} so it proxies cleanly via the openHAB Cloud webhook.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class OAuthRegisterServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    public static final String PATH = "/mcp/oauth/register";

    /** Real client metadata is well under 1 KB; the endpoint is unauthenticated. */
    private static final int MAX_BODY_BYTES = 8 * 1024;

    private final Logger logger = LoggerFactory.getLogger(OAuthRegisterServlet.class);

    private final ObjectMapper jackson = McpToolUtils.jackson();

    @Override
    @NonNullByDefault({})
    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String contentType = request.getContentType();
        logger.debug("OAuth DCR: POST {} Content-Type={}", request.getRequestURI(), contentType);
        if (contentType == null || !contentType.contains("application/json")) {
            writeError(response, HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE, "invalid_client_metadata",
                    "Content-Type must be application/json");
            return;
        }
        byte[] raw = McpToolUtils.readBody(request, MAX_BODY_BYTES);
        if (raw == null) {
            writeError(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "invalid_client_metadata",
                    "Request body exceeds " + MAX_BODY_BYTES + " bytes");
            return;
        }
        JsonNode body;
        try {
            body = jackson.readTree(raw);
        } catch (Exception e) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, "invalid_client_metadata",
                    "Request body is not valid JSON: " + e.getMessage());
            return;
        }

        JsonNode redirectUrisNode = body.get("redirect_uris");
        if (redirectUrisNode == null || !redirectUrisNode.isArray() || redirectUrisNode.isEmpty()) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, "invalid_redirect_uri",
                    "'redirect_uris' array is required with at least one entry");
            return;
        }

        List<String> redirectUris = new ArrayList<>();
        for (JsonNode node : redirectUrisNode) {
            if (node.isTextual()) {
                String uriStr = node.asText();
                if (!isAllowedRedirectUri(uriStr)) {
                    writeError(response, HttpServletResponse.SC_BAD_REQUEST, "invalid_redirect_uri",
                            "redirect_uri must use https, or http to a loopback address, without user info or fragment: "
                                    + uriStr);
                    return;
                }
                redirectUris.add(uriStr);
            }
        }
        if (redirectUris.isEmpty()) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, "invalid_redirect_uri",
                    "'redirect_uris' contains no valid URIs");
            return;
        }

        // openHAB core's AuthorizePageServlet requires client_id == redirect_uri, so
        // we assign client_id = first redirect_uri. All registered URIs are echoed
        // back so the client can pick whichever one fits the request.
        String clientId = redirectUris.get(0);

        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("client_id", clientId);
        doc.put("redirect_uris", redirectUris);
        doc.put("token_endpoint_auth_method", "none");
        doc.put("grant_types", List.of("authorization_code", "refresh_token"));
        doc.put("response_types", List.of("code"));
        if (body.hasNonNull("client_name")) {
            String name = body.get("client_name").asText();
            if (name.length() > 256) {
                name = name.substring(0, 256);
            }
            doc.put("client_name", name);
        }
        if (body.hasNonNull("scope")) {
            doc.put("scope", body.get("scope").asText());
        } else {
            doc.put("scope", "mcp");
        }

        logger.debug("OAuth DCR: issued client_id={} for redirect_uris={}", clientId, redirectUris);

        response.setStatus(HttpServletResponse.SC_CREATED);
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        try (PrintWriter writer = response.getWriter()) {
            jackson.writeValue(writer, doc);
        }
    }

    /**
     * The same rule as core's {@code AuthorizePageServlet.allowedExternalHost}, so a client isn't registered with a
     * redirect URI the login page would then refuse.
     */
    private static boolean isAllowedRedirectUri(String redirectUri) {
        if (redirectUri.length() > UserSession.MAX_REDIRECT_URI_LENGTH) {
            return false;
        }
        try {
            URI uri = new URI(redirectUri);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || uri.getUserInfo() != null || uri.getFragment() != null) {
                return false;
            }
            host = host.toLowerCase(Locale.ROOT);
            return "https".equalsIgnoreCase(scheme) || ("http".equalsIgnoreCase(scheme) && isLoopback(host));
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private static boolean isLoopback(String host) {
        return "localhost".equals(host) || "[::1]".equals(host) || "[0:0:0:0:0:0:0:1]".equals(host)
                || host.matches("127\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}");
    }

    private void writeError(HttpServletResponse response, int status, String errorCode, String description)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("error", errorCode);
        err.put("error_description", description);
        try (PrintWriter writer = response.getWriter()) {
            jackson.writeValue(writer, err);
        }
    }
}
