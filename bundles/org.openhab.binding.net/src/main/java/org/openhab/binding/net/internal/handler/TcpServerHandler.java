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

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.net.internal.PayloadConverter;
import org.openhab.binding.net.internal.config.TcpServerConfiguration;
import org.openhab.binding.net.internal.transport.TcpServerTransport;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bridge handler for {@code net:tcp-server}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class TcpServerHandler extends AbstractDataSourceBridge {

    private final Logger logger = LoggerFactory.getLogger(TcpServerHandler.class);
    private final AtomicLong lifecycleGeneration = new AtomicLong();

    private @Nullable Future<?> startFuture;
    private @Nullable TcpServerTransport transport;

    public TcpServerHandler(Bridge bridge) {
        super(bridge);
    }

    @Override
    public void initialize() {
        long generation = lifecycleGeneration.incrementAndGet();
        stopTransport();

        TcpServerConfiguration config = getConfigAs(TcpServerConfiguration.class);
        try {
            payloadConverter = new PayloadConverter(config.encoding);
        } catch (IllegalArgumentException e) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, e.getMessage());
            return;
        }

        updateStatus(ThingStatus.UNKNOWN);
        startFuture = scheduler.submit(() -> startAsync(config, generation));
    }

    private void startAsync(TcpServerConfiguration config, long generation) {
        if (lifecycleGeneration.get() != generation) {
            return;
        }
        TcpServerTransport tcp = new TcpServerTransport("OH-binding-" + getThing().getUID(), config,
                (bytes, sender) -> dispatchData(bytes, sender, null, PROTOCOL_TCP));
        try {
            tcp.start();
            synchronized (this) {
                if (lifecycleGeneration.get() != generation) {
                    tcp.stop();
                    return;
                }
                this.transport = tcp;
            }
            updateStatus(ThingStatus.ONLINE);
            logger.debug("TCP server '{}' started on port {}", getThing().getUID(), tcp.getLocalPort());
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            tcp.stop();
            if (lifecycleGeneration.get() == generation) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, e.getMessage());
            }
        } catch (IOException e) {
            tcp.stop();
            if (lifecycleGeneration.get() == generation) {
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
            }
        }
    }

    @Override
    public void dispose() {
        lifecycleGeneration.incrementAndGet();
        stopTransport();
        super.dispose();
    }

    public int getBoundPort() {
        TcpServerTransport t = this.transport;
        return t != null ? t.getLocalPort() : -1;
    }

    private synchronized void stopTransport() {
        Future<?> future = this.startFuture;
        this.startFuture = null;
        if (future != null) {
            future.cancel(true);
        }
        TcpServerTransport t = this.transport;
        this.transport = null;
        if (t != null) {
            t.stop();
        }
    }
}
