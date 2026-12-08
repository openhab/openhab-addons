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

import static org.openhab.binding.shelly.internal.manager.ShellyManagerConstants.*;
import static org.openhab.binding.shelly.internal.util.ShellyUtils.getString;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.shelly.internal.api.ShellyApiException;
import org.openhab.binding.shelly.internal.manager.ShellyManagerPage.ShellyMgrResponse;
import org.openhab.core.io.rest.auth.AuthFilter;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.servlet.whiteboard.propertytypes.HttpWhiteboardServletName;
import org.osgi.service.servlet.whiteboard.propertytypes.HttpWhiteboardServletPattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.Servlet;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * {@link ShellyManagerServlet} implements the Shelly Manager - a simple device overview/management
 *
 * @author Markus Michels - Initial contribution
 * @author Leo Siepel - Require administrator authorization
 */
@NonNullByDefault
@Component(service = Servlet.class, configurationPolicy = ConfigurationPolicy.OPTIONAL)
@HttpWhiteboardServletName(ShellyManagerServlet.SERVLET_URI)
@HttpWhiteboardServletPattern(ShellyManagerServlet.SERVLET_URI + "/*")
public class ShellyManagerServlet extends HttpServlet {
    private static final long serialVersionUID = 1393403713585449126L;
    private final Logger logger = LoggerFactory.getLogger(ShellyManagerServlet.class);

    public static final String SERVLET_URI = SHELLY_MANAGER_URI;
    private final ShellyManager manager;
    private final ShellyManagerAuth auth;
    private final String className;

    @Activate
    public ShellyManagerServlet(@Reference ShellyManager shellyManager, @Reference AuthFilter authFilter) {
        className = getClass().getSimpleName();
        this.manager = shellyManager;
        this.auth = new ShellyManagerAuth(authFilter);
        logger.debug("{} started", className);
    }

    @Deactivate
    protected void deactivate() {
        logger.debug("{} stopped", className);
    }

    @Override
    protected void service(@Nullable HttpServletRequest request, @Nullable HttpServletResponse response)
            throws ServletException, IOException, IllegalArgumentException {
        if ((request == null) || (response == null)) {
            logger.debug("request or resp must not be null!");
            return;
        }

        String path = getString(request.getRequestURI()).toLowerCase(Locale.ROOT);
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Frame-Options", "SAMEORIGIN");
        if (ShellyManagerAuth.LOGIN_URI.equals(path)) {
            auth.handleLogin(request, response);
            return;
        }

        boolean get = "GET".equals(request.getMethod());
        boolean post = "POST".equals(request.getMethod());
        if (!get && !post) {
            response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
            return;
        }

        String csrfToken = "";
        Map<String, String[]> parameters;
        if (SHELLY_MGR_OTA_URI.equals(path)) {
            // Devices can redeem a firmware ticket issued by an authenticated manager action.
            if (!get) {
                response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
                return;
            }
            parameters = request.getParameterMap();
        } else {
            String token = auth.csrfToken(request);
            if (token == null) {
                if (get && (SERVLET_URI.equals(path) || (SERVLET_URI + "/").equals(path))) {
                    response.sendRedirect(ShellyManagerAuth.LOGIN_URI);
                } else {
                    response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
                }
                return;
            }
            csrfToken = token;
            parameters = request.getParameterMap();
            if (get && (parameters.containsKey(URLPARM_ACTION) || parameters.containsKey(URLPARM_UPDATE))) {
                response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
                return;
            }
            if (post) {
                if (!token.equals(request.getParameter(ShellyManagerAuth.CSRF_PARAMETER))) {
                    response.sendError(HttpServletResponse.SC_FORBIDDEN);
                    return;
                }
                parameters = new HashMap<>(parameters);
                parameters.remove(ShellyManagerAuth.CSRF_PARAMETER);
            }
        }

        PrintWriter print = null;
        OutputStream bin = null;
        try {
            ShellyMgrResponse output = manager.generateContent(path, parameters);
            response.setStatus(output.code);
            response.setContentType(output.mimeType);
            if ("text/html".equals(output.mimeType)) {
                // Make sure it's UTF-8 encoded
                response.setCharacterEncoding(UTF_8);
                print = response.getWriter();
                print.write(getString((String) output.data).replace(ShellyManagerAuth.CSRF_PLACEHOLDER, csrfToken));
            } else {
                // binary data
                byte[] data = (byte[]) output.data;
                if (data != null) {
                    response.setContentLength(data.length);
                    bin = response.getOutputStream();
                    bin.write(data, 0, data.length);
                }
            }
        } catch (ShellyApiException | RuntimeException e) {
            logger.debug("{}: Request failed for {} ({})", className, path, e.getClass().getSimpleName());
            response.setContentType("text/html");
            print = response.getWriter();
            print.write("Shelly Manager could not complete the request."
                    + "<p/><a href=\"/shelly/manager\">Return to Overview</a>");
            response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        } finally {
            if (print != null) {
                print.close();
            }
            if (bin != null) {
                bin.close();
            }
        }
    }
}
