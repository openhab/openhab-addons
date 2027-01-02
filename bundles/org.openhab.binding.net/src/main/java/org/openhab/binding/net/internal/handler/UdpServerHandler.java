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

import static org.openhab.binding.net.internal.NetBindingConstants.PROTOCOL_UDP;

import java.io.IOException;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.net.internal.PayloadConverter;
import org.openhab.binding.net.internal.config.UdpServerConfiguration;
import org.openhab.binding.net.internal.transport.UdpReceiver;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bridge handler for {@code net:udp-server}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class UdpServerHandler extends AbstractDataSourceBridge {

    private final Logger logger = LoggerFactory.getLogger(UdpServerHandler.class);
    private final AtomicLong lifecycleGeneration = new AtomicLong();

    private @Nullable Future<?> startFuture;
    private @Nullable UdpReceiver receiver;

    public UdpServerHandler(Bridge bridge) {
        super(bridge);
    }

    @Override
    public void initialize() {
        long generation = lifecycleGeneration.incrementAndGet();
        stopReceiver();

        UdpServerConfiguration config = getConfigAs(UdpServerConfiguration.class);
        try {
            payloadConverter = new PayloadConverter(config.encoding);
        } catch (IllegalArgumentException e) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, e.getMessage());
            return;
        }

        updateStatus(ThingStatus.UNKNOWN);
        startFuture = scheduler.submit(() -> startAsync(config, generation));
    }

    private void startAsync(UdpServerConfiguration config, long generation) {
        if (lifecycleGeneration.get() != generation) {
            return;
        }
        UdpReceiver udp = new UdpReceiver("OH-binding-" + getThing().getUID(), config,
                (bytes, sender) -> dispatchData(bytes, sender, null, PROTOCOL_UDP));
        try {
            udp.start();
            synchronized (this) {
                if (lifecycleGeneration.get() != generation) {
                    udp.stop();
                    return;
                }
                this.receiver = udp;
            }
            updateStatus(ThingStatus.ONLINE);
            logger.debug("UDP server '{}' started on port {}", getThing().getUID(), udp.getLocalPort());
        } catch (IllegalArgumentException e) {
            udp.stop();
            if (lifecycleGeneration.get() == generation) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, e.getMessage());
            }
        } catch (IOException e) {
            udp.stop();
            if (lifecycleGeneration.get() == generation) {
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
            }
        }
    }

    @Override
    public void dispose() {
        lifecycleGeneration.incrementAndGet();
        stopReceiver();
        super.dispose();
    }

    public int getBoundPort() {
        UdpReceiver r = this.receiver;
        return r != null ? r.getLocalPort() : -1;
    }

    private synchronized void stopReceiver() {
        Future<?> future = this.startFuture;
        this.startFuture = null;
        if (future != null) {
            future.cancel(true);
        }
        UdpReceiver r = this.receiver;
        this.receiver = null;
        if (r != null) {
            r.stop();
        }
    }
}
