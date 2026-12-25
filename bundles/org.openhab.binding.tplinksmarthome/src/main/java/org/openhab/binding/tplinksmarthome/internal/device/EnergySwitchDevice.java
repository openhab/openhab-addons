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
package org.openhab.binding.tplinksmarthome.internal.device;

import static org.openhab.binding.tplinksmarthome.internal.TPLinkSmartHomeBindingConstants.*;

import javax.measure.Quantity;
import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.tplinksmarthome.internal.Commands;
import org.openhab.binding.tplinksmarthome.internal.model.Realtime;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * TP-Link Smart Home Switch device that also can measure energy usage.
 *
 * @author Hilbrand Bouwkamp - Initial contribution
 */
@NonNullByDefault
public class EnergySwitchDevice extends SwitchDevice {

    @Override
    public String getUpdateCommand() {
        return Commands.getRealtimeAndSysinfo();
    }

    @Override
    public State updateChannel(ChannelUID channelUid, DeviceState deviceState) {
        final State state;
        final String matchChannelId = channelUid.isInGroup() ? channelUid.getIdWithoutGroup() : channelUid.getId();

        if (CHANNELS_ENERGY.contains(matchChannelId)) {
            state = updateEnergyChannel(matchChannelId, deviceState.getRealtime());
        } else {
            state = super.updateChannel(channelUid, deviceState);
        }
        return state;
    }

    /**
     * Gets the state for an energy channel.
     *
     * @param channelId Id of the energy channel to get the state
     * @param realtime data object containing the data from the device
     * @return state object for the given channel
     */
    protected State updateEnergyChannel(String channelId, Realtime realtime) {
        return switch (channelId) {
            case CHANNEL_ENERGY_CURRENT -> quantity(realtime.getCurrent(), Units.AMPERE);
            case CHANNEL_ENERGY_TOTAL -> quantity(realtime.getTotal(), Units.KILOWATT_HOUR);
            case CHANNEL_ENERGY_VOLTAGE -> quantity(realtime.getVoltage(), Units.VOLT);
            case CHANNEL_ENERGY_POWER -> quantity(realtime.getPower(), Units.WATT);
            default -> UnDefType.UNDEF;
        };
    }

    /**
     * @return the value, or UNDEF if the device doesn't report it
     */
    static <Q extends Quantity<Q>> State quantity(@Nullable Double value, Unit<Q> unit) {
        return value == null ? UnDefType.UNDEF : new QuantityType<>(value, unit);
    }
}
