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
package org.openhab.binding.zendure.internal.discovery;

import static org.openhab.binding.zendure.internal.ZendureBindingConstants.*;

import java.net.Inet4Address;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.jmdns.ServiceInfo;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.config.discovery.mdns.MDNSDiscoveryParticipant;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Component;

/**
 * The {@link ZendureDiscoveryParticipant} discovers SolarFlow devices, which announce themselves with the service name
 * <code>Zendure-&lt;model&gt;-&lt;serial number&gt;</code>. Other Zendure devices, such as the smart meters, are
 * ignored.
 *
 * @author Michael Haener - Initial contribution
 */
@NonNullByDefault
@Component(configurationPid = "discovery.zendure")
public class ZendureDiscoveryParticipant implements MDNSDiscoveryParticipant {

    private static final String SERVICE_TYPE = "_http._tcp.local.";
    private static final Pattern SERVICE_NAME = Pattern.compile("Zendure-SolarFlow([^-]+)-(\\w+)",
            Pattern.CASE_INSENSITIVE);

    @Override
    public Set<ThingTypeUID> getSupportedThingTypeUIDs() {
        return Set.of(THING_TYPE_SOLARFLOW);
    }

    @Override
    public String getServiceType() {
        return SERVICE_TYPE;
    }

    @Override
    public @Nullable DiscoveryResult createResult(ServiceInfo service) {
        Matcher matcher = SERVICE_NAME.matcher(service.getName());
        Inet4Address[] addresses = service.getInet4Addresses();
        if (!matcher.matches() || addresses.length == 0) {
            return null;
        }
        String serialNumber = matcher.group(2);
        return DiscoveryResultBuilder.create(new ThingUID(THING_TYPE_SOLARFLOW, serialNumber))
                .withLabel("Zendure SolarFlow " + matcher.group(1))
                .withProperties(Map.of(CONFIG_HOSTNAME, addresses[0].getHostAddress(), CONFIG_PORT, service.getPort(),
                        Thing.PROPERTY_SERIAL_NUMBER, serialNumber))
                .withRepresentationProperty(Thing.PROPERTY_SERIAL_NUMBER).build();
    }

    @Override
    public @Nullable ThingUID getThingUID(ServiceInfo service) {
        Matcher matcher = SERVICE_NAME.matcher(service.getName());
        return matcher.matches() ? new ThingUID(THING_TYPE_SOLARFLOW, matcher.group(2)) : null;
    }
}
