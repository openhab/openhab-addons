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

import static org.openhab.binding.net.internal.NetBindingConstants.*;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.net.internal.DataListener;
import org.openhab.binding.net.internal.PayloadConverter;
import org.openhab.binding.net.internal.ReceivedFrame;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.types.Command;
import org.openhab.core.util.HexUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base bridge handler for all network data sources (UDP, TCP, HTTP, etc.).
 * Converts incoming bytes, fires the {@code dataReceived} trigger channel, updates {@code lastSender},
 * and fans out {@link ReceivedFrame} instances to registered {@link DataListener}s.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public abstract class AbstractDataSourceBridge extends BaseBridgeHandler {

    private final Logger logger = LoggerFactory.getLogger(AbstractDataSourceBridge.class);
    private final List<DataListener> dataListeners = new CopyOnWriteArrayList<>();

    protected @Nullable PayloadConverter payloadConverter;

    public AbstractDataSourceBridge(Bridge bridge) {
        super(bridge);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.debug("Unsupported command '{}' received for channel '{}'", command, channelUID);
    }

    @Override
    public void dispose() {
        dataListeners.clear();
        payloadConverter = null;
        super.dispose();
    }

    public boolean registerDataListener(DataListener dataListener) {
        return !dataListeners.contains(dataListener) && dataListeners.add(dataListener);
    }

    public boolean unregisterDataListener(DataListener dataListener) {
        return dataListeners.remove(dataListener);
    }

    protected void dispatchData(byte[] bytes, @Nullable String sourceAddress, @Nullable String sourceMetadata,
            String protocol) {
        PayloadConverter converter = this.payloadConverter;
        if (converter == null) {
            logger.warn("PayloadConverter not initialized for bridge {}", getThing().getUID());
            return;
        }

        if (logger.isDebugEnabled()) {
            logger.debug("Bridge '{}' received {} bytes from {} ({}): {}", getThing().getUID(), bytes.length,
                    sourceAddress, protocol, HexUtils.bytesToHex(bytes));
        }

        ReceivedFrame frame;
        try {
            frame = converter.toFrame(bytes, sourceAddress, sourceMetadata, protocol);
        } catch (IllegalArgumentException e) {
            logger.debug("Bridge '{}' failed to decode payload from {} ({}): {}", getThing().getUID(), sourceAddress,
                    protocol, e.getMessage());
            return;
        }

        if (sourceAddress != null && isLinked(CHANNEL_LAST_SENDER)) {
            updateState(CHANNEL_LAST_SENDER, new StringType(sourceAddress));
        }

        triggerChannel(CHANNEL_DATA_RECEIVED, frame.payload());

        for (DataListener listener : dataListeners) {
            try {
                listener.onDataReceived(getThing().getUID(), frame);
            } catch (RuntimeException e) {
                logger.warn("Listener failed while processing data from bridge '{}': {}", getThing().getUID(),
                        e.getMessage(), e);
            }
        }
    }
}
