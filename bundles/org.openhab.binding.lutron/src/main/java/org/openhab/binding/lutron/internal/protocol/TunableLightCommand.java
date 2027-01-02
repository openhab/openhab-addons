/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.lutron.internal.protocol;

import java.util.function.IntFunction;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.lutron.internal.handler.LeapBridgeHandler;
import org.openhab.binding.lutron.internal.protocol.leap.LeapCommand;
import org.openhab.binding.lutron.internal.protocol.lip.LutronCommandType;
import org.openhab.binding.lutron.internal.protocol.lip.LutronOperation;
import org.openhab.binding.lutron.internal.protocol.lip.TargetType;

/**
 * A LEAP command for a zone with color or white tuning. LIP has no such commands.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class TunableLightCommand extends LutronCommandNew {
    /** The setting that a command changes. A color includes the level. */
    public enum Setting {
        LEVEL,
        COLOR,
        COLOR_TEMPERATURE,
        WARM_DIM
    }

    private final Setting setting;
    private final IntFunction<String> request;

    /**
     * @param request builds the LEAP request for a zone ID
     */
    public TunableLightCommand(int integrationId, Setting setting, IntFunction<String> request) {
        super(TargetType.DIMMER, LutronOperation.EXECUTE, LutronCommandType.OUTPUT, integrationId);
        this.setting = setting;
        this.request = request;
    }

    public Setting getSetting() {
        return setting;
    }

    @Override
    public String lipCommand() {
        throw new UnsupportedOperationException("LIP has no color tuning commands");
    }

    @Override
    public @Nullable LeapCommand leapCommand(LeapBridgeHandler bridgeHandler, @Nullable Integer leapZone) {
        return leapZone == null ? null : new LeapCommand(request.apply(leapZone));
    }
}
