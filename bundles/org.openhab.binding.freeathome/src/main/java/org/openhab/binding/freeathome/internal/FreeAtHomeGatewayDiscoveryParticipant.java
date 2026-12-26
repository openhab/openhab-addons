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
package org.openhab.binding.freeathome.internal;

import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.jupnp.model.meta.DeviceDetails;
import org.jupnp.model.meta.RemoteDevice;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.config.discovery.upnp.UpnpDiscoveryParticipant;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Component;

/**
 * The {@link FreeAtHomeGatewayDiscoveryParticipant} discovers System Access Points through UPnP.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
@Component(service = UpnpDiscoveryParticipant.class)
public class FreeAtHomeGatewayDiscoveryParticipant implements UpnpDiscoveryParticipant {

    private static final String SYSAP_DEVICE_TYPE = "SysAP";
    private static final String IP_ADDRESS = "ipAddress";

    @Override
    public Set<ThingTypeUID> getSupportedThingTypeUIDs() {
        return Set.of(FreeAtHomeBindingConstants.BRIDGE_TYPE_UID);
    }

    @Override
    public @Nullable DiscoveryResult createResult(RemoteDevice device) {
        ThingUID uid = getThingUID(device);
        if (uid == null) {
            return null;
        }
        String ipAddress = device.getIdentity().getDescriptorURL().getHost();
        return DiscoveryResultBuilder.create(uid).withLabel("free@home Gateway (" + ipAddress + ")")
                .withProperties(Map.of(IP_ADDRESS, ipAddress)).withRepresentationProperty(IP_ADDRESS).build();
    }

    @Override
    public @Nullable ThingUID getThingUID(RemoteDevice device) {
        if (!SYSAP_DEVICE_TYPE.equals(device.getType().getType())) {
            return null;
        }
        DeviceDetails details = device.getDetails();
        String serialNumber = details == null ? null : details.getSerialNumber();
        if (serialNumber == null || serialNumber.isBlank()) {
            return null;
        }
        return new ThingUID(FreeAtHomeBindingConstants.BRIDGE_TYPE_UID, serialNumber);
    }
}
