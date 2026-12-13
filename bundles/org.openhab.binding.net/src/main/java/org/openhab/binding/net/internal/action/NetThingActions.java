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
package org.openhab.binding.net.internal.action;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.net.internal.ChecksumCalculator;
import org.openhab.binding.net.internal.handler.DataHandler;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.ActionOutput;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.util.HexUtils;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Rule actions for the {@link DataHandler} thing.
 *
 * @author Pauli Anttila - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = NetThingActions.class)
@ThingActionsScope(name = "net")
@NonNullByDefault
public class NetThingActions implements ThingActions {

    private final Logger logger = LoggerFactory.getLogger(NetThingActions.class);

    private @Nullable DataHandler handler;

    @RuleAction(label = "Inject Data", description = "Injects a data payload directly into the data parser thing.")
    public void injectData(
            @ActionInput(name = "data", label = "Data", description = "Payload string to parse") @Nullable String data) {
        DataHandler localHandler = this.handler;
        if (localHandler == null) {
            logger.warn("NetThingActions handler is null, cannot inject data");
            return;
        }
        if (data == null) {
            logger.warn("NetThingActions injectData called with null data");
            return;
        }
        localHandler.injectData(data);
    }

    public static void injectData(ThingActions actions, @Nullable String data) {
        ((NetThingActions) actions).injectData(data);
    }

    @RuleAction(label = "Inject Hex Data", description = "Decodes a hexadecimal byte string and injects it into the data parser thing (enabling binary checksum verification).")
    public void injectHexData(
            @ActionInput(name = "hexData", label = "Hex Data", description = "Hexadecimal string of bytes to parse") @Nullable String hexData) {
        DataHandler localHandler = this.handler;
        if (localHandler == null) {
            logger.warn("NetThingActions handler is null, cannot inject hex data");
            return;
        }
        if (hexData == null) {
            logger.warn("NetThingActions injectHexData called with null hexData");
            return;
        }
        localHandler.injectHexData(hexData);
    }

    public static void injectHexData(ThingActions actions, @Nullable String hexData) {
        ((NetThingActions) actions).injectHexData(hexData);
    }

    @RuleAction(label = "Calculate Checksum", description = "Calculates a CRC or checksum over a hexadecimal byte string.")
    public @ActionOutput(name = "checksum", type = "java.lang.Long") Long calculateChecksum(
            @ActionInput(name = "algorithm", label = "Algorithm", description = "Checksum algorithm (e.g. CRC-16/MODBUS, CRC-16/CCITT-FALSE, CRC-32, SUM-8, LRC-8, XOR-8)") @Nullable String algorithm,
            @ActionInput(name = "hexData", label = "Hex Data", description = "Hexadecimal string of bytes to checksum") @Nullable String hexData) {
        if (algorithm == null || algorithm.isBlank()) {
            throw new IllegalArgumentException("Checksum algorithm must not be null or blank");
        }
        if (hexData == null) {
            throw new IllegalArgumentException("hexData must not be null");
        }
        byte[] bytes = HexUtils.hexToBytes(hexData.trim());
        return new ChecksumCalculator(algorithm).calculate(bytes);
    }

    public static Long calculateChecksum(ThingActions actions, @Nullable String algorithm, @Nullable String hexData) {
        return ((NetThingActions) actions).calculateChecksum(algorithm, hexData);
    }

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        if (handler instanceof DataHandler dataHandler) {
            this.handler = dataHandler;
        }
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return this.handler;
    }
}
