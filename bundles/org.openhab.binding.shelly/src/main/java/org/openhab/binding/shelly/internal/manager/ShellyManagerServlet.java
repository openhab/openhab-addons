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
import java.util.Locale;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.shelly.internal.api.ShellyApiException;
import org.openhab.binding.shelly.internal.manager.ShellyManagerPage.ShellyMgrResponse;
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
    private final String className;

    @Activate
    public ShellyManagerServlet(@Reference ShellyManager shellyManager) {
        className = getClass().getSimpleName();
        this.manager = shellyManager;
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
        String ipAddress = request.getHeader("HTTP_X_FORWARDED_FOR");
        ShellyMgrResponse output = new ShellyMgrResponse();
        PrintWriter print = null;
        OutputStream bin = null;
        try {
            if (ipAddress == null) {
                ipAddress = request.getRemoteAddr();
            }
            Map<String, String[]> parameters = request.getParameterMap();
            logger.debug("{}: {} Request from {}:{}{}?{}", className, request.getProtocol(), ipAddress,
                    request.getRemotePort(), path, parameters.toString());
            if (!path.startsWith(SERVLET_URI)) {
                logger.warn("{} received unknown request: path = {}", className, path);
                return;
            }

            output = manager.generateContent(path, parameters);
            response.setStatus(output.code);
            response.setContentType(output.mimeType);
            if ("text/html".equals(output.mimeType)) {
                // Make sure it's UTF-8 encoded
                response.setCharacterEncoding(UTF_8);
                print = response.getWriter();
                print.write((String) output.data);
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
            logger.debug("{}: Exception uri={}, parameters={}", className, path, request.getParameterMap().toString(),
                    e);
            response.setContentType("text/html");
            print = response.getWriter();
            print.write("Exception:" + e.toString() + "<br/>Check openhab.log for details."
                    + "<p/><a href=\"/shelly/manager\">Return to Overview</a>");
            logger.debug("{}: {}", className, output);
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
