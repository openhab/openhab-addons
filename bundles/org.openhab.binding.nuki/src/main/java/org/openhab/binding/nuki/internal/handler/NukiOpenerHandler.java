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
package org.openhab.binding.nuki.internal.handler;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.nuki.internal.configuration.NukiDeviceConfiguration;
import org.openhab.binding.nuki.internal.constants.NukiBindingConstants;
import org.openhab.binding.nuki.internal.constants.OpenerAction;
import org.openhab.binding.nuki.internal.dataexchange.BridgeLockActionResponse;
import org.openhab.binding.nuki.internal.dataexchange.NukiHttpClient;
import org.openhab.binding.nuki.internal.dto.BridgeApiDeviceStateDto;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.types.Command;

/**
 * Thing handler for Nuki Opener
 *
 * @author Jan Vybíral - Initial contribution
 */
@NonNullByDefault
public class NukiOpenerHandler extends AbstractNukiDeviceHandler<NukiDeviceConfiguration> {

    public NukiOpenerHandler(Thing thing, boolean readOnly) {
        super(thing, readOnly);
    }

    private volatile Instant lastRingAction = Instant.EPOCH;

    @Override
    protected void publishDeviceState(BridgeApiDeviceStateDto state) {
        updateState(NukiBindingConstants.CHANNEL_OPENER_LOW_BATTERY, state.isBatteryCritical(), OnOffType::from);
        updateState(NukiBindingConstants.CHANNEL_OPENER_STATE, state.getState(), DecimalType::new);
        updateState(NukiBindingConstants.CHANNEL_OPENER_MODE, state.getMode(), DecimalType::new);
        updateState(NukiBindingConstants.CHANNEL_OPENER_RING_ACTION_TIMESTAMP, state.getRingactionTimestamp(),
                this::toDateTime);

        if (Objects.equals(state.getRingactionState(), true)
                && Duration.between(lastRingAction, Instant.now()).getSeconds() > 30) {
            triggerChannel(NukiBindingConstants.CHANNEL_OPENER_RING_ACTION_STATE, NukiBindingConstants.EVENT_RINGING);
            lastRingAction = Instant.now();
        }
    }

    @Override
    protected int getDeviceType(NukiDeviceConfiguration configuration) {
        return NukiBindingConstants.DEVICE_OPENER;
    }

    @Override
    protected @Nullable BridgeLockActionResponse sendDeviceCommand(NukiHttpClient client,
            NukiDeviceConfiguration configuration, BooleanSupplier active, ChannelUID channelUID, Command command) {
        if (NukiBindingConstants.CHANNEL_OPENER_STATE.equals(channelUID.getId())
                && command instanceof DecimalType decimal) {
            OpenerAction action = OpenerAction.fromAction(decimal.intValue());
            if (action != null) {
                return client.getOpenerAction(configuration.nukiId, action, active);
            }
        }
        return null;
    }

    @Override
    protected Class<NukiDeviceConfiguration> getConfigurationClass() {
        return NukiDeviceConfiguration.class;
    }
}
