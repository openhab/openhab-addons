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
package org.openhab.binding.mhiwfrac.internal.discovery;

import static org.openhab.binding.mhiwfrac.internal.MhiWfracBindingConstants.*;

import java.net.Inet4Address;
import java.util.Locale;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Discovers WF-RAC modules by their mDNS announcements ({@code _beaver._tcp.local.}). A module announces itself
 * with its MAC address as host name ({@code <mac>.local}); the MAC becomes the thing ID, so a unit that comes
 * back with another IP address updates the {@code host} of its existing thing.
 *
 * @author Thomas May - Initial contribution
 */
@Component(service = MDNSDiscoveryParticipant.class)
@NonNullByDefault
public class MhiWfracDiscoveryParticipant implements MDNSDiscoveryParticipant {
    private static final Pattern MAC = Pattern
            .compile("(?i)(?<![0-9a-f])((?:[0-9a-f]{2}[:-]?){5}[0-9a-f]{2})(?![0-9a-f])");

    private final Logger logger = LoggerFactory.getLogger(MhiWfracDiscoveryParticipant.class);

    @Override
    public Set<ThingTypeUID> getSupportedThingTypeUIDs() {
        return SUPPORTED_THING_TYPES;
    }

    @Override
    public String getServiceType() {
        return MDNS_SERVICE_TYPE;
    }

    @Override
    public @Nullable DiscoveryResult createResult(ServiceInfo info) {
        ThingUID uid = getThingUID(info);
        if (uid == null) {
            return null;
        }
        String host = ipv4(info);
        if (host == null) {
            logger.debug("mDNS announcement {} without IPv4 address, ignored", info.getQualifiedName());
            return null;
        }
        // the port is fixed in the firmware; some announcements carry none
        int port = info.getPort() > 0 ? info.getPort() : DEFAULT_PORT;
        return DiscoveryResultBuilder.create(uid).withThingType(THING_TYPE_AIRCON)
                .withProperties(Map.of(CONFIG_HOST, host, CONFIG_PORT, port, Thing.PROPERTY_MAC_ADDRESS, uid.getId()))
                .withRepresentationProperty(Thing.PROPERTY_MAC_ADDRESS)
                .withLabel("@text/discovery.aircon.label [\"" + uid.getId() + "\"]").build();
    }

    @Override
    public @Nullable ThingUID getThingUID(ServiceInfo info) {
        String mac = mac(info);
        if (mac == null) {
            logger.debug("mDNS announcement {} (host {}) carries no MAC address, ignored", info.getQualifiedName(),
                    info.getServer());
            return null;
        }
        return new ThingUID(THING_TYPE_AIRCON, mac);
    }

    /** MAC address of the module (12 lower-case hex digits) from the host name, else the service name; or null. */
    static @Nullable String mac(ServiceInfo info) {
        for (String text : new String[] { info.getServer(), info.getName() }) {
            if (text != null) {
                Matcher m = MAC.matcher(text.split("\\.", 2)[0]);
                if (m.find()) {
                    return m.group(1).replaceAll("[:-]", "").toLowerCase(Locale.ROOT);
                }
            }
        }
        return null;
    }

    /** First IPv4 address of an mDNS announcement (the modules have no IPv6), or null. */
    static @Nullable String ipv4(ServiceInfo info) {
        Inet4Address[] addresses = info.getInet4Addresses();
        return addresses.length > 0 ? addresses[0].getHostAddress() : null;
    }
}
