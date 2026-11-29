/*
 * Copyright (c) 2010-2025 Contributors to the openHAB project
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
package org.openhab.binding.tapocontrol.internal.devices.wifi.smartswitchmodule;

import static org.openhab.binding.tapocontrol.internal.constants.TapoComConstants.*;
import static org.openhab.binding.tapocontrol.internal.constants.TapoThingConstants.*;
import static org.openhab.binding.tapocontrol.internal.helpers.utils.TypeUtils.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Timer;
import java.util.TimerTask;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.tapocontrol.internal.devices.dto.TapoBaseDeviceData;
import org.openhab.binding.tapocontrol.internal.devices.dto.TapoChildDeviceData;
import org.openhab.binding.tapocontrol.internal.devices.dto.TapoChildList;
import org.openhab.binding.tapocontrol.internal.devices.wifi.TapoBaseDeviceHandler;
import org.openhab.binding.tapocontrol.internal.dto.TapoRequest;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * TAPO Smart-Plug-Device.
 *
 * @author Manfred Kraemer - Initial contribution
 */
@NonNullByDefault
public class TapoSmartSwitchModuleHandler extends TapoBaseDeviceHandler {
    private static final String ACTIVE = "active";
    private final Logger logger = LoggerFactory.getLogger(TapoSmartSwitchModuleHandler.class);
    private TapoChildList tapoChildList = new TapoChildList();
    private final String CLOSE_COMMAND = "close";
    private final String OPEN_COMMAND = "open";
    private final String PAUSE_COMMAND = "pause";
    private final int MAX_CLOSE = 0;
    private final int MAX_OPEN = 100;
    private final int MOTOR_CHILD_POSITION = 3;
    private Timer offTimer = new Timer();

    /**
     * Constructor
     *
     * @param thing Thing object representing device
     */
    public TapoSmartSwitchModuleHandler(Thing thing) {
        super(thing);
    }

    /**
     * Function called by {@link org.openhab.binding.tapocontrol.internal.api.TapoDeviceConnector} if new data were
     * received
     *
     * @param queryCommand command where new data belong to
     */
    @Override
    public void newDataResult(String queryCommand) {
        super.newDataResult(queryCommand);
        switch (queryCommand) {
            case DEVICE_CMD_GETINFO:
                baseDeviceData = connector.getResponseData(TapoBaseDeviceData.class);
                updateChannels(baseDeviceData);
                break;
            case DEVICE_CMD_GETCHILDDEVICELIST:
                tapoChildList = connector.getResponseData(TapoChildList.class);
                updateChildDevices(tapoChildList);
                break;
            default:
                logger.warn("({}) unhandled queryCommand '{}'", uid, queryCommand);
        }
    }

    /**
     * 30
     * query device Properties
     */
    @Override
    public void queryDeviceData() {
        deviceError.reset();
        if (isLoggedIn(LOGIN_RETRIES)) {
            List<TapoRequest> requests = new ArrayList<>();
            requests.add(new TapoRequest(DEVICE_CMD_GETINFO));
            requests.add(new TapoRequest(DEVICE_CMD_GETCHILDDEVICELIST));
            connector.sendMultipleRequest(requests);
        }
    }

    /**
     * Get ChildData by position (index)
     */
    private Optional<TapoChildDeviceData> getChildData(int position) {
        return tapoChildList.getChildDeviceList().stream().filter(child -> child.getPosition() == position).findFirst();
    }

    /*****************************
     * HANDLE COMMANDS
     *****************************/

