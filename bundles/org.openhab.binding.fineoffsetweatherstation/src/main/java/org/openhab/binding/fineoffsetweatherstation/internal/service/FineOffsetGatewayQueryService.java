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
package org.openhab.binding.fineoffsetweatherstation.internal.service;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetGatewayConfiguration;
import org.openhab.binding.fineoffsetweatherstation.internal.Utils;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.Command;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.DebugDetails;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.Protocol;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.SensorGatewayBinding;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.MeasuredValue;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.SensorDevice;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.SystemInfo;
import org.openhab.binding.fineoffsetweatherstation.internal.handler.ThingStatusListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Service to query the gateway device.
 *
 * @author Andreas Berger - Initial contribution
 */
@NonNullByDefault
public class FineOffsetGatewayQueryService extends TcpGatewayQueryService {
    private static final Protocol PROTOCOL = Protocol.DEFAULT;
    private final Logger logger = LoggerFactory.getLogger(FineOffsetGatewayQueryService.class);

    private final FineOffsetDataParser fineOffsetDataParser;

    public FineOffsetGatewayQueryService(FineOffsetGatewayConfiguration config,
            @Nullable ThingStatusListener thingStatusListener) {
        super(config, thingStatusListener);
        this.fineOffsetDataParser = new FineOffsetDataParser(PROTOCOL);
    }

    @Override
    public @Nullable String getFirmwareVersion() {
        var data = executeCommand(Command.CMD_READ_FIRMWARE_VERSION);
        if (null != data) {
            return fineOffsetDataParser.getFirmwareVersion(data);
        }
        return null;
    }

    @Override
    public @Nullable Map<SensorGatewayBinding, SensorDevice> getRegisteredSensors() {
        var data = executeCommand(Command.CMD_READ_SENSOR_ID_NEW);
        if (null == data) {
            return null;
        }
        return fineOffsetDataParser.getRegisteredSensors(data, () -> {
            @Nullable
            SystemInfo systemInfo = fetchSystemInfo();
            if (systemInfo != null) {
                return systemInfo.isUseWh24();
            }
            return null;
        });
    }

    @Override
    public @Nullable String getMacAddress() {
        // 0xff 0xff 0x26 <size> <6 bytes MAC> <checksum>
        var data = executeCommand(Command.CMD_READ_SATION_MAC);
        if (data == null || data.length < 11) {
            return null;
        }
        return Utils.toHexString(Arrays.copyOfRange(data, 4, 10), 6, ":");
    }

    @Override
    public @Nullable SystemInfo fetchSystemInfo() {
        var data = executeCommand(Command.CMD_READ_SSSS);
        if (data == null) {
            logger.debug("Unexpected response to System Info!");
            return null;
        }
        return fineOffsetDataParser.fetchSystemInfo(data);
    }

    @Override
    public @Nullable Collection<MeasuredValue> getMeasuredValues() {
        Map<String, MeasuredValue> valuePerChannel = new LinkedHashMap<>();

        byte[] data = executeCommand(Command.CMD_GW1000_LIVEDATA);
        // Live data carries nearly all measurands: without it the poll counts as failed. A failed rain read alone is
        // tolerated, as not every gateway supports it.
        if (data == null) {
            return null;
        }
        DebugDetails debugDetails = new DebugDetails(data, Command.CMD_GW1000_LIVEDATA, PROTOCOL);
        List<MeasuredValue> measuredValues = fineOffsetDataParser.getMeasuredValues(data, debugDetails);
        for (MeasuredValue measuredValue : measuredValues) {
            valuePerChannel.put(measuredValue.getChannelId(), measuredValue);
        }
        logger.trace("{}", debugDetails);

        data = executeCommand(Command.CMD_READ_RAIN);
        if (data != null) {
            debugDetails = new DebugDetails(data, Command.CMD_READ_RAIN, PROTOCOL);
            List<MeasuredValue> measuredRainValues = fineOffsetDataParser.getRainData(data, debugDetails);
            for (MeasuredValue measuredValue : measuredRainValues) {
                valuePerChannel.put(measuredValue.getChannelId(), measuredValue);
            }
            logger.trace("{}", debugDetails);
        }

        return valuePerChannel.values();
    }

    protected byte @Nullable [] executeCommand(Command command) {
        return executeCommand(command.name(), command.getPayload(), command.getSizeBytes(), command::isResponseValid);
    }
}
