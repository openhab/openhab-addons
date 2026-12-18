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

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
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
 * Discovers Moonraker servers that advertise their HTTP API through Zeroconf.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
@Component(service = MDNSDiscoveryParticipant.class, configurationPid = "discovery.threedprinter.moonraker")
public class MoonrakerMDNSDiscoveryParticipant implements MDNSDiscoveryParticipant {
    private static final String SERVICE_TYPE = "_moonraker._tcp.local.";
    private static final Pattern UUID = Pattern.compile("[0-9a-f]{32}|[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}",
            Pattern.CASE_INSENSITIVE);

    private final ThingRegistry thingRegistry;

    @Activate
    public MoonrakerMDNSDiscoveryParticipant(@Reference ThingRegistry thingRegistry) {
        this.thingRegistry = thingRegistry;
    }

    @Override
    public Set<ThingTypeUID> getSupportedThingTypeUIDs() {
        return Set.of(THING_TYPE_KLIPPER);
    }

    @Override
    public String getServiceType() {
        return SERVICE_TYPE;
    }

    @Override
    public @Nullable ThingUID getThingUID(ServiceInfo service) {
        String uuid = service.getPropertyString("uuid");
        if (!SERVICE_TYPE.equalsIgnoreCase(service.getType()) || uuid == null || !UUID.matcher(uuid).matches()) {
            return null;
        }
        return new ThingUID(THING_TYPE_KLIPPER, uuid.replace("-", "").toLowerCase(Locale.ROOT));
    }

    @Override
    public @Nullable DiscoveryResult createResult(ServiceInfo service) {
        ThingUID uid = getThingUID(service);
        // The Inbox can update existing Things. Discovery must never replace a URL that may already have credentials.
        if (uid == null || thingRegistry.get(uid) != null) {
            return null;
        }
        URI url = endpoint(service);
        if (url == null) {
            return null;
        }
        return DiscoveryResultBuilder.create(uid).withLabel(service.getName())
                .withProperty(CONFIG_URL, url.toASCIIString()).withProperty(PROPERTY_INSTANCE_ID, uid.getId())
                .withRepresentationProperty(PROPERTY_INSTANCE_ID).build();
    }

    private static @Nullable URI endpoint(ServiceInfo service) {
        String tlsPort = txtValue(service, "https_port");
        String routePrefix = txtValue(service, "route_prefix");
        String prefix = routePrefix == null ? "" : routePrefix.replaceAll("/+$", "");
        if ((!prefix.isEmpty() && !prefix.startsWith("/")) || prefix.startsWith("//")) {
            return null;
        }
        try {
            String scheme = "http";
            int port = service.getPort();
            String host = null;
            if (tlsPort != null && !tlsPort.isBlank()) {
                scheme = "https";
                port = Integer.parseInt(tlsPort);
                host = service.getServer();
            }
            if (port < 1 || port > 65535) {
                return null;
            }
            if (host == null || host.isBlank()) {
                host = getAddress(service);
            } else if (host.endsWith(".")) {
                host = host.substring(0, host.length() - 1);
            }
            if (host == null || host.isEmpty()) {
                return null;
            }
            URI origin = new URI(scheme, null, host, port, null, null, null);
            URI url = new URI(origin.toASCIIString() + prefix);
            return url.getHost() != null && url.getRawQuery() == null && url.getRawFragment() == null ? url : null;
        } catch (NumberFormatException | URISyntaxException e) {
            return null;
        }
    }

    static @Nullable String txtValue(ServiceInfo service, String key) {
        // JmDNS returns "true" from getPropertyString for a TXT entry without a value.
        byte[] value = service.getPropertyBytes(key);
        return value == null ? null : new String(value, StandardCharsets.UTF_8);
    }

    static @Nullable String getAddress(ServiceInfo service) {
        String host = address(service.getInet4Addresses());
        return host == null ? address(service.getInet6Addresses()) : host;
    }

    private static @Nullable String address(InetAddress[] addresses) {
        return Arrays.stream(addresses) //
                .filter(address -> !address.isAnyLocalAddress() && !address.isLoopbackAddress()
                        && !address.isLinkLocalAddress() && !address.isMulticastAddress()) //
                .map(InetAddress::getHostAddress) //
                .findFirst() //
                .orElse(null);
    }
}
