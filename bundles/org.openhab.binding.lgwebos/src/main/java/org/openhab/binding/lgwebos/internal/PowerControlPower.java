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
package org.openhab.binding.lgwebos.internal;

import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.lgwebos.internal.handler.LGWebOSHandler;
import org.openhab.binding.lgwebos.internal.handler.LGWebOSTVSocket;
import org.openhab.binding.lgwebos.internal.handler.command.ServiceSubscription;
import org.openhab.binding.lgwebos.internal.handler.core.ResponseListener;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles Power Control Command.
 * Note: Connect SDK only supports powering OFF for most devices.
 *
 * @author Sebastian Prehn - Initial contribution
 * @author Cody Cutrer - Report power from webOS power state
 */
@NonNullByDefault
public class PowerControlPower extends BaseChannelHandler<String> {
    private static final int WOL_PACKET_RETRY_COUNT = 10;
    private static final int WOL_PACKET_RETRY_DELAY_MILLIS = 100;

    private final Logger logger = LoggerFactory.getLogger(PowerControlPower.class);
    private final ConfigProvider configProvider;
    private final ScheduledExecutorService scheduler;

    public PowerControlPower(ConfigProvider configProvider, ScheduledExecutorService scheduler) {
        this.configProvider = configProvider;
        this.scheduler = scheduler;
    }

    @Override
    public void onReceiveCommand(String channelId, LGWebOSHandler handler, Command command) {
        LGWebOSTVSocket socket = handler.getSocket();
        LGWebOSTVSocket.State state = socket.getState();
        if (RefreshType.REFRESH == command) {
            switch (state) {
                case REGISTERED, DISCONNECTING -> socket.getPowerState(powerStateListener(channelId, handler, socket));
                case DISCONNECTED -> handler.postUpdate(channelId, OnOffType.OFF);
                default -> {
                    // The subscription will provide the state after registration.
                }
            }
        } else if (OnOffType.ON == command) {
            switch (state) {
                case CONNECTING:
                case REGISTERING:
                    logger.debug("Received ON - TV is currently connecting.");
                    break;
                case REGISTERED: // The socket can still be registered in standby.
                case DISCONNECTING:
                case DISCONNECTED:
                    String macAddress = configProvider.getMacAddress();
                    String broadcastAddress = configProvider.getBroadcastAddress();
                    if (macAddress.isEmpty()) {
                        logger.debug("""
                                Received ON - Turning TV on via API is not supported by LG WebOS TVs. \
                                You may succeed using wake on lan (WOL). \
                                Please set the macAddress config value in Thing configuration to enable this.\
                                """);
                    } else {
                        for (int i = 0; i < WOL_PACKET_RETRY_COUNT; i++) {
                            scheduler.schedule(() -> {
                                try {
                                    if (broadcastAddress.isEmpty()) {
                                        logger.debug("Sending WOL packet to {} without broadcast address.", macAddress);
                                        WakeOnLanUtility.sendWOLPacket(macAddress);
                                    } else {
                                        logger.debug("Sending WOL packet to {} with broadcast address {}.", macAddress,
                                                broadcastAddress);
                                        WakeOnLanUtility.sendWOLPacket(macAddress, broadcastAddress);
                                    }
                                } catch (IllegalArgumentException e) {
                                    logger.debug("Failed to send WOL packet: {}", e.getMessage());
                                }
                            }, i * WOL_PACKET_RETRY_DELAY_MILLIS, TimeUnit.MILLISECONDS);
                        }
                    }
                    break;
            }
        } else if (OnOffType.OFF == command) {
            switch (state) {
                case CONNECTING:
                case REGISTERING:
                    // in both states no message will sent to TV, thus the operation won't have an effect
                    logger.debug("Received OFF - TV is currently connecting.");
                    break;
                case REGISTERED:
                    socket.powerOff(createResponseListener());
                    break;
                case DISCONNECTING:
                case DISCONNECTED:
                    logger.debug("Received OFF - TV is already off.");
                    break;
            }
        } else {
            logger.info("Only accept OnOffType, RefreshType. Type was {}.", command.getClass());
        }
    }

    @Override
    protected Optional<ServiceSubscription<String>> getSubscription(String channelId, LGWebOSHandler handler) {
        LGWebOSTVSocket socket = handler.getSocket();
        return Optional.of(socket.subscribePowerState(powerStateListener(channelId, handler, socket)));
    }

    private ResponseListener<String> powerStateListener(String channelId, LGWebOSHandler handler,
            LGWebOSTVSocket socket) {
        return new ResponseListener<>() {
            @Override
            public void onError(String error) {
                logger.debug("Could not read TV power state: {}", error);
                onSuccess(null);
            }

            @Override
            public void onSuccess(@Nullable String powerState) {
                LGWebOSTVSocket.State socketState = socket.getState();
                if (socketState == LGWebOSTVSocket.State.REGISTERED
                        || socketState == LGWebOSTVSocket.State.DISCONNECTING) {
                    State state = switch (powerState == null ? "" : powerState) {
                        case "Active", "Screen Saver", "Screen Saver Active" -> OnOffType.ON;
                        case "Active Standby", "Power Off", "Screen Off", "Suspend" -> OnOffType.OFF;
                        default -> UnDefType.UNDEF;
                    };
                    handler.postUpdate(channelId, state);
                }
            }
        };
    }

    @Override
    public void onDeviceRemoved(String channelId, LGWebOSHandler handler) {
        handler.postUpdate(channelId, OnOffType.OFF);
    }

    public interface ConfigProvider {
        String getMacAddress();

        String getBroadcastAddress();
    }
}
