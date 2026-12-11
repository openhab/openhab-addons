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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.unifi.internal.protect.UnifiProtectBindingConstants;
import org.openhab.binding.unifi.internal.protect.handler.UnifiProtectCameraHandler;
import org.openhab.core.io.rest.auth.AuthFilter;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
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
 * ImageStreamServlet provides a simple image proxy for the camera snapshot image.
 *
 * @author Dan Cunningham - Initial contribution
 * @author Leo Siepel - Protect snapshots
 */
@NonNullByDefault
@Component(immediate = true, service = Servlet.class)
@HttpWhiteboardServletName(ImageServlet.SERVLET_NAME)
@HttpWhiteboardServletPattern({ ImageServlet.PATH + "/*", ImageServlet.LEGACY_PATH + "/*" })
public class ImageServlet extends HttpServlet {
    // The new path under the unified binding, plus the pre-merge unifiprotect path so snapshot URLs
    // that existing installs cached before the merge keep resolving. Both patterns map to this one
    // servlet, which the HTTP whiteboard allows (unlike registering the same class twice manually).
    public static final String PATH = "/" + UnifiProtectBindingConstants.BINDING_ID + "/media/image";
    public static final String LEGACY_PATH = "/" + UnifiProtectBindingConstants.LEGACY_BINDING_ID + "/media/image";
    static final String SERVLET_NAME = "UniFiProtectImageServlet";

    private static final long serialVersionUID = 1L;
    private final Logger logger = LoggerFactory.getLogger(ImageServlet.class);
    private final UnifiMediaService mediaService;
    private final AuthFilter authFilter;

    @Activate
    public ImageServlet(@Reference UnifiMediaService mediaService, @Reference AuthFilter authFilter) {
        this.mediaService = mediaService;
        this.authFilter = authFilter;
    }

    @Override
    protected void doGet(@Nullable HttpServletRequest req, @Nullable HttpServletResponse resp) throws IOException {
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
        String thingUID = parts[1].trim();
        UnifiProtectCameraHandler handler = mediaService.getHandler(new ThingUID(thingUID));
        if (handler == null) {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        boolean highQuality = false;
        String queryString = req.getQueryString();
        if (queryString != null && queryString.contains("quality=high")) {
            highQuality = true;
        }
        try {
            byte[] snapshot = handler.getSnapshot(highQuality);
            resp.setContentType("image/jpeg");
            resp.setContentLength(snapshot.length);
            resp.getOutputStream().write(snapshot);
            resp.getOutputStream().flush();
        } catch (Exception e) {
            logger.debug("Error getting snapshot for {}", thingUID, e);
            resp.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }
}
