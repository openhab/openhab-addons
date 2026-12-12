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
package org.openhab.binding.verisure.internal.web;

import static org.openhab.binding.verisure.internal.VerisureBindingConstants.VERISURE_SERVLET_ALIAS;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.handler.VerisureBridgeHandler;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.servlet.whiteboard.HttpWhiteboardConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.Servlet;

/**
 * OSGi service that tracks active {@link VerisureBridgeHandler} instances and registers the
 * interactive MFA web page servlet at {@code /verisure}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@Component(service = VerisureAuthService.class)
@NonNullByDefault
public class VerisureAuthService {

    private static final String TEMPLATE_PATH = "templates/verisure-auth.html";

    private final Logger logger = LoggerFactory.getLogger(VerisureAuthService.class);
    private final Map<String, VerisureBridgeHandler> bridges = new ConcurrentHashMap<>();

    private @Nullable ServiceRegistration<Servlet> servletRegistration;

    @Activate
    public VerisureAuthService(ComponentContext componentContext) {
        try {
            BundleContext bundleContext = componentContext.getBundleContext();
            String template = loadTemplate(bundleContext);
            Dictionary<String, Object> props = new Hashtable<>();
            props.put(HttpWhiteboardConstants.HTTP_WHITEBOARD_SERVLET_PATTERN, VERISURE_SERVLET_ALIAS);
            props.put(HttpWhiteboardConstants.HTTP_WHITEBOARD_SERVLET_NAME, "VerisureAuthServlet");
            servletRegistration = bundleContext.registerService(Servlet.class, new VerisureAuthServlet(this, template),
                    props);
            logger.debug("Registered Verisure MFA servlet via OSGi HTTP Whiteboard at {}", VERISURE_SERVLET_ALIAS);
        } catch (IOException e) {
            logger.warn("Failed to register Verisure MFA servlet at {}: {}", VERISURE_SERVLET_ALIAS, e.getMessage());
        }
    }

    @Deactivate
    protected void deactivate() {
        ServiceRegistration<Servlet> reg = servletRegistration;
        if (reg != null) {
            try {
                reg.unregister();
            } catch (IllegalStateException e) {
                logger.debug("Verisure MFA servlet was already unregistered: {}", e.getMessage());
            }
            servletRegistration = null;
        }
        bridges.clear();
    }

    public void registerBridge(VerisureBridgeHandler bridgeHandler) {
        bridges.put(bridgeHandler.getThing().getUID().getAsString(), bridgeHandler);
    }

    public void unregisterBridge(VerisureBridgeHandler bridgeHandler) {
        bridges.remove(bridgeHandler.getThing().getUID().getAsString(), bridgeHandler);
    }

    public List<VerisureBridgeHandler> getBridges() {
        return bridges.values().stream().sorted(Comparator.comparing(b -> b.getThing().getUID().getAsString()))
                .toList();
    }

    public @Nullable VerisureBridgeHandler getBridge(String bridgeUid) {
        return bridges.get(bridgeUid);
    }

    private String loadTemplate(BundleContext bundleContext) throws IOException {
        URL entry = bundleContext.getBundle().getEntry(TEMPLATE_PATH);
        if (entry != null) {
            try (InputStream is = entry.openStream()) {
                return new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        ClassLoader cl = VerisureAuthService.class.getClassLoader();
        if (cl != null) {
            try (InputStream is = cl.getResourceAsStream(TEMPLATE_PATH)) {
                if (is != null) {
                    return new String(is.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new IOException("Template not found: " + TEMPLATE_PATH);
    }
}
