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
package org.openhab.binding.bigassfan.internal.v3;

import static org.openhab.binding.bigassfan.internal.BigAssFanBindingConstants.THING_TYPE_FAN_V3;
import static org.openhab.binding.bigassfan.internal.v3.BigAssFanV3Channels.*;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
 * Discovers fans running firmware 3.x through the {@code _api._tcp} service they announce. Its TXT record carries
 * {@code model}, {@code name}, {@code uuid} and {@code api version}.
 *
 * @author Uli Joergens - Initial contribution
 */
@NonNullByDefault
@Component(service = MDNSDiscoveryParticipant.class)
public class BigAssFanV3DiscoveryParticipant implements MDNSDiscoveryParticipant {

    static final String SERVICE_TYPE = "_api._tcp.local.";

    /** {@code _api._tcp} is a generic name; only accept the Big Ass Fans models that speak this protocol. */
    private static final Pattern SUPPORTED_MODEL = Pattern.compile("(?i)(haiku|i6|es6).*");
    private static final Pattern VALID_UUID = Pattern.compile("[0-9a-fA-F-]{8,64}");

    private static final String TXT_MODEL = "model";
    private static final String TXT_NAME = "name";
    private static final String TXT_UUID = "uuid";

    @Override
    public Set<ThingTypeUID> getSupportedThingTypeUIDs() {
        return Set.of(THING_TYPE_FAN_V3);
    }

    @Override
    public String getServiceType() {
        return SERVICE_TYPE;
    }

    @Override
    public @Nullable ThingUID getThingUID(ServiceInfo service) {
        String model = service.getPropertyString(TXT_MODEL);
        String uuid = service.getPropertyString(TXT_UUID);
        if (model == null || !SUPPORTED_MODEL.matcher(model).matches() || uuid == null
                || !VALID_UUID.matcher(uuid).matches()) {
            return null;
        }
        return new ThingUID(THING_TYPE_FAN_V3, uuid.toLowerCase(Locale.ROOT));
    }

    @Override
    public @Nullable DiscoveryResult createResult(ServiceInfo service) {
        ThingUID thingUID = getThingUID(service);
        String host = hostAddress(service);
        if (thingUID == null || host == null) {
            return null;
        }
        String model = service.getPropertyString(TXT_MODEL);
        String name = service.getPropertyString(TXT_NAME);
        String uuid = thingUID.getId();

        Map<String, Object> properties = new HashMap<>();
        properties.put(CONFIG_HOST, host);
        properties.put(PROPERTY_UUID, uuid);
        if (model != null) {
            properties.put(Thing.PROPERTY_MODEL_ID, model);
        }
        String label = "Big Ass Fan";
        if (name != null && !name.isBlank()) {
            properties.put(PROPERTY_DEVICE_NAME, name);
            label = name + " Fan";
        }
        return DiscoveryResultBuilder.create(thingUID).withLabel(label).withProperties(properties)
                .withRepresentationProperty(PROPERTY_UUID).build();
    }

    /**
     * Prefers an IPv4 address: the announced host name contains colons (for example {@code Salon-F7:1D:7F.local})
     * and does not resolve reliably.
     */
    private static @Nullable String hostAddress(ServiceInfo service) {
        InetAddress fallback = null;
        for (InetAddress address : service.getInetAddresses()) {
            if (address instanceof Inet4Address) {
                return address.getHostAddress();
            }
            if (fallback == null) {
                fallback = address;
            }
        }
        return fallback == null ? null : fallback.getHostAddress();
    }
}
