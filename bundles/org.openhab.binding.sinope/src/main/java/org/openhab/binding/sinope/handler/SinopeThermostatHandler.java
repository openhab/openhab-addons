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
package org.openhab.binding.sinope.handler;

import java.io.IOException;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.sinope.SinopeBindingConstants;
import org.openhab.binding.sinope.internal.config.SinopeConfig;
import org.openhab.binding.sinope.internal.core.SinopeDataReadRequest;
import org.openhab.binding.sinope.internal.core.SinopeDataWriteRequest;
import org.openhab.binding.sinope.internal.core.appdata.SinopeHeatLevelData;
import org.openhab.binding.sinope.internal.core.appdata.SinopeOutTempData;
import org.openhab.binding.sinope.internal.core.appdata.SinopeRoomTempData;
import org.openhab.binding.sinope.internal.core.appdata.SinopeSetPointModeData;
import org.openhab.binding.sinope.internal.core.appdata.SinopeSetPointTempData;
import org.openhab.binding.sinope.internal.core.base.SinopeAnswer;
import org.openhab.binding.sinope.internal.core.base.SinopeDataAnswer;
import org.openhab.binding.sinope.internal.util.ByteUtil;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.types.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link SinopeThermostatHandler} is responsible for handling commands, which are
 * sent to one of the channels.
 *
 * @author Pascal Larin - Initial contribution
 */
@NonNullByDefault
public class SinopeThermostatHandler extends BaseThingHandler {

    private record PendingSetpointTemp(long configToken, long commandToken, double value) {
    }

    private record PendingSetpointMode(long configToken, long commandToken, int value) {
    }

    private static final int DATA_ANSWER = 0x0A;

    private Logger logger = LoggerFactory.getLogger(SinopeThermostatHandler.class);

    private final Object pendingCommandLock = new Object();
    private final AtomicLong configGeneration = new AtomicLong();
    private final AtomicLong setpointTempGeneration = new AtomicLong();
    private final AtomicLong setpointModeGeneration = new AtomicLong();
    private volatile byte[] deviceId = new byte[0];
    private volatile boolean disposed;
    private @Nullable PendingSetpointTemp pendingSetpointTemp;
    private @Nullable PendingSetpointMode pendingSetpointMode;

    public SinopeThermostatHandler(Thing thing) {
        super(thing);
    }

    private boolean isCurrentConfig(long configToken) {
        return !disposed && configGeneration.get() == configToken;
    }

    private boolean isCurrentSetpointTemp(long configToken, long commandToken) {
        return isCurrentConfig(configToken) && setpointTempGeneration.get() == commandToken;
    }

    private boolean isCurrentSetpointMode(long configToken, long commandToken) {
        return isCurrentConfig(configToken) && setpointModeGeneration.get() == commandToken;
    }

    private boolean isPollValid(SinopeGatewayHandler gateway, SinopeGatewayHandler.@Nullable PollContext pollContext,
            long configToken) {
        return isCurrentConfig(configToken) && (pollContext == null || gateway.isValidPollContext(pollContext));
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        SinopeGatewayHandler gateway = getSinopeGatewayHandler();
        if (gateway != null) {
            try {
                logger.debug("Command received {} --> {} [{}]", channelUID, command,
                        command.getClass().getSimpleName());
                if (SinopeBindingConstants.CHANNEL_SETTEMP.equals(channelUID.getId())
                        && command instanceof QuantityType<?> quantityCommand) {
                    QuantityType<?> celsiusCommand = quantityCommand.toUnit(SIUnits.CELSIUS);
                    if (celsiusCommand != null) {
                        handleSetpointTempCommand(gateway, celsiusCommand.doubleValue());
                    }
                } else if (SinopeBindingConstants.CHANNEL_SETTEMP.equals(channelUID.getId())
                        && command instanceof DecimalType decimalCommand) {
                    handleSetpointTempCommand(gateway, decimalCommand.doubleValue());
                } else if (SinopeBindingConstants.CHANNEL_SETMODE.equals(channelUID.getId())
                        && command instanceof DecimalType decimalCommand) {
                    handleSetpointModeCommand(gateway, decimalCommand.intValue());
                }
            } catch (IOException e) {
                logger.debug("Cannot handle command for channel {} because of {}", channelUID.getId(),
                        e.getLocalizedMessage());
            }
        }
    }

