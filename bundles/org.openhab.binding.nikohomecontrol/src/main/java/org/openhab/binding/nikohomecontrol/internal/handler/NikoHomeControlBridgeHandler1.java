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
package org.openhab.binding.nikohomecontrol.internal.handler;

import static org.openhab.binding.nikohomecontrol.internal.NikoHomeControlBindingConstants.THREAD_NAME_PREFIX;

import java.net.InetAddress;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.nikohomecontrol.internal.protocol.nhc1.NikoHomeControlCommunication1;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.net.NetworkAddressService;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatusDetail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link NikoHomeControlBridgeHandler1} is the handler for a Niko Home Control I IP-interface and connects it to
 * the framework.
 *
 * @author Mark Herwege - Initial Contribution
 */
@NonNullByDefault
public class NikoHomeControlBridgeHandler1 extends NikoHomeControlBridgeHandler {

    private final Logger logger = LoggerFactory.getLogger(NikoHomeControlBridgeHandler1.class);

    public NikoHomeControlBridgeHandler1(Bridge nikoHomeControlBridge, NetworkAddressService networkAddressService,
            TimeZoneProvider timeZoneProvider) {
        super(nikoHomeControlBridge, networkAddressService, timeZoneProvider);
    }

    @Override
    public void initialize() {
        logger.debug("initializing bridge handler");

        scheduler.submit(() -> getControllerId());

        InetAddress addr = getAddr();
        int port = getPort();

        logger.debug("bridge handler host {}, port {}", addr, port);

        if (addr != null) {
            String eventThreadName = THREAD_NAME_PREFIX + thing.getUID().getAsString();
            nhcComm = new NikoHomeControlCommunication1(this, scheduler, eventThreadName);
            startCommunication();
        } else {
            updateStatus(ThingStatusDetail.OFFLINE.CONFIGURATION_ERROR, "@text/offline.configuration-error.ip");
        }
    }

    @Override
    protected void updateProperties() {
        NikoHomeControlCommunication1 comm = (NikoHomeControlCommunication1) nhcComm;
        if (comm == null) {
            return;
        }
        updateProperty("softwareVersion", comm.getSystemInfo().getSwVersion());
        updateProperty("apiVersion", comm.getSystemInfo().getApi());
        updateProperty("language", comm.getSystemInfo().getLanguage());
        updateProperty("currency", comm.getSystemInfo().getCurrency());
        updateProperty("units", comm.getSystemInfo().getUnits());
        updateProperty("tzOffset", comm.getSystemInfo().getTz());
        updateProperty("dstOffset", comm.getSystemInfo().getDst());
        updateProperty("configDate", comm.getSystemInfo().getLastConfig());
        updateProperty("energyEraseDate", comm.getSystemInfo().getLastEnergyErase());
        updateProperty("connectionStartDate", comm.getSystemInfo().getTime());
    }
}
