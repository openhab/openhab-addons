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
package org.openhab.binding.nadavr.internal.discovery;

import static org.openhab.binding.nadavr.internal.NadAvrBindingConstants.*;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.jmdns.ServiceInfo;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.nadavr.internal.NadModel;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.config.discovery.mdns.MDNSDiscoveryParticipant;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link NadAvrDiscoveryParticipant} finds NAD receivers on the LAN by the telnet service they announce over
 * mDNS.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
@Component(service = MDNSDiscoveryParticipant.class)
public class NadAvrDiscoveryParticipant implements MDNSDiscoveryParticipant {

    private static final String TELNET_SERVICE_TYPE = "_telnet._tcp.local.";

    /**
     * Service name of a NAD receiver, e.g. "NAD T787 (824F01F2)._telnet._tcp.local.": vendor, model and the last
     * eight digits of the MAC address, used as serial number.
     */
    private static final Pattern NAD_SERVICE_PATTERN = Pattern
            .compile("^(NAD) (T[0-9]+) \\(([^)]*)\\)\\._telnet\\._tcp\\.local\\.$");

    private static final Pattern HOSTNAME_PATTERN = Pattern.compile("^([a-zA-Z0-9-]+)\\.local\\.$");

    private final Logger logger = LoggerFactory.getLogger(NadAvrDiscoveryParticipant.class);

    @Override
    public Set<ThingTypeUID> getSupportedThingTypeUIDs() {
        return SUPPORTED_THING_TYPE_UIDS;
    }

    @Override
    public String getServiceType() {
        return TELNET_SERVICE_TYPE;
    }

    @Override
    public @Nullable DiscoveryResult createResult(ServiceInfo serviceInfo) {
        String qualifiedName = serviceInfo.getQualifiedName();
        Matcher matcher = NAD_SERVICE_PATTERN.matcher(qualifiedName);
        if (!serviceInfo.hasData() || !matcher.matches()) {
            return null;
        }
        String[] hostAddresses = serviceInfo.getHostAddresses();
        if (hostAddresses.length == 0) {
            logger.debug("No IP address for {}", qualifiedName);
            return null;
        }
        String vendor = matcher.group(1);
        String model = matcher.group(2);
        String serial = matcher.group(3).toLowerCase(Locale.ROOT);
        logger.debug("Found {} {} at {}", vendor, model, hostAddresses[0]);

        Map<String, Object> properties = new HashMap<>();
        properties.put(PARAMETER_IP_ADDRESS, hostAddresses[0]);
        Matcher hostName = HOSTNAME_PATTERN.matcher(serviceInfo.getServer());
        if (hostName.matches()) {
            properties.put(PARAMETER_HOST, hostName.group(1));
        }
        properties.put(Thing.PROPERTY_SERIAL_NUMBER, serial);
        properties.put(Thing.PROPERTY_VENDOR, vendor);
        properties.put(Thing.PROPERTY_MODEL_ID, model);
        NadModel nadModel = NadModel.find(model);
        if (nadModel != null) {
            properties.put(PARAMETER_MAX_ZONES, String.valueOf(nadModel.getMaxZones()));
            properties.put(PARAMETER_ZONE_COUNT, nadModel.getMaxZones());
            properties.put(PARAMETER_ENABLE_TUNER_SUPPORT, nadModel.hasTuner());
        }
        return DiscoveryResultBuilder.create(new ThingUID(findThingType(model), serial)).withProperties(properties)
                .withLabel(vendor + " " + model).withRepresentationProperty(Thing.PROPERTY_SERIAL_NUMBER).build();
    }

    @Override
    public @Nullable ThingUID getThingUID(ServiceInfo service) {
        Matcher matcher = NAD_SERVICE_PATTERN.matcher(service.getQualifiedName());
        if (!matcher.matches()) {
            return null;
        }
        return new ThingUID(findThingType(matcher.group(2)), matcher.group(3).toLowerCase(Locale.ROOT));
    }

    /**
     * Returns the thing type for a discovered model. A NAD model without its own thing type gets the generic
     * {@code avr} thing type.
     *
     * @param deviceModel model from the mDNS service name, e.g. "T787"
     * @return the thing type of the model
     */
    static ThingTypeUID findThingType(String deviceModel) {
        NadModel model = NadModel.find(deviceModel);
        return model != null ? model.getThingTypeUID() : THING_TYPE_AVR;
    }
}
