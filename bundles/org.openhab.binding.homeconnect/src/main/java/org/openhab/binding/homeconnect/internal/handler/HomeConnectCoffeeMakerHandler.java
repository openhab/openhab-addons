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
package org.openhab.binding.homeconnect.internal.handler;

import static java.util.Map.entry;
import static org.openhab.binding.homeconnect.internal.HomeConnectBindingConstants.*;

import java.util.Map;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.homeconnect.internal.client.HomeConnectApiClient;
import org.openhab.binding.homeconnect.internal.client.exception.ApplianceOfflineException;
import org.openhab.binding.homeconnect.internal.client.exception.AuthorizationException;
import org.openhab.binding.homeconnect.internal.client.exception.CommunicationException;
import org.openhab.binding.homeconnect.internal.client.model.Data;
import org.openhab.binding.homeconnect.internal.type.HomeConnectDynamicStateDescriptionProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * The {@link HomeConnectCoffeeMakerHandler} is responsible for handling commands, which are
 * sent to one of the channels of a coffee machine.
 *
 * @author Jonas Brüstel - Initial contribution
 */
@NonNullByDefault
public class HomeConnectCoffeeMakerHandler extends AbstractHomeConnectThingHandler {

    // Beverage counter status key to channel id. The appliance pushes these as STATUS events when a
    // beverage is started, and not every coffee machine supports every counter.
    private static final Map<String, String> BEVERAGE_COUNTERS = Map.ofEntries(
            entry(STATUS_COFFEEMAKER_COUNTER_COFFEE, CHANNEL_COFFEEMAKER_COUNTER_COFFEE),
            entry(STATUS_COFFEEMAKER_COUNTER_POWDER_COFFEE, CHANNEL_COFFEEMAKER_COUNTER_POWDER_COFFEE),
            entry(STATUS_COFFEEMAKER_COUNTER_HOT_WATER, CHANNEL_COFFEEMAKER_COUNTER_HOT_WATER),
            entry(STATUS_COFFEEMAKER_COUNTER_HOT_WATER_CUPS, CHANNEL_COFFEEMAKER_COUNTER_HOT_WATER_CUPS),
            entry(STATUS_COFFEEMAKER_COUNTER_HOT_MILK, CHANNEL_COFFEEMAKER_COUNTER_HOT_MILK),
            entry(STATUS_COFFEEMAKER_COUNTER_FROTHY_MILK, CHANNEL_COFFEEMAKER_COUNTER_FROTHY_MILK),
            entry(STATUS_COFFEEMAKER_COUNTER_MILK, CHANNEL_COFFEEMAKER_COUNTER_MILK),
            entry(STATUS_COFFEEMAKER_COUNTER_COFFEE_AND_MILK, CHANNEL_COFFEEMAKER_COUNTER_COFFEE_AND_MILK),
            entry(STATUS_COFFEEMAKER_COUNTER_RISTRETTO_ESPRESSO, CHANNEL_COFFEEMAKER_COUNTER_RISTRETTO_ESPRESSO));

    public HomeConnectCoffeeMakerHandler(Thing thing,
            HomeConnectDynamicStateDescriptionProvider dynamicStateDescriptionProvider) {
        super(thing, dynamicStateDescriptionProvider);
    }

    @Override
    protected void configureChannelUpdateHandlers(Map<String, ChannelUpdateHandler> handlers) {
        // register default update handlers
        handlers.put(CHANNEL_OPERATION_STATE, defaultOperationStateChannelUpdateHandler());
        handlers.put(CHANNEL_POWER_STATE, defaultPowerStateChannelUpdateHandler());
        handlers.put(CHANNEL_REMOTE_START_ALLOWANCE_STATE, defaultRemoteStartAllowanceChannelUpdateHandler());
        handlers.put(CHANNEL_LOCAL_CONTROL_ACTIVE_STATE, defaultLocalControlActiveStateChannelUpdateHandler());
        handlers.put(CHANNEL_SELECTED_PROGRAM_STATE, defaultSelectedProgramStateUpdateHandler());
        handlers.put(CHANNEL_ACTIVE_PROGRAM_STATE, defaultActiveProgramStateUpdateHandler());

        // register beverage counter update handlers
        BEVERAGE_COUNTERS.forEach((status, channelId) -> handlers.put(channelId, beverageCounterUpdateHandler(status)));
    }

