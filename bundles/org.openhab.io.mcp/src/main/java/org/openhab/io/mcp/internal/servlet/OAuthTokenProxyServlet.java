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
package org.openhab.io.mcp.internal.servlet;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.BytesRequestContent;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpMethod;
import org.openhab.io.mcp.internal.tools.McpToolUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Proxies POSTs to {@code /mcp/oauth/token} onto openHAB core's local
 * {@code /auth/token} endpoint. This keeps the MCP server's Cloud-webhook surface
 * to a single {@code /mcp} registration: remote MCP clients POST the OAuth
 * authorization code exchange against a path under {@code /mcp/*} instead of a
 * second hook on {@code /auth/token}.
 * <p>
 * Forwards the request body (typically form-encoded with {@code grant_type},
 * {@code code}, {@code code_verifier}, etc.) unchanged, preserves the Content-Type,
 * and sends the response body back to the caller. Bodies over
 * {@link #MAX_BODY_BYTES} are refused, as the endpoint is unauthenticated.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class OAuthTokenProxyServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    public static final String PATH = "/mcp/oauth/token";
    private static final long REQUEST_TIMEOUT_SECONDS = 30;
    private static final int MAX_BODY_BYTES = 8192;
    /** Each forwarded request holds one of openHAB's 50 HTTP threads, and anyone can send one. */
    private static final int MAX_CONCURRENT_REQUESTS = 4;

    private final Logger logger = LoggerFactory.getLogger(OAuthTokenProxyServlet.class);

    private final HttpClient httpClient;
    private final String localTokenEndpoint;
    private final Semaphore requests = new Semaphore(MAX_CONCURRENT_REQUESTS);

    public OAuthTokenProxyServlet(HttpClient httpClient, String coreBaseUrl) {
        this.httpClient = httpClient;
        String base = coreBaseUrl.endsWith("/") ? coreBaseUrl.substring(0, coreBaseUrl.length() - 1) : coreBaseUrl;
        // openHAB core's OAuth token endpoint is JAX-RS-mounted at /rest/auth/token.
        // Note: /auth/token itself is caught by AuthorizePageServlet (registered on
        // the /auth/* pattern) and would treat the request as a login form POST.
        this.localTokenEndpoint = base + "/rest/auth/token";
    }

    @Override
    @NonNullByDefault({})
    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String contentType = request.getContentType();
        if (contentType == null || !contentType.startsWith("application/x-www-form-urlencoded")) {
            response.sendError(HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE,
                    "Token endpoint requires application/x-www-form-urlencoded");
            return;
        }
        byte[] form = McpToolUtils.readBody(request, MAX_BODY_BYTES);
        if (form == null) {
            response.sendError(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "Request body too large");
            return;
        }
        if (!requests.tryAcquire()) {
            response.setHeader("Retry-After", "1");
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "Too many token requests");
            return;
        }
        logger.debug("OAuth token proxy: forwarding POST {} Content-Type={} → {}", request.getRequestURI(), contentType,
                localTokenEndpoint);
        try {
            ContentResponse resp = httpClient.newRequest(URI.create(localTokenEndpoint)).method(HttpMethod.POST)
                    .timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS).body(new BytesRequestContent(contentType, form))
                    .send();
            int status = resp.getStatus();
            logger.debug("OAuth token proxy: upstream {} {}", status, resp.getReason());
            response.setStatus(status);
            String respContentType = resp.getMediaType();
            if (respContentType != null) {
                response.setContentType(respContentType);
            }
            String encoding = resp.getEncoding();
            response.setCharacterEncoding(encoding != null ? encoding : StandardCharsets.UTF_8.name());
            byte[] body = resp.getContent();
            if (body != null) {
                response.getOutputStream().write(body);
            }
        } catch (Exception e) {
            logger.debug("OAuth token proxy failed: {}", e.getMessage(), e);
            response.sendError(HttpServletResponse.SC_BAD_GATEWAY, "Token endpoint proxy failed");
        } finally {
            requests.release();
        }
    }
}
