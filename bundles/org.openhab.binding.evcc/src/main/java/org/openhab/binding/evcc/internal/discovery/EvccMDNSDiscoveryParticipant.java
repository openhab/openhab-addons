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
package org.openhab.binding.evcc.internal.discovery;

import static org.openhab.binding.evcc.internal.EvccBindingConstants.CONFIG_HOST;
import static org.openhab.binding.evcc.internal.EvccBindingConstants.CONFIG_PORT;
import static org.openhab.binding.evcc.internal.EvccBindingConstants.THING_TYPE_SERVER;

import java.util.Locale;
import java.util.Set;

import javax.jmdns.ServiceInfo;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.config.discovery.mdns.MDNSDiscoveryParticipant;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Component;

/**
 * The {@link EvccMDNSDiscoveryParticipant} is responsible for scanning the network for evcc instances
 *
 * @author Marcel Goerentz - Initial contribution
 * @author Michael Weger - Discovery of evcc 0.318.0 and newer
 */
@NonNullByDefault
@Component(service = MDNSDiscoveryParticipant.class, configurationPid = "mdns-discovery.evcc")
public class EvccMDNSDiscoveryParticipant implements MDNSDiscoveryParticipant {

    private static final String SERVICE_TYPE = "_http._tcp.local.";
    private static final String SERVICE_NAME = "evcc";
    private static final String SERVICE_NAME_PREFIX = SERVICE_NAME + "-";
    private static final int DEFAULT_PORT = 7070;

    @Override
    public Set<ThingTypeUID> getSupportedThingTypeUIDs() {
        return Set.of(THING_TYPE_SERVER);
    }

    @Override
    public String getServiceType() {
        return SERVICE_TYPE;
    }

    @Override
    public @Nullable DiscoveryResult createResult(ServiceInfo serviceInfo) {
        ThingUID uid = getThingUID(serviceInfo);
        if (uid == null) {
            return null;
        }
        String host = hostname(serviceInfo);
        int port = serviceInfo.getPort();
        if (port <= 0) {
            port = DEFAULT_PORT;
        }
        return DiscoveryResultBuilder.create(uid).withLabel("evcc instance (" + host + ")")
                .withProperty(CONFIG_HOST, host).withProperty(CONFIG_PORT, port).withRepresentationProperty(CONFIG_HOST)
                .build();
    }

    @Override
    public @Nullable ThingUID getThingUID(ServiceInfo serviceInfo) {
        if (!isEvccServiceName(serviceInfo.getName())) {
            return null;
        }
        String host = hostname(serviceInfo);
        if (host.isEmpty()) {
            return null;
        }
        return new ThingUID(THING_TYPE_SERVER, host.replaceAll("[^A-Za-z0-9_]", "_"));
    }

    /**
     * Checks whether the mDNS service instance name belongs to evcc.
     * <p>
     * evcc before 0.318.0 announces the fixed instance name {@code evcc}. Since 0.318.0 the instance name is unique per
     * installation: {@code evcc-} followed by 8 hex characters, e.g. {@code evcc-1a2b3c4d}. Both are accepted, so
     * old and new evcc versions are discovered.
     *
     * @param name the mDNS service instance name
     * @return {@code true} if the name is announced by evcc
     */
    static boolean isEvccServiceName(@Nullable String name) {
        if (name == null) {
            return false;
        }
        String lowerCaseName = name.toLowerCase(Locale.ROOT);
        return SERVICE_NAME.equals(lowerCaseName) || lowerCaseName.startsWith(SERVICE_NAME_PREFIX);
    }

    /**
     * Returns evcc's advertised mDNS hostname (for example {@code evcc.local}) without the trailing dot.
     * <p>
     * The hostname is preferred over the raw IP address because it is stable across DHCP lease changes, so a bridge
     * configured with it keeps working after evcc's address changes. It is also used for the thing UID, so the UID
     * of an instance does not change when evcc changes its service instance name (see
     * {@link #isEvccServiceName(String)}).
     *
     * @param serviceInfo the discovered mDNS service
     * @return the hostname without a trailing dot, or an empty string if none is advertised
     */
    private String hostname(ServiceInfo serviceInfo) {
        String server = serviceInfo.getServer();
        return server == null ? "" : server.replaceAll("\\.+$", "");
    }

    @Override
    public long getRemovalGracePeriodSeconds(ServiceInfo service) {
        return 0L;
    }
}