    /**
     * handle command sent to device
     *
     * @param channelUID channelUID command is sent to
     * @param command command to be sent
     */
    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        /* perform actions */
        if (command instanceof RefreshType) {
            queryDeviceData();
        } else if (command instanceof OnOffType) {
            handleOnOffCommand(channelUID, command);
        } else if (command instanceof PercentType) {
            handlePercentCommand(channelUID, command);
        } else if (command instanceof UpDownType) {
            handleUpDownCommand(channelUID, command);
        } else if (command instanceof StopMoveType) {
            handleStopCommand(channelUID, command);
        } else {
            logger.warn("({}) command type '{}' not supported for channel '{}'", uid, command, channelUID.getId());
        }
    }

    /**
     * Handles command if it is of type OnOff
     *
     * @param channelUID id of the channel
     * @param command ON or OFF
     */
    private void handleOnOffCommand(ChannelUID channelUID, Command command) {
        String id = channelUID.getIdWithoutGroup();
        Boolean targetState = command == OnOffType.ON ? Boolean.TRUE : Boolean.FALSE;
        if (id.startsWith(CHANNEL_OUTPUT)) {
            Integer index = Integer.valueOf(id.replace(CHANNEL_OUTPUT, ""));
            switchOnOff(targetState, index);
        }
    }

    /**
     * handles command if it is of type UpDownType
     *
     * @param channelUID id of the channel
     * @param command UP/DOWN
     */
    private void handleUpDownCommand(ChannelUID channelUID, Command command) {
        String targetCommand;
        if (command == UpDownType.UP) {
            targetCommand = OPEN_COMMAND;
        } else if (command == UpDownType.DOWN) {
            targetCommand = CLOSE_COMMAND;
        } else {
            targetCommand = PAUSE_COMMAND;
        }
        goUpDown(targetCommand);
    }

    /**
     * handles command if it is of type StopMoveType
     *
     * @param channelUID id of the channel
     * @param command STOP/MOVE
     */
    private void handleStopCommand(ChannelUID channelUID, Command command) {
        if (command == StopMoveType.STOP) {
            goUpDown(PAUSE_COMMAND);
        }
    }

    private void handlePercentCommand(ChannelUID channelUID, Command command) {

        if (command instanceof PercentType percentCommand) {
            Float percent = percentCommand.floatValue();
            SetTargetPosition(percent.intValue()); // 0..100% = 0..100
        } else if (command instanceof DecimalType decimalCommand) {
            SetTargetPosition(decimalCommand.intValue());
        }
    }

    /*****************************
     * SEND COMMANDS
     *****************************/

    /**
     * Switch child On or Off
     *
     * @param on if true device will switch on. Otherwise switch off
     * @param index index of child device
     */
    protected void switchOnOff(boolean on, int index) {
        getChildData(index).ifPresent(child -> {
            if (child.getActiveStatus().equals(ACTIVE)) {
                child.setDeviceOn(on);
                connector.sendChildCommand(child, true);
            }
        });
    }

    /**
     * Move rollershutter by sending MotorStatus to S112
     *
     * @param upDown open/close/pause command
     */
    protected void goUpDown(String upDown) {
        getChildData(3).ifPresent(child -> {
            if (child.getActiveStatus().equals(ACTIVE)) {
                child.setMotorStatus(upDown);
                if (upDown.equals(CLOSE_COMMAND)) {
                    child.setTargetPosition(MAX_CLOSE);
                } else {
                    child.setTargetPosition(MAX_OPEN);
                }
                connector.sendChildCommand(child, true);
            }
        });
    }

    /**
     * Move rollershutter by sending MotorStatus open/close to the device
     * and stop the device after a time calculated by the fullActionTime from the device
     * and the position to move (difference between current position and target position)
     *
     * @param targetPosition target position from channel
     */
    protected void SetTargetPosition(int targetPosition) {
        // invert target position
        int invTargetPosition = 100 - targetPosition;
        getChildData(MOTOR_CHILD_POSITION).ifPresent(child -> {
            if (child.getActiveStatus().equals(ACTIVE)) {
                int maxTime = child.getFullActionTime();
                int currentPos = child.getCurrentPosition();
                child.setTargetPosition(invTargetPosition);
                // if current position bigger then target position send open command
                if (currentPos > invTargetPosition) {
                    child.setMotorStatus(CLOSE_COMMAND);
                    connector.sendChildCommand(child, true);
                    logger.debug("Close rollershutter with target position: {}", invTargetPosition);
                    // start timer to switch off movement after calculated time
                    int movetime = (int) ((currentPos - invTargetPosition) * maxTime / 100.0);
                    startOffTimer(movetime);
                    logger.debug("Off Timer scheduled with {} msec", movetime);

                }
                // if current position less then target position send close command
                if (child.getCurrentPosition() < invTargetPosition) {
                    child.setMotorStatus(OPEN_COMMAND);
                    connector.sendChildCommand(child, true);
                    logger.debug("Open rollershutter with target position: {}", invTargetPosition);
                    int movetime = (int) ((invTargetPosition - currentPos) * maxTime / 100.0);
                    startOffTimer(movetime);
                    logger.debug("Off Timer scheduled with {} msec", movetime);
                }
            }
        });
    }

    private void startOffTimer(int movetime) {
        TimerTask offTask = new TimerTask() {
            @Override
            public void run() {
                getChildData(MOTOR_CHILD_POSITION).ifPresent(child -> {
                    child.setMotorStatus(PAUSE_COMMAND);
                    connector.sendChildCommand(child, true);
                    logger.debug("Switcch off rollershutter");
                    offTimer.cancel();
                });
            }
        };
        offTimer = new Timer();
        offTimer.schedule(offTask, movetime);
    }

    /*****************************
     * UPDATE CHANNELS
     *
     *****************************/

    /**
     * Set all device Childs data to device
     */
    public void updateChildDevices(TapoChildList hostData) {
        hostData.getChildDeviceList().forEach(child -> {
            updateChildDevice(child.getPosition(), child);
        });
    }

    /**
     * Set data to child with index (position) x
     */
    public void updateChildDevice(int index, TapoChildDeviceData child) {
        switch (index) {
            case 1: // switch mode
                if (child.getActiveStatus().equals(ACTIVE)) {
                    updateState(getChannelID(CHANNEL_GROUP_SMART_SWITCH_MODULE, CHANNEL_OUTPUT + index),
                            getOnOffType(child.isOn()));
                }
                break;
            case 2: // switch mode
                if (child.getActiveStatus().equals(ACTIVE)) {
                    updateState(getChannelID(CHANNEL_GROUP_SMART_SWITCH_MODULE, CHANNEL_OUTPUT + index),
                            getOnOffType(child.isOn()));
                }
                break;
            case 3: // motor mode
                if (child.getActiveStatus().equals(ACTIVE)) {
                    updateState(getChannelID(CHANNEL_GROUP_SMART_SWITCH_MODULE, CHANNEL_ROLLERSHUTTER),
                            getPercentType(100 - child.getCurrentPosition()));
                }
                break;
        }
    }

    /**
     * Update Channels
     */
    protected void updateChannels(TapoBaseDeviceData deviceData) {
        updateState(getChannelID(CHANNEL_GROUP_DEVICE, CHANNEL_WIFI_STRENGTH),
                getDecimalType(deviceData.getSignalLevel()));
    }
}