    private void handleSetpointTempCommand(SinopeGatewayHandler gateway, double temp)
            throws UnknownHostException, IOException {
        long configToken;
        long commandToken;
        synchronized (pendingCommandLock) {
            configToken = configGeneration.get();
            commandToken = setpointTempGeneration.incrementAndGet();
            pendingSetpointTemp = null;
        }
        setSetpointTemp(gateway, configToken, commandToken, temp);
    }

    private void handleSetpointModeCommand(SinopeGatewayHandler gateway, int mode)
            throws UnknownHostException, IOException {
        long configToken;
        long commandToken;
        synchronized (pendingCommandLock) {
            configToken = configGeneration.get();
            commandToken = setpointModeGeneration.incrementAndGet();
            pendingSetpointMode = null;
        }
        setSetpointMode(gateway, configToken, commandToken, mode);
    }

    void flushPendingCommands() {
        SinopeGatewayHandler gateway = getSinopeGatewayHandler();
        if (gateway == null || disposed) {
            return;
        }
        PendingSetpointTemp tempToSend;
        PendingSetpointMode modeToSend;
        synchronized (pendingCommandLock) {
            tempToSend = pendingSetpointTemp;
            pendingSetpointTemp = null;
            modeToSend = pendingSetpointMode;
            pendingSetpointMode = null;
        }
        if (tempToSend != null) {
            try {
                setSetpointTemp(gateway, tempToSend.configToken(), tempToSend.commandToken(), tempToSend.value());
            } catch (IOException e) {
                logger.debug("Cannot flush deferred setpoint temp command because of {}", e.getLocalizedMessage());
            }
        }
        if (modeToSend != null) {
            try {
                setSetpointMode(gateway, modeToSend.configToken(), modeToSend.commandToken(), modeToSend.value());
            } catch (IOException e) {
                logger.debug("Cannot flush deferred setpoint mode command because of {}", e.getLocalizedMessage());
            }
        }
    }

    private void deferSetpointTemp(SinopeGatewayHandler gateway, long configToken, long commandToken, double temp) {
        boolean stored = false;
        synchronized (pendingCommandLock) {
            if (isCurrentSetpointTemp(configToken, commandToken)) {
                pendingSetpointTemp = new PendingSetpointTemp(configToken, commandToken, temp);
                stored = true;
            }
        }
        if (stored && !gateway.isBusy()) {
            gateway.schedulePendingCommandsFlush();
        }
    }

    private void deferSetpointMode(SinopeGatewayHandler gateway, long configToken, long commandToken, int mode) {
        boolean stored = false;
        synchronized (pendingCommandLock) {
            if (isCurrentSetpointMode(configToken, commandToken)) {
                pendingSetpointMode = new PendingSetpointMode(configToken, commandToken, mode);
                stored = true;
            }
        }
        if (stored && !gateway.isBusy()) {
            gateway.schedulePendingCommandsFlush();
        }
    }

