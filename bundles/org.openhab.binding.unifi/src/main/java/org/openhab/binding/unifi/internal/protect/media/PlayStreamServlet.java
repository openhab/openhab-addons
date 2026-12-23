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
package org.openhab.binding.unifi.internal.protect.media;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.openhab.binding.unifi.internal.protect.UnifiProtectBindingConstants;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.io.rest.auth.AuthFilter;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.servlet.whiteboard.propertytypes.HttpWhiteboardServletName;
import org.osgi.service.servlet.whiteboard.propertytypes.HttpWhiteboardServletPattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.Servlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * WebRTCServlet acts as a SDP proxy for go2rtc.
 * Supports both raw SDP and base64 encoded SDP types
 *
 * @author Dan Cunningham - Initial contribution
 * @author Leo Siepel - Protect WebRTC playback
 */
@NonNullByDefault
@Component(immediate = true, service = Servlet.class)
@HttpWhiteboardServletName(PlayStreamServlet.SERVLET_NAME)
@HttpWhiteboardServletPattern({ PlayStreamServlet.PATH + "/*", PlayStreamServlet.LEGACY_PATH + "/*" })
public class PlayStreamServlet extends HttpServlet {
    // The new path under the unified binding, plus the pre-merge unifiprotect path so media URLs that
    // existing installs cached before the merge keep resolving. Both patterns map to this one
    // servlet, which the HTTP whiteboard allows (unlike registering the same class twice manually).
    public static final String PATH = "/" + UnifiProtectBindingConstants.BINDING_ID + "/media/play";
    public static final String LEGACY_PATH = "/" + UnifiProtectBindingConstants.LEGACY_BINDING_ID + "/media/play";
    static final String SERVLET_NAME = "UniFiProtectPlayStreamServlet";

    private static final long serialVersionUID = 1L;
    private final UnifiMediaService mediaService;
    private final AuthFilter authFilter;
    private final HttpClient httpClient;
    private final Logger logger = LoggerFactory.getLogger(PlayStreamServlet.class);

    @Activate
    public PlayStreamServlet(@Reference UnifiMediaService mediaService, @Reference HttpClientFactory httpClientFactory,
            @Reference AuthFilter authFilter) {
        this.mediaService = mediaService;
        this.authFilter = authFilter;
        this.httpClient = httpClientFactory.createHttpClient("unifiProtectPlay", new SslContextFactory.Client(true));
        try {
            this.httpClient.start();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to start HTTP client", e);
        }
    }

    @Deactivate
    public void deactivate() {
        try {
            httpClient.stop();
        } catch (Exception e) {
            logger.debug("Error stopping HTTP client", e);
        }
    }

    @Override
    protected void doOptions(@Nullable HttpServletRequest req, @Nullable HttpServletResponse resp) {
        if (req == null || resp == null) {
            return;
        }
        resp.setStatus(204);
    }

    @Override
    protected void doGet(@Nullable HttpServletRequest req, @Nullable HttpServletResponse resp) throws IOException {
        if (req == null || resp == null) {
            return;
        }
        resp.setStatus(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
        resp.setHeader("Allow", "POST, OPTIONS");
        resp.getOutputStream().write("Only POST is supported".getBytes(StandardCharsets.UTF_8));
        resp.getOutputStream().flush();
    }

    @Override
    protected void doPost(@Nullable HttpServletRequest req, @Nullable HttpServletResponse resp) throws IOException {
        if (req == null || resp == null) {
            return;
        }
        if (!MediaRequestAuthorization.authorize(authFilter, req, resp)) {
            return;
        }
        String pathInfo = req.getPathInfo();
        if (pathInfo == null) {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        String[] parts = pathInfo.split("\\/");
        if (parts.length < 2) {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        final String streamId = parts[1].trim();
        final String encodedId = URLEncoder.encode(streamId, StandardCharsets.UTF_8);
        String go2rtcBase = mediaService.getGo2RtcBaseForStream(streamId);
        if (go2rtcBase == null) {
            logger.debug("Unknown stream: {}", streamId);
            resp.sendError(HttpServletResponse.SC_NOT_FOUND, "Unknown stream");
            return;
        }
        // Read body
        String base64 = req.getParameter("data");
        String sdpOffer;
        boolean isFormBase64 = base64 != null;
        if (isFormBase64) {
            String decoded = new String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_8);
            sdpOffer = decoded;
        } else {
            sdpOffer = new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
        logger.trace("SDP Offer: {}", sdpOffer);
        // Forward to go2rtc as raw SDP
        final URI target = URI.create(go2rtcBase + "/api/webrtc?src=" + encodedId);
        logger.debug("Starting go2rtc stream: {}", target);
        Request reqJetty = httpClient.newRequest(target).headers(h -> h.add("Content-Type", "application/sdp"));
        reqJetty.method("POST");
        reqJetty.body(new StringRequestContent("application/sdp", sdpOffer, StandardCharsets.UTF_8));

        try {
            ContentResponse r = reqJetty.send();
            int sc = r.getStatus();
            logger.trace("Go2rtc response: {}", sc);
            // Treat 200 and 201 as success (go2rtc may use 201)
            if (sc == 200 || sc == 201) {
                String answerSdp = r.getContentAsString();
                logger.trace("Go2rtc answer SDP: {}", answerSdp);
                resp.setCharacterEncoding("UTF-8");
                if (isFormBase64) {
                    resp.setContentType("text/plain; charset=UTF-8");
                    String b64 = Base64.getEncoder().encodeToString(answerSdp.getBytes(StandardCharsets.UTF_8));
                    resp.setStatus(200);
                    resp.getWriter().write(b64);
                } else {
                    resp.setContentType("application/sdp; charset=UTF-8");
                    resp.setStatus(200);
                    resp.getWriter().write(answerSdp);
                }
            } else {
                // bad response
                resp.setStatus(sc);
                resp.setCharacterEncoding("UTF-8");
                resp.setContentType("text/plain; charset=UTF-8");
                resp.getOutputStream().write(r.getContent());
            }
        } catch (Exception e) {
            logger.debug("HTTP proxy failed", e);
            resp.sendError(500, "HTTP proxy failed");
        }
    }
}
