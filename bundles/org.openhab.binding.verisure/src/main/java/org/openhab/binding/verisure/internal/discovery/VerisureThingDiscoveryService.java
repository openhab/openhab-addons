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
package org.openhab.binding.verisure.internal.discovery;

import static org.openhab.binding.verisure.internal.VerisureBindingConstants.*;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.VerisureHandlerFactory;
import org.openhab.binding.verisure.internal.dto.VerisureBaseThingDTO;
import org.openhab.binding.verisure.internal.dto.VerisureThingDTO;
import org.openhab.binding.verisure.internal.handler.VerisureBridgeHandler;
import org.openhab.binding.verisure.internal.session.VerisureSession;
import org.openhab.core.config.discovery.AbstractThingHandlerDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Discovers Verisure devices both automatically in the background (via push notifications from
 * {@link VerisureSession}) and on manual Inbox scans.
 *
 * @author Jarle Hjortland - Initial contribution
 * @author Jan Gustafsson - Further development
 * @author Pauli Anttila - Background push discovery and readable labels
 */
@Component(scope = ServiceScope.PROTOTYPE, service = VerisureThingDiscoveryService.class)
@NonNullByDefault
public class VerisureThingDiscoveryService extends AbstractThingHandlerDiscoveryService<VerisureBridgeHandler> {

    private static final int SEARCH_TIME_SECONDS = 15;
    private static final String DEVICE_ID_PROPERTY = "deviceId";
    private static final Map<ThingTypeUID, String> THING_TYPE_LABELS = Map.ofEntries(
            Map.entry(THING_TYPE_ALARM, "Verisure Alarm"), Map.entry(THING_TYPE_SMARTLOCK, "Verisure SmartLock"),
            Map.entry(THING_TYPE_SMARTPLUG, "Verisure SmartPlug"),
            Map.entry(THING_TYPE_SMOKEDETECTOR, "Verisure Smoke Detector"),
            Map.entry(THING_TYPE_WATERDETECTOR, "Verisure Water Detector"),
            Map.entry(THING_TYPE_SIREN, "Verisure Siren"),
            Map.entry(THING_TYPE_NIGHT_CONTROL, "Verisure Night Control"),
            Map.entry(THING_TYPE_DOORWINDOW, "Verisure Door/Window Sensor"),
            Map.entry(THING_TYPE_USERPRESENCE, "Verisure User Presence"),
            Map.entry(THING_TYPE_BROADBAND_CONNECTION, "Verisure Broadband Connection"),
            Map.entry(THING_TYPE_MICE_DETECTION, "Verisure Mice Detector"),
            Map.entry(THING_TYPE_EVENT_LOG, "Verisure Event Log"), Map.entry(THING_TYPE_GATEWAY, "Verisure Gateway"),
            Map.entry(THING_TYPE_CAMERA, "Verisure Camera"));

    private final Logger logger = LoggerFactory.getLogger(VerisureThingDiscoveryService.class);
    private final Consumer<VerisureThingDTO> pushDiscoveryListener = this::publishThing;

    public VerisureThingDiscoveryService() {
        super(VerisureBridgeHandler.class, VerisureHandlerFactory.SUPPORTED_THING_TYPES, SEARCH_TIME_SECONDS, true);
    }

    @Override
    protected void startBackgroundDiscovery() {
        logger.debug("Starting Verisure background discovery");
        thingHandler.setDiscoveryListener(pushDiscoveryListener);
        discoverFromSessionCache();
    }

    @Override
    protected void stopBackgroundDiscovery() {
        logger.debug("Stopping Verisure background discovery");
        thingHandler.setDiscoveryListener(null);
    }

    @Override
    protected void startScan() {
        logger.debug("Starting manual Verisure discovery scan");
        discoverFromSessionCache();
    }

    @Override
    public void dispose() {
        thingHandler.setDiscoveryListener(null);
        super.dispose();
    }

    private void discoverFromSessionCache() {
        VerisureSession session = thingHandler.getSession();
        if (session == null) {
            return;
        }
        Collection<VerisureThingDTO> things = session.getVerisureThings();
        logger.debug("Scanning {} cached Verisure thing(s) for discovery", things.size());
        for (VerisureThingDTO dto : things) {
            publishThing(dto);
        }
    }

    private void publishThing(VerisureThingDTO dto) {
        ThingTypeUID thingTypeUID = dto.getThingTypeUID();
        if (THING_TYPE_BRIDGE.equals(thingTypeUID)) {
            return;
        }
        String deviceId = dto.getDeviceId();
        if (deviceId.isBlank()) {
            return;
        }
        ThingUID bridgeUID = thingHandler.getThing().getUID();
        ThingUID thingUID = new ThingUID(thingTypeUID, bridgeUID, deviceId);
        logger.debug("Publishing discovered Verisure thing {} (deviceId={})", thingUID, deviceId);

        Map<String, Object> properties = new HashMap<>();
        properties.put(DEVICE_ID_PROPERTY, deviceId);
        if (dto instanceof VerisureBaseThingDTO base) {
            String rawLabel = base.getRawDeviceLabel();
            if (rawLabel != null && !rawLabel.isBlank()) {
                properties.put(PROPERTY_DEVICE_LABEL, rawLabel);
            }
        }
        String siteName = dto.getSiteName();
        if (siteName != null && !siteName.isBlank()) {
            properties.put(PROPERTY_INSTALLATION_NAME, siteName);
        }
        String location = dto.getLocation();
        if (location != null && !location.isBlank()) {
            properties.put(PROPERTY_LOCATION, location);
        }

        String label = buildDiscoveryLabel(thingTypeUID, location, siteName, deviceId);
        DiscoveryResult result = DiscoveryResultBuilder.create(thingUID).withBridge(bridgeUID)
                .withRepresentationProperty(DEVICE_ID_PROPERTY).withProperties(properties).withLabel(label).build();
        thingDiscovered(result);
    }

    public static String buildDiscoveryLabel(ThingTypeUID thingTypeUID, @Nullable String location,
            @Nullable String siteName, String deviceId) {
        String typeLabel = THING_TYPE_LABELS.getOrDefault(thingTypeUID, "Verisure " + thingTypeUID.getId());

        StringBuilder sb = new StringBuilder(typeLabel);
        if (location != null && !location.isBlank()) {
            sb.append(" - ").append(location.trim());
        } else if (siteName != null && !siteName.isBlank()) {
            sb.append(" - ").append(siteName.trim());
        } else {
            sb.append(" (").append(deviceId).append(')');
        }
        if (location != null && !location.isBlank() && siteName != null && !siteName.isBlank()) {
            sb.append(" (").append(siteName.trim()).append(')');
        }
        return sb.toString();
    }
}