    private void setSetpointTemp(SinopeGatewayHandler gateway, long configToken, long commandToken, double temp)
            throws UnknownHostException, IOException {
        if (!isCurrentSetpointTemp(configToken, commandToken)) {
            return;
        }
        byte[] currentDeviceId = this.deviceId;
        if (currentDeviceId.length == 0) {
            logger.debug("Device id is not configured; skipping setpoint temp command");
            return;
        }
        if (!isCurrentSetpointTemp(configToken, commandToken)) {
            return;
        }
        if (gateway.isBusy()) {
            logger.debug("Sinopé Gateway is busy; deferring setpoint temp command ({} C)", temp);
            deferSetpointTemp(gateway, configToken, commandToken, temp);
            return;
        }

        int newTemp = (int) Math.round(temp * 100.0);

        gateway.stopPoll();
        try {
            SinopeGatewayHandler.ConnectionResult result = gateway.connectToBridgeForCommand();
            if (result == SinopeGatewayHandler.ConnectionResult.CONNECTED) {
                if (!isCurrentSetpointTemp(configToken, commandToken)) {
                    return;
                }
                logger.debug("Connected to bridge");

                SinopeDataWriteRequest req = new SinopeDataWriteRequest(gateway.newSeq(), currentDeviceId,
                        new SinopeSetPointTempData());
                ((SinopeSetPointTempData) req.getAppData()).setSetPointTemp(newTemp);

                SinopeAnswer rawAnswer = gateway.executeIfValid(req, null,
                        () -> isCurrentSetpointTemp(configToken, commandToken));
                if (!(rawAnswer instanceof SinopeDataAnswer answ)
                        || !isCurrentSetpointTemp(configToken, commandToken)) {
                    return;
                }

                if (answ.getStatus() == DATA_ANSWER) {
                    logger.debug("Setpoint temp is now: {} C", temp);
                    if (getThing().getStatus() != ThingStatus.ONLINE) {
                        updateStatus(ThingStatus.ONLINE);
                    }
                } else {
                    logger.debug("Cannot Setpoint temp, status: {}", answ.getStatus());
                }
            } else if (result == SinopeGatewayHandler.ConnectionResult.BUSY) {
                logger.debug("Sinopé Gateway became busy; deferring setpoint temp command ({} C)", temp);
                deferSetpointTemp(gateway, configToken, commandToken, temp);
            } else if (result == SinopeGatewayHandler.ConnectionResult.INACTIVE) {
                logger.debug("Sinopé Gateway is inactive; skipping setpoint temp command");
            } else if (isCurrentSetpointTemp(configToken, commandToken)) {
                logger.debug("Could not connect to bridge to update Setpoint Temp");
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "Cannot connect to bridge");
            }
        } finally {
            gateway.schedulePoll();
        }
    }

    private void setSetpointMode(SinopeGatewayHandler gateway, long configToken, long commandToken, int mode)
            throws UnknownHostException, IOException {
        if (!isCurrentSetpointMode(configToken, commandToken)) {
            return;
        }
        byte[] currentDeviceId = this.deviceId;
        if (currentDeviceId.length == 0) {
            logger.debug("Device id is not configured; skipping setpoint mode command");
            return;
        }
        if (!isCurrentSetpointMode(configToken, commandToken)) {
            return;
        }
        if (gateway.isBusy()) {
            logger.debug("Sinopé Gateway is busy; deferring setpoint mode command ({})", mode);
            deferSetpointMode(gateway, configToken, commandToken, mode);
            return;
        }

        gateway.stopPoll();
        try {
            SinopeGatewayHandler.ConnectionResult result = gateway.connectToBridgeForCommand();
            if (result == SinopeGatewayHandler.ConnectionResult.CONNECTED) {
                if (!isCurrentSetpointMode(configToken, commandToken)) {
                    return;
                }
                logger.debug("Connected to bridge");

                SinopeDataWriteRequest req = new SinopeDataWriteRequest(gateway.newSeq(), currentDeviceId,
                        new SinopeSetPointModeData());
                ((SinopeSetPointModeData) req.getAppData()).setSetPointMode((byte) mode);

                SinopeAnswer rawAnswer = gateway.executeIfValid(req, null,
                        () -> isCurrentSetpointMode(configToken, commandToken));
                if (!(rawAnswer instanceof SinopeDataAnswer answ)
                        || !isCurrentSetpointMode(configToken, commandToken)) {
                    return;
                }

                if (answ.getStatus() == DATA_ANSWER) {
                    logger.debug("Setpoint mode is now : {}", mode);
                    if (getThing().getStatus() != ThingStatus.ONLINE) {
                        updateStatus(ThingStatus.ONLINE);
                    }
                } else {
                    logger.debug("Cannot Setpoint mode, status: {}", answ.getStatus());
                }
            } else if (result == SinopeGatewayHandler.ConnectionResult.BUSY) {
                logger.debug("Sinopé Gateway became busy; deferring setpoint mode command ({})", mode);
                deferSetpointMode(gateway, configToken, commandToken, mode);
            } else if (result == SinopeGatewayHandler.ConnectionResult.INACTIVE) {
                logger.debug("Sinopé Gateway is inactive; skipping setpoint mode command");
            } else if (isCurrentSetpointMode(configToken, commandToken)) {
                logger.debug("Could not connect to bridge to update Setpoint Mode");
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "Cannot connect to bridge");
            }
        } finally {
            gateway.schedulePoll();
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        logger.debug("bridgeStatusChanged {}", bridgeStatusInfo);
        updateDeviceId();
    }

    @Override
    public void initialize() {
        logger.debug("initializeThing thing {}", getThing().getUID());
        disposed = false;
        updateDeviceId();
    }

    @Override
    public void dispose() {
        disposed = true;
        configGeneration.incrementAndGet();
        synchronized (pendingCommandLock) {
            setpointTempGeneration.incrementAndGet();
            setpointModeGeneration.incrementAndGet();
            pendingSetpointTemp = null;
            pendingSetpointMode = null;
        }
        SinopeGatewayHandler gateway = getSinopeGatewayHandler();
        if (gateway != null) {
            gateway.unregisterThermostatHandler(this);
        }
        super.dispose();
    }

    @Override
    protected void updateConfiguration(Configuration configuration) {
        super.updateConfiguration(configuration);
        updateDeviceId();
    }

    public void updateOutsideTemp(double temp) {
        updateState(SinopeBindingConstants.CHANNEL_OUTTEMP, new QuantityType<>(temp, SIUnits.CELSIUS));
    }

    public void updateRoomTemp(double temp) {
        updateState(SinopeBindingConstants.CHANNEL_INTEMP, new QuantityType<>(temp, SIUnits.CELSIUS));
    }

    public void updateSetPointTemp(double temp) {
        updateState(SinopeBindingConstants.CHANNEL_SETTEMP, new QuantityType<>(temp, SIUnits.CELSIUS));
    }

    public void updateSetPointMode(int mode) {
        updateState(SinopeBindingConstants.CHANNEL_SETMODE, new DecimalType(mode));
    }

    public void updateHeatingLevel(int heatingLevel) {
        updateState(SinopeBindingConstants.CHANNEL_HEATINGLEVEL, new DecimalType(heatingLevel));
    }

    public void update() throws UnknownHostException, IOException {
        update(null);
    }

    void update(SinopeGatewayHandler.@Nullable PollContext pollContext) throws UnknownHostException, IOException {
        long configToken = configGeneration.get();
        byte[] currentDeviceId = this.deviceId;
        SinopeGatewayHandler gateway = getSinopeGatewayHandler();
        if (currentDeviceId.length > 0 && gateway != null) {
            boolean anySuccessfulRead = false;
            if (isLinked(SinopeBindingConstants.CHANNEL_OUTTEMP)) {
                if (!isPollValid(gateway, pollContext, configToken)) {
                    return;
                }
                Double outsideTemp = readOutsideTemp(gateway, currentDeviceId, pollContext);
                if (outsideTemp != null && isPollValid(gateway, pollContext, configToken)) {
                    this.updateOutsideTemp(outsideTemp);
                    anySuccessfulRead = true;
                }
            }
            if (isLinked(SinopeBindingConstants.CHANNEL_INTEMP)) {
                if (!isPollValid(gateway, pollContext, configToken)) {
                    return;
                }
                Double roomTemp = readRoomTemp(gateway, currentDeviceId, pollContext);
                if (roomTemp != null && isPollValid(gateway, pollContext, configToken)) {
                    this.updateRoomTemp(roomTemp);
                    anySuccessfulRead = true;
                }
            }
            if (isLinked(SinopeBindingConstants.CHANNEL_SETTEMP)) {
                if (!isPollValid(gateway, pollContext, configToken)) {
                    return;
                }
                Double setpointTemp = readSetpointTemp(gateway, currentDeviceId, pollContext);
                if (setpointTemp != null && isPollValid(gateway, pollContext, configToken)) {
                    this.updateSetPointTemp(setpointTemp);
                    anySuccessfulRead = true;
                }
            }
            if (isLinked(SinopeBindingConstants.CHANNEL_SETMODE)) {
                if (!isPollValid(gateway, pollContext, configToken)) {
                    return;
                }
                Integer setpointMode = readSetpointMode(gateway, currentDeviceId, pollContext);
                if (setpointMode != null && isPollValid(gateway, pollContext, configToken)) {
                    this.updateSetPointMode(setpointMode);
                    anySuccessfulRead = true;
                }
            }
            if (isLinked(SinopeBindingConstants.CHANNEL_HEATINGLEVEL)) {
                if (!isPollValid(gateway, pollContext, configToken)) {
                    return;
                }
                Integer heatLevel = readHeatLevel(gateway, currentDeviceId, pollContext);
                if (heatLevel != null && isPollValid(gateway, pollContext, configToken)) {
                    this.updateHeatingLevel(heatLevel);
                    anySuccessfulRead = true;
                }
            }
            if (anySuccessfulRead && isPollValid(gateway, pollContext, configToken)
                    && getThing().getStatus() != ThingStatus.ONLINE) {
                updateStatus(ThingStatus.ONLINE);
            }
        } else if (isCurrentConfig(configToken)) {
            logger.error("Device id is null for Thing UID: {}", getThing().getUID());
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR);
        }
    }

    private @Nullable Double readRoomTemp(SinopeGatewayHandler gateway, byte[] currentDeviceId,
            SinopeGatewayHandler.@Nullable PollContext pollContext) throws UnknownHostException, IOException {
        logger.debug("Reading room temp for device id : {}", ByteUtil.toString(currentDeviceId));
        SinopeDataReadRequest req = new SinopeDataReadRequest(gateway.newSeq(), currentDeviceId,
                new SinopeRoomTempData());
        SinopeDataAnswer answ = (SinopeDataAnswer) gateway.execute(req, pollContext);
        if (answ.getStatus() != DATA_ANSWER) {
            logger.debug("Cannot read room temp, status: {}", answ.getStatus());
            return null;
        }
        double temp = ((SinopeRoomTempData) answ.getAppData()).getRoomTemp() / 100.0;
        logger.debug("Room temp is : {} C", temp);
        return temp;
    }

    private @Nullable Double readOutsideTemp(SinopeGatewayHandler gateway, byte[] currentDeviceId,
            SinopeGatewayHandler.@Nullable PollContext pollContext) throws UnknownHostException, IOException {
        SinopeDataReadRequest req = new SinopeDataReadRequest(gateway.newSeq(), currentDeviceId,
                new SinopeOutTempData());
        logger.debug("Reading outside temp for device id: {}", ByteUtil.toString(currentDeviceId));
        SinopeDataAnswer answ = (SinopeDataAnswer) gateway.execute(req, pollContext);
        if (answ.getStatus() != DATA_ANSWER) {
            logger.debug("Cannot read outside temp, status: {}", answ.getStatus());
            return null;
        }
        double temp = ((SinopeOutTempData) answ.getAppData()).getOutTemp() / 100.0;
        logger.debug("Outside temp is : {} C", temp);
        return temp;
    }

    private @Nullable Double readSetpointTemp(SinopeGatewayHandler gateway, byte[] currentDeviceId,
            SinopeGatewayHandler.@Nullable PollContext pollContext) throws UnknownHostException, IOException {
        SinopeDataReadRequest req = new SinopeDataReadRequest(gateway.newSeq(), currentDeviceId,
                new SinopeSetPointTempData());
        logger.debug("Reading Set Point temp for device id: {}", ByteUtil.toString(currentDeviceId));
        SinopeDataAnswer answ = (SinopeDataAnswer) gateway.execute(req, pollContext);
        if (answ.getStatus() != DATA_ANSWER) {
            logger.debug("Cannot read setpoint temp, status: {}", answ.getStatus());
            return null;
        }
        double temp = ((SinopeSetPointTempData) answ.getAppData()).getSetPointTemp() / 100.0;
        logger.debug("Setpoint temp is : {} C", temp);
        return temp;
    }

    private @Nullable Integer readSetpointMode(SinopeGatewayHandler gateway, byte[] currentDeviceId,
            SinopeGatewayHandler.@Nullable PollContext pollContext) throws UnknownHostException, IOException {
        SinopeDataReadRequest req = new SinopeDataReadRequest(gateway.newSeq(), currentDeviceId,
                new SinopeSetPointModeData());
        logger.debug("Reading Set Point mode for device id: {}", ByteUtil.toString(currentDeviceId));
        SinopeDataAnswer answ = (SinopeDataAnswer) gateway.execute(req, pollContext);
        if (answ.getStatus() != DATA_ANSWER) {
            logger.debug("Cannot read setpoint mode, status: {}", answ.getStatus());
            return null;
        }
        int mode = ((SinopeSetPointModeData) answ.getAppData()).getSetPointMode();
        logger.debug("Setpoint mode is : {}", mode);
        return mode;
    }

    private @Nullable Integer readHeatLevel(SinopeGatewayHandler gateway, byte[] currentDeviceId,
            SinopeGatewayHandler.@Nullable PollContext pollContext) throws UnknownHostException, IOException {
        SinopeDataReadRequest req = new SinopeDataReadRequest(gateway.newSeq(), currentDeviceId,
                new SinopeHeatLevelData());
        logger.debug("Reading Heat Level for device id: {}", ByteUtil.toString(currentDeviceId));
        SinopeDataAnswer answ = (SinopeDataAnswer) gateway.execute(req, pollContext);
        if (answ.getStatus() != DATA_ANSWER) {
            logger.debug("Cannot read heat level, status: {}", answ.getStatus());
            return null;
        }
        int level = ((SinopeHeatLevelData) answ.getAppData()).getHeatLevel();
        logger.debug("Heating level is  : {}", level);
        return level;
    }

    private synchronized void updateDeviceId() {
        String sDeviceId = (String) getConfig().get(SinopeBindingConstants.CONFIG_PROPERTY_DEVICE_ID);
        byte @Nullable [] converted = sDeviceId != null ? SinopeConfig.convert(sDeviceId) : null;
        if (converted == null || converted.length == 0) {
            this.deviceId = new byte[0];
            configGeneration.incrementAndGet();
            synchronized (pendingCommandLock) {
                setpointTempGeneration.incrementAndGet();
                setpointModeGeneration.incrementAndGet();
                pendingSetpointTemp = null;
                pendingSetpointMode = null;
            }
            logger.debug("Invalid Device id, cannot convert id: {}", sDeviceId);
            if (!disposed) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Invalid Device id");
            }
            return;
        }
        if (!Arrays.equals(this.deviceId, converted)) {
            this.deviceId = converted;
            configGeneration.incrementAndGet();
            synchronized (pendingCommandLock) {
                setpointTempGeneration.incrementAndGet();
                setpointModeGeneration.incrementAndGet();
                pendingSetpointTemp = null;
                pendingSetpointMode = null;
            }
        }
        updateProperty(SinopeBindingConstants.CONFIG_PROPERTY_DEVICE_ID, ByteUtil.toString(this.deviceId).trim());

        Bridge bridge = getBridge();
        if (bridge == null) {
            logger.debug("Bridge unavailable while initializing Thing: {}", thing.getUID());
            return;
        }
        SinopeGatewayHandler handler = getSinopeGatewayHandler();
        if (handler != null) {
            handler.registerThermostatHandler(this);
        }
        if (!disposed) {
            updateStatus(ThingStatus.ONLINE);
        }
    }

    private @Nullable SinopeGatewayHandler getSinopeGatewayHandler() {
        Bridge bridge = this.getBridge();
        if (bridge != null) {
            return (SinopeGatewayHandler) bridge.getHandler();
        } else {
            return null;
        }
    }
}
