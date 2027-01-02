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
package org.openhab.binding.churchtoolsheating.internal;

import java.util.Hashtable;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.config.discovery.DiscoveryService;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.types.Command;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceRegistration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link ChurchToolsBridgeHandler} manages the connection to the ChurchTools API.
 *
 * @author itseogo - Initial contribution
 */
@NonNullByDefault
public class ChurchToolsBridgeHandler extends BaseBridgeHandler {

    private final Logger logger = LoggerFactory.getLogger(ChurchToolsBridgeHandler.class);
    private @Nullable ChurchToolsAPI api;
    private @Nullable ChurchToolsDiscoveryService discoveryService;
    private @Nullable ServiceRegistration<?> discoveryRegistration;

    public ChurchToolsBridgeHandler(Bridge bridge) {
        super(bridge);
    }

    @Override
    public void initialize() {
        logger.debug("Initializing ChurchTools API Bridge");
        Configuration config = getThing().getConfiguration();

        String url = (String) config.get("url");
        String token = (String) config.get("token");

        if (url == null || url.isEmpty() || token == null || token.isEmpty()) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR, "URL and token are required");
            return;
        }

        try {
            ChurchToolsAPI localApi = new ChurchToolsAPI(url, token);
            this.api = localApi;
            // Quick test connection
            localApi.getResources(null);
            updateStatus(ThingStatus.ONLINE);

            Integer roomTypeId = null;
            Object roomTypeObj = config.get("roomResourceTypeId");
            if (roomTypeObj instanceof Number numberVal) {
                roomTypeId = numberVal.intValue();
            } else if (roomTypeObj instanceof String stringVal) {
                try {
                    roomTypeId = Integer.parseInt(stringVal);
                } catch (NumberFormatException e) {
                    logger.debug("Invalid roomResourceTypeId '{}'", stringVal);
                }
            }

            // Register Discovery Service
            ChurchToolsDiscoveryService localDiscovery = new ChurchToolsDiscoveryService(getThing().getUID(), localApi,
                    roomTypeId);
            this.discoveryService = localDiscovery;
            localDiscovery.start();

            BundleContext bc = FrameworkUtil.getBundle(ChurchToolsBridgeHandler.class).getBundleContext();
            if (bc != null) {
                Hashtable<String, Object> props = new Hashtable<>();
                discoveryRegistration = bc.registerService(DiscoveryService.class.getName(), localDiscovery, props);

                // Trigger an initial scan
                localDiscovery.triggerScan();
            }
        } catch (Exception e) {
            logger.warn("Failed to connect to ChurchTools: {}", e.getMessage());
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        // Bridge has no channels to command
    }

    @Override
    public void dispose() {
        ServiceRegistration<?> registration = discoveryRegistration;
        if (registration != null) {
            registration.unregister();
            discoveryRegistration = null;
        }
        ChurchToolsDiscoveryService localDiscovery = discoveryService;
        if (localDiscovery != null) {
            localDiscovery.stop();
        }
        super.dispose();
    }

    public @Nullable ChurchToolsAPI getApi() {
        return api;
    }

    public int getRefreshInterval() {
        Configuration config = getThing().getConfiguration();
        int interval = 15;
        Object val = config.get("refreshInterval");
        if (val instanceof Number numberVal) {
            interval = numberVal.intValue();
        } else if (val instanceof String stringVal) {
            try {
                interval = Integer.parseInt(stringVal);
            } catch (NumberFormatException e) {
                logger.debug("Invalid refreshInterval '{}'", stringVal);
            }
        }
        return interval > 0 ? interval : 15; // default to 15 if invalid or <= 0
    }

    public String getIgnoreKeyword() {
        Configuration config = getThing().getConfiguration();
        if (!config.containsKey("ignoreKeyword")) {
            return "#keineheizung";
        }
        Object val = config.get("ignoreKeyword");
        if (val == null) {
            return "";
        }
        return val.toString().trim();
    }
}
