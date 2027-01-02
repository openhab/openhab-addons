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
package org.openhab.binding.net.internal.handler;

import static org.openhab.binding.net.internal.NetBindingConstants.PROTOCOL_TCP;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.net.internal.PayloadConverter;
import org.openhab.binding.net.internal.config.TcpClientConfiguration;
import org.openhab.binding.net.internal.transport.TcpClientTransport;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bridge handler for {@code net:tcp-client}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class TcpClientHandler extends AbstractDataSourceBridge {

    private final Logger logger = LoggerFactory.getLogger(TcpClientHandler.class);

    private @Nullable TcpClientTransport transport;

    public TcpClientHandler(Bridge bridge) {
        super(bridge);
    }

    @Override
    public void initialize() {
        TcpClientConfiguration config = getConfigAs(TcpClientConfiguration.class);

        try {
            payloadConverter = new PayloadConverter(config.encoding);
            updateStatus(ThingStatus.UNKNOWN);
            TcpClientTransport client = new TcpClientTransport("OH-binding-" + getThing().getUID(), config, scheduler,
                    (bytes, sender) -> dispatchData(bytes, sender, null, PROTOCOL_TCP),
                    () -> updateStatus(ThingStatus.ONLINE),
                    reason -> updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, reason));
            client.start();
            this.transport = client;
            logger.debug("TCP client '{}' connecting to {}:{}", getThing().getUID(), config.host, config.port);
        } catch (IllegalArgumentException e) {
            stopTransport();
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, e.getMessage());
        }
    }

    @Override
    public void dispose() {
        stopTransport();
        super.dispose();
    }

    private void stopTransport() {
        TcpClientTransport t = this.transport;
        this.transport = null;
        if (t != null) {
            t.stop();
        }
    }
}
