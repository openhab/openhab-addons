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
package org.openhab.binding.threedprinter.internal.discovery;

import static org.openhab.binding.threedprinter.internal.ThreedprinterBindingConstants.*;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import javax.jmdns.ServiceInfo;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.config.discovery.mdns.MDNSDiscoveryParticipant;
import org.openhab.core.thing.ThingRegistry;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * Discovers Snapmaker U1 printers using the stock firmware's LAN service.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
@Component(service = MDNSDiscoveryParticipant.class, configurationPid = "discovery.threedprinter.snapmaker")
public class SnapmakerMDNSDiscoveryParticipant implements MDNSDiscoveryParticipant {
    private static final String SERVICE_TYPE = "_snapmaker._tcp.local.";
    private static final String MODEL = "Snapmaker U1";
    private static final int MOONRAKER_PORT = 7125;
    private static final Pattern SERIAL_NUMBER = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9-]{0,62}");

    private final ThingRegistry thingRegistry;

    @Activate
    public SnapmakerMDNSDiscoveryParticipant(@Reference ThingRegistry thingRegistry) {
        this.thingRegistry = thingRegistry;
    }

    @Override
    public String getServiceType() {
        return SERVICE_TYPE;
    }

    @Override
    public Set<ThingTypeUID> getSupportedThingTypeUIDs() {
        return Set.of(THING_TYPE_KLIPPER);
    }

    @Override
    public @Nullable ThingUID getThingUID(ServiceInfo service) {
        String serialNumber = MoonrakerMDNSDiscoveryParticipant.txtValue(service, "sn");
        if (!SERVICE_TYPE.equalsIgnoreCase(service.getType())
                || !MODEL.equalsIgnoreCase(service.getPropertyString("machine_type")) || serialNumber == null
                || !SERIAL_NUMBER.matcher(serialNumber).matches()) {
            return null;
        }
        return new ThingUID(THING_TYPE_KLIPPER, "snapmaker-" + serialNumber.toLowerCase(Locale.ROOT));
    }

    @Override
    public @Nullable DiscoveryResult createResult(ServiceInfo service) {
        ThingUID uid = getThingUID(service);
        String host = MoonrakerMDNSDiscoveryParticipant.getAddress(service);
        if (uid == null || thingRegistry.get(uid) != null || host == null) {
            return null;
        }

        // Snapmaker advertises the LAN MQTT port. Stock Moonraker serves HTTP on port 7125.
        URI url;
        try {
            url = new URI("http", null, host, MOONRAKER_PORT, null, null, null);
        } catch (URISyntaxException e) {
            return null;
        }
        String name = MoonrakerMDNSDiscoveryParticipant.txtValue(service, "device_name");
        return DiscoveryResultBuilder.create(uid).withLabel(name == null || name.isBlank() ? MODEL : name)
                .withProperty(CONFIG_URL, url.toASCIIString()).withProperty(PROPERTY_INSTANCE_ID, uid.getId())
                .withRepresentationProperty(PROPERTY_INSTANCE_ID).build();
    }
}