    @Override
    protected void configureEventHandlers(Map<String, EventHandler> handlers) {
        // register default SSE event handlers
        handlers.put(EVENT_REMOTE_CONTROL_START_ALLOWED,
                defaultBooleanEventHandler(CHANNEL_REMOTE_START_ALLOWANCE_STATE));
        handlers.put(EVENT_LOCAL_CONTROL_ACTIVE, defaultBooleanEventHandler(CHANNEL_LOCAL_CONTROL_ACTIVE_STATE));
        handlers.put(EVENT_SELECTED_PROGRAM, defaultSelectedProgramStateEventHandler());
        handlers.put(EVENT_COFFEEMAKER_BEAN_CONTAINER_EMPTY,
                defaultEventPresentStateEventHandler(CHANNEL_COFFEEMAKER_BEAN_CONTAINER_EMPTY_STATE));
        handlers.put(EVENT_COFFEEMAKER_DRIP_TRAY_FULL,
                defaultEventPresentStateEventHandler(CHANNEL_COFFEEMAKER_DRIP_TRAY_FULL_STATE));
        handlers.put(EVENT_COFFEEMAKER_WATER_TANK_EMPTY,
                defaultEventPresentStateEventHandler(CHANNEL_COFFEEMAKER_WATER_TANK_EMPTY_STATE));
        handlers.put(EVENT_ACTIVE_PROGRAM, defaultActiveProgramEventHandler());
        handlers.put(EVENT_POWER_STATE, defaultPowerStateEventHandler());
        handlers.put(EVENT_OPERATION_STATE, defaultOperationStateEventHandler());

        // register coffee maker specific SSE event handlers
        handlers.put(EVENT_PROGRAM_PROGRESS, event -> {
            if (event.getValue() == null || event.getValueAsInt() == 0) {
                getLinkedChannel(CHANNEL_PROGRAM_PROGRESS_STATE)
                        .ifPresent(c -> updateState(c.getUID(), UnDefType.UNDEF));
            } else {
                defaultPercentQuantityTypeEventHandler(CHANNEL_PROGRAM_PROGRESS_STATE).handle(event);
            }
        });

        // register beverage counter SSE event handlers
        BEVERAGE_COUNTERS
                .forEach((status, channelId) -> handlers.put(status, beverageCounterEventHandler(status, channelId)));
    }

    private EventHandler beverageCounterEventHandler(String status, String channelId) {
        return event -> getLinkedChannel(channelId).ifPresent(channel -> {
            if (event.getValue() == null) {
                updateState(channel.getUID(), UnDefType.UNDEF);
            } else {
                updateState(channel.getUID(), beverageCounterState(status, event.getValueAsInt()));
            }
        });
    }

    private ChannelUpdateHandler beverageCounterUpdateHandler(String status) {
        return (channelUID, cache) -> updateState(channelUID, cache.putIfAbsentAndGet(channelUID, () -> {
            Optional<HomeConnectApiClient> apiClient = getApiClient();
            if (apiClient.isPresent()) {
                Data data = apiClient.get().getBeverageCounter(getThingHaId(), status);
                if (data.getValue() != null) {
                    return beverageCounterState(status, data.getValueAsInt());
                }
            }
            return UnDefType.UNDEF;
        }));
    }

    private static State beverageCounterState(String status, int value) {
        // Every counter is a number of cups, except hot water, which the API reports in millilitres.
        return STATUS_COFFEEMAKER_COUNTER_HOT_WATER.equals(status)
                ? new QuantityType<>(value, MetricPrefix.MILLI(Units.LITRE))
                : new DecimalType(value);
    }

    @Override
    protected void handleCommand(ChannelUID channelUID, Command command, HomeConnectApiClient apiClient)
            throws CommunicationException, AuthorizationException, ApplianceOfflineException {
        super.handleCommand(channelUID, command, apiClient);

        // turn coffee maker on and standby
        handlePowerCommand(channelUID, command, apiClient, STATE_POWER_STANDBY);
    }

    @Override
    public String toString() {
        return "HomeConnectCoffeeMakerHandler [haId: " + getThingHaId() + "]";
    }

    @Override
    protected void resetProgramStateChannels(boolean offline) {
        super.resetProgramStateChannels(offline);
        getLinkedChannel(CHANNEL_PROGRAM_PROGRESS_STATE).ifPresent(c -> updateState(c.getUID(), UnDefType.UNDEF));
        getLinkedChannel(CHANNEL_ACTIVE_PROGRAM_STATE).ifPresent(c -> updateState(c.getUID(), UnDefType.UNDEF));
    }
}
