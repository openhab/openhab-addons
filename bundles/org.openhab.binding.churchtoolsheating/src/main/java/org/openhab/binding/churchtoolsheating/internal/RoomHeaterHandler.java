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
package org.openhab.binding.churchtoolsheating.internal;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemNotFoundException;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.events.ItemEventFactory;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.link.ItemChannelLinkRegistry;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link RoomHeaterHandler} handles heating automation for a single ChurchTools room resource.
 *
 * @author itseogo - Initial contribution
 */
@NonNullByDefault
public class RoomHeaterHandler extends BaseThingHandler {

    private final Logger logger = LoggerFactory.getLogger(RoomHeaterHandler.class);

    private @Nullable ScheduledFuture<?> pollingJob;
    private double currentTemp = 20.0;
    private double targetTemp = 20.0;
    private boolean summerMode = false;
    private boolean heatingEnabled = true;
    private boolean targetTempReceived = false;
    private boolean currentTempReceived = false;
    private boolean heatingEnabledReceived = false;
    private boolean summerModeReceived = false;
    private @Nullable OnOffType relayState = null;
    private OnOffType targetRelayState = OnOffType.OFF;

    private @Nullable ZonedDateTime manualOverrideUntil = null;
    private @Nullable BigDecimal expectedHvacMode = null;
    private @Nullable Double expectedActuatorTargetTemp = null;
    private OnOffType previousTargetRelayState = OnOffType.OFF;
    private @Nullable ZonedDateTime latchedHeatingEventStart = null;
    private @Nullable ZonedDateTime latchedVorlaufZeit = null;

    private @Nullable List<ChurchToolsAPI.Booking> cachedBookings = null;
    private long lastApiFetchTime = 0;

    private volatile @Nullable EventPublisher eventPublisher = null;
    private volatile @Nullable ItemChannelLinkRegistry linkRegistry = null;
    private volatile @Nullable ItemRegistry itemRegistry = null;

    public RoomHeaterHandler(Thing thing) {
        super(thing);
    }

    public void setEventPublisher(@Nullable EventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    public void setItemChannelLinkRegistry(@Nullable ItemChannelLinkRegistry linkRegistry) {
        this.linkRegistry = linkRegistry;
    }

    public void setItemRegistry(@Nullable ItemRegistry itemRegistry) {
        this.itemRegistry = itemRegistry;
    }

    private @Nullable Double parseTemperatureState(@Nullable State state) {
        if (state instanceof QuantityType<?> quantityState) {
            return quantityState.toBigDecimal().doubleValue();
        } else if (state instanceof DecimalType decimalState) {
            return decimalState.toBigDecimal().doubleValue();
        } else if (state instanceof StringType) {
            try {
                return Double.parseDouble(state.toString().replaceAll("[^0-9.-]", ""));
            } catch (NumberFormatException e) {
                logger.debug("Could not parse temperature state '{}'", state);
            }
        }
        return null;
    }

    private @Nullable State getChannelItemState(String channelId) {
        ItemChannelLinkRegistry linkReg = this.linkRegistry;
        if (linkReg != null) {
            ChannelUID channelUID = new ChannelUID(getThing().getUID(), channelId);
            Set<Item> items = linkReg.getLinkedItems(channelUID);
            for (Item item : items) {
                State st = item.getState();
                if (!(st instanceof UnDefType)) {
                    return st;
                }
            }
        }
        return null;
    }

    private @Nullable State getConfiguredItemState(String configKey) {
        Object cfg = getConfig().get(configKey);
        if (cfg != null) {
            String itemName = cfg.toString().trim();
            if (!itemName.isEmpty()) {
                ItemRegistry itemReg = this.itemRegistry;
                if (itemReg != null) {
                    try {
                        Item item = itemReg.getItem(itemName);
                        State st = item.getState();
                        if (!(st instanceof UnDefType)) {
                            return st;
                        }
                    } catch (ItemNotFoundException e) {
                        // ignore
                    }
                }
            }
        }
        return null;
    }

    private void syncInputParametersFromItems() {
        // 1. Target Temperature (Sollwert Vorlauf)
        if (!targetTempReceived) {
            State targetState = getChannelItemState(ChurchToolsHeatingBindingConstants.CHANNEL_TARGET_TEMPERATURE);
            Double parsedTarget = parseTemperatureState(targetState);
            if (parsedTarget != null && parsedTarget > 0) {
                this.targetTemp = parsedTarget;
            }
        }

        // 2. Current Temperature (Ist-Temperatur via knxCurrentTempItem or Channel)
        if (!currentTempReceived) {
            State currentState = getConfiguredItemState("knxCurrentTempItem");
            if (currentState == null) {
                currentState = getChannelItemState(ChurchToolsHeatingBindingConstants.CHANNEL_CURRENT_TEMPERATURE);
            }
            Double parsedCurrent = parseTemperatureState(currentState);
            if (parsedCurrent != null && parsedCurrent > 0) {
                this.currentTemp = parsedCurrent;
            }
        }

        // 3. Heating Enabled
        if (!heatingEnabledReceived) {
            State enabledState = getChannelItemState(ChurchToolsHeatingBindingConstants.CHANNEL_HEATING_ENABLED);
            if (enabledState instanceof OnOffType) {
                this.heatingEnabled = (enabledState == OnOffType.ON);
            }
        }

        // 4. Summer Mode
        if (!summerModeReceived) {
            State summerState = getChannelItemState(ChurchToolsHeatingBindingConstants.CHANNEL_SUMMER_MODE);
            if (summerState instanceof OnOffType) {
                this.summerMode = (summerState == OnOffType.ON);
            }
        }
    }

    private void sendCommandToConfiguredItem(String configKey, String channelId, Command command) {
        Object itemCfg = getConfig().get(configKey);
        if (itemCfg != null) {
            String itemName = itemCfg.toString().trim();
            if (!itemName.isEmpty()) {
                ItemChannelLinkRegistry registry = this.linkRegistry;
                if (registry != null) {
                    Set<ChannelUID> boundChannels = registry.getBoundChannels(itemName);
                    ChannelUID thisChannelUID = new ChannelUID(getThing().getUID(), channelId);
                    if (boundChannels.contains(thisChannelUID)) {
                        logger.debug("Item {} is already bound to channel {}, skipping direct EventPublisher command.",
                                itemName, channelId);
                        return;
                    }
                }

                EventPublisher publisher = this.eventPublisher;
                if (publisher != null) {
                    try {
                        publisher.post(ItemEventFactory.createCommandEvent(itemName, command,
                                "org.openhab.binding.churchtoolsheating"));
                        logger.info("Sent direct command {} to configured item {}", command, itemName);
                    } catch (Exception e) {
                        logger.warn("Failed to send direct command to item {}: {}", itemName, e.getMessage());
                    }
                }
            }
        }
    }

    int getIntConfig(String key, int defaultVal) {
        Object val = getConfig().get(key);
        if (val == null) {
            return defaultVal;
        }
        if (val instanceof Number numberVal) {
            return numberVal.intValue();
        }
        if (val instanceof String stringVal) {
            try {
                return Integer.parseInt(stringVal);
            } catch (NumberFormatException e) {
                logger.debug("Invalid int config '{}' for key '{}'", stringVal, key);
            }
        }
        return defaultVal;
    }

    boolean getBooleanConfig(String key, boolean defaultVal) {
        Object val = getConfig().get(key);
        if (val == null) {
            return defaultVal;
        }
        if (val instanceof Boolean boolVal) {
            return boolVal;
        }
        if (val instanceof String stringVal) {
            return Boolean.parseBoolean(stringVal);
        }
        return defaultVal;
    }

    double getDoubleConfig(String key, double defaultVal) {
        Object val = getConfig().get(key);
        if (val == null) {
            return defaultVal;
        }
        if (val instanceof Number numberVal) {
            return numberVal.doubleValue();
        }
        if (val instanceof String stringVal) {
            try {
                return Double.parseDouble(stringVal.trim().replace(',', '.'));
            } catch (NumberFormatException e) {
                logger.debug("Invalid double config '{}' for key '{}'", stringVal, key);
            }
        }
        return defaultVal;
    }

    double getVorlaufHoursConfig(String key, double defaultHours) {
        return parseDurationToHours(getConfig().get(key), defaultHours);
    }

    static double parseDurationToHours(@Nullable Object val, double defaultHours) {
        if (val == null) {
            return defaultHours;
        }
        if (val instanceof Number numberVal) {
            double num = numberVal.doubleValue();
            return num >= 0 ? num : defaultHours;
        }
        String raw = val.toString().trim().toLowerCase(Locale.ROOT).replace(',', '.');
        if (raw.isEmpty()) {
            return defaultHours;
        }
        try {
            // Format HH:MM (e.g. "0:15", "1:30", "02:45")
            if (raw.contains(":")) {
                String[] parts = raw.split(":");
                if (parts.length == 2) {
                    int hours = Integer.parseInt(parts[0].trim());
                    int minutes = Integer.parseInt(parts[1].trim());
                    if (hours >= 0 && minutes >= 0) {
                        return hours + (minutes / 60.0);
                    }
                }
                return defaultHours;
            }
            // Format minutes: "20m", "45 min", "90minuten"
            if (raw.endsWith("minuten") || raw.endsWith("minute") || raw.endsWith("min") || raw.endsWith("m")) {
                String numPart = raw.replaceAll("(minuten|minute|min|m)$", "").trim();
                double minutes = Double.parseDouble(numPart);
                return minutes >= 0 ? (minutes / 60.0) : defaultHours;
            }
            // Format hours: "1.5h", "2 std", "1.5 stunden"
            if (raw.endsWith("stunden") || raw.endsWith("stunde") || raw.endsWith("std") || raw.endsWith("h")) {
                String numPart = raw.replaceAll("(stunden|stunde|std|h)$", "").trim();
                double hours = Double.parseDouble(numPart);
                return hours >= 0 ? hours : defaultHours;
            }
            // Plain decimal hours (backwards compatible, e.g. "1.0", "2.5", "0.25")
            double hours = Double.parseDouble(raw);
            return hours >= 0 ? hours : defaultHours;
        } catch (NumberFormatException e) {
            return defaultHours;
        }
    }

    @Override
    public void initialize() {
        logger.debug("Initializing Room Heater Handler for {}", getThing().getUID());
        updateStatus(ThingStatus.ONLINE);

        // Start polling logic every 1 minute for fast reaction to event boundaries
        pollingJob = scheduler.scheduleWithFixedDelay(this::evaluateHeatingLogic, 0, 1, TimeUnit.MINUTES);
    }

    @Override
    public void dispose() {
        ScheduledFuture<?> job = pollingJob;
        if (job != null) {
            job.cancel(true);
            pollingJob = null;
        }
        super.dispose();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof State state) {
            processChannelState(channelUID.getId(), state, true);
        }
    }

    public void onItemNameStateChanged(@Nullable String itemName, State state) {
        if (itemName == null) {
            return;
        }
        Object hvacCfg = getConfig().get("knxHvacModeItem");
        Object targetCfg = getConfig().get("knxTargetTempItem");
        Object currentCfg = getConfig().get("knxCurrentTempItem");

        if (hvacCfg != null && itemName.equalsIgnoreCase(hvacCfg.toString().trim())) {
            logger.info("RoomHeater [{}] matched knxHvacModeItem {}: state={}", getThing().getUID().getId(), itemName,
                    state);
            processChannelState(ChurchToolsHeatingBindingConstants.CHANNEL_HVAC_MODE, state, false);
        } else if (targetCfg != null && itemName.equalsIgnoreCase(targetCfg.toString().trim())) {
            logger.info("RoomHeater [{}] matched knxTargetTempItem {}: state={}", getThing().getUID().getId(), itemName,
                    state);
            processChannelState(ChurchToolsHeatingBindingConstants.CHANNEL_ACTUATOR_TARGET_TEMP, state, false);
        } else if (currentCfg != null && itemName.equalsIgnoreCase(currentCfg.toString().trim())) {
            logger.info("RoomHeater [{}] matched knxCurrentTempItem {}: state={}", getThing().getUID().getId(),
                    itemName, state);
            processChannelState(ChurchToolsHeatingBindingConstants.CHANNEL_CURRENT_TEMPERATURE, state, false);
        }
    }

    public void processChannelState(String channelId, State state) {
        processChannelState(channelId, state, false);
    }

    public synchronized void processChannelState(String channelId, State state, boolean isExplicitCommand) {
        logger.debug("RoomHeater [{}] processChannelState: channelId={}, state={}, isExplicit={}",
                getThing().getUID().getId(), channelId, state, isExplicitCommand);
        switch (channelId) {
            case ChurchToolsHeatingBindingConstants.CHANNEL_CURRENT_TEMPERATURE:
                double newCurrentTemp = -1;
                if (state instanceof QuantityType<?> quantityState) {
                    newCurrentTemp = quantityState.toBigDecimal().doubleValue();
                } else if (state instanceof DecimalType decimalState) {
                    newCurrentTemp = decimalState.toBigDecimal().doubleValue();
                } else if (state instanceof StringType) {
                    try {
                        newCurrentTemp = Double.parseDouble(state.toString().replaceAll("[^0-9.-]", ""));
                    } catch (NumberFormatException e) {
                        logger.debug("Invalid current temperature string '{}'", state);
                    }
                }
                if (newCurrentTemp > 0) {
                    currentTempReceived = true;
                    if (Math.abs(currentTemp - newCurrentTemp) >= 0.05) {
                        currentTemp = newCurrentTemp;
                        evaluateHeatingLogic();
                    }
                }
                break;
            case ChurchToolsHeatingBindingConstants.CHANNEL_TARGET_TEMPERATURE:
                double newTargetTemp = -1;
                if (state instanceof QuantityType<?> quantityState) {
                    newTargetTemp = quantityState.toBigDecimal().doubleValue();
                } else if (state instanceof DecimalType decimalState) {
                    newTargetTemp = decimalState.toBigDecimal().doubleValue();
                } else if (state instanceof StringType) {
                    try {
                        newTargetTemp = Double.parseDouble(state.toString().replaceAll("[^0-9.-]", ""));
                    } catch (NumberFormatException e) {
                        logger.debug("Invalid target temperature string '{}'", state);
                    }
                }
                if (newTargetTemp > 0) {
                    targetTempReceived = true;
                    if (Math.abs(targetTemp - newTargetTemp) >= 0.05) {
                        targetTemp = newTargetTemp;
                        evaluateHeatingLogic();
                    }
                }
                break;
            case ChurchToolsHeatingBindingConstants.CHANNEL_SUMMER_MODE:
                boolean newSummer = summerMode;
                if (state instanceof OnOffType) {
                    newSummer = state == OnOffType.ON;
                } else if (state instanceof StringType) {
                    newSummer = "ON".equalsIgnoreCase(state.toString());
                }
                summerModeReceived = true;
                if (newSummer != summerMode) {
                    boolean wasHeatingByAutomation = !summerMode && newSummer && heatingEnabled
                            && (targetRelayState == OnOffType.ON || relayState == OnOffType.ON)
                            && manualOverrideUntil == null;
                    summerMode = newSummer;
                    if (summerMode) {
                        manualOverrideUntil = null;
                        previousTargetRelayState = OnOffType.OFF;
                        updateState(ChurchToolsHeatingBindingConstants.CHANNEL_MANUAL_OVERRIDE_UNTIL, UnDefType.UNDEF);
                        updateRelay(OnOffType.OFF);
                        if (wasHeatingByAutomation) {
                            int configuredOffMode = getIntConfig("offHvacMode", 3);
                            double offTemp = getDoubleConfig("offTemperature", 17.0);
                            updateHvacMode(BigDecimal.valueOf(configuredOffMode));
                            updateActuatorTargetTemp(offTemp);
                            logger.info(
                                    "Summer mode enabled while actively heating by schedule for resource {}. Turning KNX heating OFF once.",
                                    getConfig().get("resourceId"));
                        }
                    }
                    updateState(ChurchToolsHeatingBindingConstants.CHANNEL_SUMMER_MODE,
                            summerMode ? OnOffType.ON : OnOffType.OFF);
                    evaluateHeatingLogic();
                }
                break;
            case ChurchToolsHeatingBindingConstants.CHANNEL_HEATING_ENABLED:
                boolean newEnabled = heatingEnabled;
                if (state instanceof OnOffType || state instanceof StringType) {
                    newEnabled = "ON".equalsIgnoreCase(state.toString());
                }
                heatingEnabledReceived = true;
                if (newEnabled != heatingEnabled) {
                    boolean wasHeatingByAutomation = heatingEnabled && !newEnabled && !summerMode
                            && (targetRelayState == OnOffType.ON || relayState == OnOffType.ON)
                            && manualOverrideUntil == null;
                    heatingEnabled = newEnabled;
                    manualOverrideUntil = null;
                    previousTargetRelayState = OnOffType.OFF;
                    updateState(ChurchToolsHeatingBindingConstants.CHANNEL_MANUAL_OVERRIDE_UNTIL, UnDefType.UNDEF);
                    updateState(ChurchToolsHeatingBindingConstants.CHANNEL_HEATING_ENABLED,
                            heatingEnabled ? OnOffType.ON : OnOffType.OFF);
                    if (!heatingEnabled) {
                        updateRelay(OnOffType.OFF);
                        if (wasHeatingByAutomation) {
                            int configuredOffMode = getIntConfig("offHvacMode", 3);
                            double offTemp = getDoubleConfig("offTemperature", 17.0);
                            updateHvacMode(BigDecimal.valueOf(configuredOffMode));
                            updateActuatorTargetTemp(offTemp);
                            logger.info(
                                    "Heating automation disabled while actively heating by schedule for resource {}. Turning KNX heating OFF once.",
                                    getConfig().get("resourceId"));
                        } else {
                            logger.info(
                                    "Heating automation disabled while in manual mode or idle for resource {}. Leaving KNX bus untouched.",
                                    getConfig().get("resourceId"));
                        }
                    }
                    evaluateHeatingLogic();
                }
                break;
            case ChurchToolsHeatingBindingConstants.CHANNEL_MANUAL_OVERRIDE_UNTIL:
                if (isExplicitCommand && (state instanceof UnDefType
                        || (state instanceof StringType && "UNDEF".equals(state.toString())))) {
                    if (manualOverrideUntil != null) {
                        manualOverrideUntil = null;
                        updateState(ChurchToolsHeatingBindingConstants.CHANNEL_MANUAL_OVERRIDE_UNTIL, UnDefType.UNDEF);
                        logger.info("Manual override was explicitly reset by user.");
                        evaluateHeatingLogic();
                    }
                }
                break;
            case ChurchToolsHeatingBindingConstants.CHANNEL_ACTUATOR_TARGET_TEMP:
                double newActuatorTemp = -1;
                if (state instanceof QuantityType<?> quantityState) {
                    newActuatorTemp = quantityState.toBigDecimal().doubleValue();
                } else if (state instanceof DecimalType decimalState) {
                    newActuatorTemp = decimalState.toBigDecimal().doubleValue();
                } else if (state instanceof StringType) {
                    try {
                        newActuatorTemp = Double.parseDouble(state.toString().replaceAll("[^0-9.-]", ""));
                    } catch (NumberFormatException e) {
                        logger.debug("Invalid actuator target temperature string '{}'", state);
                    }
                }
                if (newActuatorTemp > 0) {
                    if (!heatingEnabled || summerMode) {
                        expectedActuatorTargetTemp = newActuatorTemp;
                        break;
                    }
                    boolean enableExternalManualMode = getBooleanConfig("enableExternalManualMode", true);
                    double offTemp = getDoubleConfig("offTemperature", 17.0);
                    double defaultExpected = (targetRelayState == OnOffType.ON) ? targetTemp : offTemp;
                    Double localExpectedTemp = expectedActuatorTargetTemp;
                    double currentExpected = localExpectedTemp != null ? localExpectedTemp : defaultExpected;
                    expectedActuatorTargetTemp = newActuatorTemp;

                    if (isExplicitCommand || enableExternalManualMode) {
                        if (targetRelayState == OnOffType.OFF && manualOverrideUntil != null
                                && newActuatorTemp <= offTemp && currentExpected > (offTemp + 1.0)) {
                            // Temperature turned back down to or below offTemp during manual override outside event:
                            // clear manual override without changing HVAC mode
                            manualOverrideUntil = null;
                            updateState(ChurchToolsHeatingBindingConstants.CHANNEL_MANUAL_OVERRIDE_UNTIL,
                                    UnDefType.UNDEF);
                            updateRelay(OnOffType.OFF);
                            logger.info(
                                    "External Setpoint turned down to offTemp for resource {} ({} °C <= offTemp {} °C). Manual override cleared (HVAC mode unchanged).",
                                    getConfig().get("resourceId"), newActuatorTemp, offTemp);
                        } else if (Math.abs(newActuatorTemp - currentExpected) > 1.0) {
                            // Setpoint changed by more than 1.0 °C: activate manual override WITHOUT changing HVAC mode
                            // (Betriebsart)
                            int overrideHours = getIntConfig("externalManualModeDuration", 6);
                            ZonedDateTime overrideUntil = ZonedDateTime.now().plusHours(overrideHours);
                            manualOverrideUntil = overrideUntil;
                            updateState(ChurchToolsHeatingBindingConstants.CHANNEL_MANUAL_OVERRIDE_UNTIL,
                                    new DateTimeType(overrideUntil));
                            updateRelay(newActuatorTemp > (offTemp + 1.0) ? OnOffType.ON : OnOffType.OFF);
                            logger.info(
                                    "Setpoint override (> 1.0 °C) detected for resource {}. Temp changed from {} to {}. Suspending automation for {} hours until {} (HVAC mode unchanged).",
                                    getConfig().get("resourceId"), currentExpected, newActuatorTemp, overrideHours,
                                    overrideUntil);
                        }
                    }
                }
                break;
            case ChurchToolsHeatingBindingConstants.CHANNEL_HVAC_MODE:
                BigDecimal newMode = null;
                if (state instanceof DecimalType decimalState) {
                    newMode = decimalState.toBigDecimal();
                } else if (state instanceof StringType) {
                    try {
                        newMode = new BigDecimal(state.toString());
                    } catch (NumberFormatException e) {
                        logger.debug("Invalid HVAC mode string '{}'", state);
                    }
                }

                if (newMode != null) {
                    BigDecimal localExpectedMode = expectedHvacMode;
                    if (!heatingEnabled || summerMode) {
                        boolean modeChanged = (localExpectedMode == null || newMode.compareTo(localExpectedMode) != 0);
                        expectedHvacMode = newMode;
                        if (modeChanged) {
                            updateState(ChurchToolsHeatingBindingConstants.CHANNEL_HVAC_MODE, new DecimalType(newMode));
                            if (isExplicitCommand) {
                                sendCommandToConfiguredItem("knxHvacModeItem",
                                        ChurchToolsHeatingBindingConstants.CHANNEL_HVAC_MODE, new DecimalType(newMode));
                            }
                        }
                        break;
                    }
                    boolean enableExternalManualMode = getBooleanConfig("enableExternalManualMode", true);
                    BigDecimal currentExpectedMode = localExpectedMode != null ? localExpectedMode
                            : BigDecimal.valueOf(getIntConfig("offHvacMode", 3));
                    boolean modeChanged = (localExpectedMode == null || newMode.compareTo(localExpectedMode) != 0);
                    expectedHvacMode = newMode;

                    if ((isExplicitCommand || enableExternalManualMode)
                            && newMode.compareTo(currentExpectedMode) != 0) {
                        // If the automation is currently in a scheduled heating phase (targetRelayState == ON) and mode
                        // is 1 (Komfort), and NO manual override was active, this is the automation doing its job, NOT
                        // a manual override!
                        if (!isExplicitCommand && manualOverrideUntil == null && targetRelayState == OnOffType.ON
                                && newMode.intValue() == 1) {
                            logger.debug(
                                    "HVAC Mode 1 matches active event heating phase for resource {}. Skipping manual override.",
                                    getConfig().get("resourceId"));
                        } else {
                            if (newMode.intValue() == 1 || newMode.intValue() == 2) {
                                syncInputParametersFromItems();
                                if (targetRelayState == OnOffType.ON) {
                                    // Resuming scheduled event heating: clear manual OFF override
                                    manualOverrideUntil = null;
                                    updateState(ChurchToolsHeatingBindingConstants.CHANNEL_MANUAL_OVERRIDE_UNTIL,
                                            UnDefType.UNDEF);
                                    updateRelay(OnOffType.ON);
                                    updateActuatorTargetTemp(targetTemp);
                                    logger.info("Resuming scheduled event heating for resource {} (explicit={}).",
                                            getConfig().get("resourceId"), isExplicitCommand);
                                } else {
                                    int overrideHours = getIntConfig("externalManualModeDuration", 6);
                                    ZonedDateTime overrideUntil = ZonedDateTime.now().plusHours(overrideHours);
                                    manualOverrideUntil = overrideUntil;
                                    updateState(ChurchToolsHeatingBindingConstants.CHANNEL_MANUAL_OVERRIDE_UNTIL,
                                            new DateTimeType(overrideUntil));
                                    updateRelay(OnOffType.ON);
                                    updateActuatorTargetTemp(targetTemp);
                                    logger.info(
                                            "HVAC ON override detected for resource {} (explicit={}). Suspending automation for {} hours until {}",
                                            getConfig().get("resourceId"), isExplicitCommand, overrideHours,
                                            overrideUntil);
                                }
                            } else if (newMode.intValue() == 3 || newMode.intValue() == 4) {
                                if (targetRelayState == OnOffType.ON) {
                                    // Active scheduled event heating is currently running!
                                    // Turning to Nacht/Frost is a manual OFF override: suspend automation so it doesn't
                                    // force heat back on.
                                    int overrideHours = getIntConfig("externalManualModeDuration", 6);
                                    ZonedDateTime overrideUntil = ZonedDateTime.now().plusHours(overrideHours);
                                    manualOverrideUntil = overrideUntil;
                                    updateState(ChurchToolsHeatingBindingConstants.CHANNEL_MANUAL_OVERRIDE_UNTIL,
                                            new DateTimeType(overrideUntil));
                                    updateRelay(OnOffType.OFF);
                                    updateActuatorTargetTemp(getDoubleConfig("offTemperature", 17.0));
                                    logger.info(
                                            "HVAC OFF override during active heating detected for resource {} (explicit={}). Suspending heating for {} hours until {}",
                                            getConfig().get("resourceId"), isExplicitCommand, overrideHours,
                                            overrideUntil);
                                } else {
                                    // Normal idle state: clear manual override
                                    manualOverrideUntil = null;
                                    updateState(ChurchToolsHeatingBindingConstants.CHANNEL_MANUAL_OVERRIDE_UNTIL,
                                            UnDefType.UNDEF);
                                    updateRelay(OnOffType.OFF);
                                    updateActuatorTargetTemp(getDoubleConfig("offTemperature", 17.0));
                                    logger.info(
                                            "HVAC OFF override detected for resource {} (explicit={}). Manual override cleared, heating turned OFF.",
                                            getConfig().get("resourceId"), isExplicitCommand);
                                }
                            }
                        }
                    }
                    if (modeChanged) {
                        updateState(ChurchToolsHeatingBindingConstants.CHANNEL_HVAC_MODE, new DecimalType(newMode));
                        evaluateHeatingLogic();
                    }
                }
                break;
        }
    }

    private void evaluateHeatingLogic() {
        try {
            Bridge bridge = getBridge();
            if (bridge == null || bridge.getStatus() != ThingStatus.ONLINE) {
                return;
            }
            ThingHandler handler = bridge.getHandler();
            if (!(handler instanceof ChurchToolsBridgeHandler bridgeHandler)) {
                return;
            }

            syncInputParametersFromItems();

            ChurchToolsAPI api = bridgeHandler.getApi();
            if (api == null) {
                return;
            }

            int resourceId = getIntConfig("resourceId", 0);
            boolean onlyConfirmed = getBooleanConfig("onlyConfirmedBookings", true);

            int refreshInterval = bridgeHandler.getRefreshInterval();
            long cacheDurationMs = refreshInterval * 60 * 1000L;

            List<ChurchToolsAPI.Booking> bookings = cachedBookings;
            long nowMs = System.currentTimeMillis();
            if (bookings == null || nowMs - lastApiFetchTime >= cacheDurationMs) {
                bookings = api.getBookings(resourceId, onlyConfirmed);
                cachedBookings = bookings;
                lastApiFetchTime = nowMs;
            }

            // Sort bookings by start date
            bookings.sort((b1, b2) -> b1.startDate.compareTo(b2.startDate));

            // Read configuration for max duration and keyword filtering
            boolean enableFilter = getBooleanConfig("enableMaxDurationFilter", true);
            int maxDuration = getIntConfig("maxEventDuration", 10);
            String ignoreKeyword = bridgeHandler.getIgnoreKeyword();

            ZonedDateTime now = ZonedDateTime.now();
            List<ChurchToolsAPI.Booking> upcoming = new ArrayList<>();
            for (ChurchToolsAPI.Booking booking : bookings) {
                if (booking.endDate.isAfter(now)) {
                    if (booking.containsIgnoreKeyword(ignoreKeyword)) {
                        logger.debug("Ignoring booking '{}' (id={}) because it contains ignore keyword '{}'.",
                                booking.caption, booking.id, ignoreKeyword);
                        continue;
                    }
                    long durationH = Duration.between(booking.startDate, booking.endDate).toHours();
                    if (!enableFilter || durationH <= maxDuration) {
                        upcoming.add(booking);
                    }
                }
            }

            // Build string for next 3 events
            String event1 = !upcoming.isEmpty() ? upcoming.get(0).caption : "Keine Termine";
            String event2 = upcoming.size() > 1 ? upcoming.get(1).caption : "-";
            String event3 = upcoming.size() > 2 ? upcoming.get(2).caption : "-";

            updateState(ChurchToolsHeatingBindingConstants.CHANNEL_UPCOMING_EVENT_1, new StringType(event1));
            updateState(ChurchToolsHeatingBindingConstants.CHANNEL_UPCOMING_EVENT_2, new StringType(event2));
            updateState(ChurchToolsHeatingBindingConstants.CHANNEL_UPCOMING_EVENT_3, new StringType(event3));

            if (upcoming.size() > 1) {
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_NEXT_EVENT_2_START,
                        new DateTimeType(upcoming.get(1).startDate));
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_NEXT_EVENT_2_END,
                        new DateTimeType(upcoming.get(1).endDate));
            } else {
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_NEXT_EVENT_2_START, UnDefType.UNDEF);
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_NEXT_EVENT_2_END, UnDefType.UNDEF);
            }

            if (upcoming.size() > 2) {
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_NEXT_EVENT_3_START,
                        new DateTimeType(upcoming.get(2).startDate));
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_NEXT_EVENT_3_END,
                        new DateTimeType(upcoming.get(2).endDate));
            } else {
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_NEXT_EVENT_3_START, UnDefType.UNDEF);
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_NEXT_EVENT_3_END, UnDefType.UNDEF);
            }

            // 1. Update display channels for primary upcoming event
            if (!upcoming.isEmpty()) {
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_NEXT_EVENT_START,
                        new DateTimeType(upcoming.get(0).startDate));
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_NEXT_EVENT_END,
                        new DateTimeType(upcoming.get(0).endDate));
            } else {
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_NEXT_EVENT_START, UnDefType.UNDEF);
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_NEXT_EVENT_END, UnDefType.UNDEF);
            }

            // Find valid event for heating (taking earlyStopMinutes into account)
            int earlyStopMinutes = getIntConfig("earlyStopMinutes", 0);
            if (earlyStopMinutes < 0) {
                earlyStopMinutes = 0;
            }

            ZonedDateTime eventStart = null;
            ZonedDateTime heatingEnd = null;
            for (ChurchToolsAPI.Booking b : upcoming) {
                ZonedDateTime effectiveEnd = b.endDate.minusMinutes(earlyStopMinutes);
                if (effectiveEnd.isAfter(now)) {
                    eventStart = b.startDate;
                    heatingEnd = effectiveEnd;
                    break;
                }
            }

            if (eventStart == null || heatingEnd == null) {
                latchedHeatingEventStart = null;
                latchedVorlaufZeit = null;
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_HEATING_START, UnDefType.UNDEF);
                targetRelayState = OnOffType.OFF;
            } else {
                ZonedDateTime localLatchedStart = latchedHeatingEventStart;
                if (localLatchedStart != null && !localLatchedStart.isEqual(eventStart)) {
                    latchedHeatingEventStart = null;
                    latchedVorlaufZeit = null;
                }

                // 2. Calculate Pre-heat time (4-point curve)
                boolean enablePreheating = getBooleanConfig("enablePreheating", true);

                double vorlaufH = 0.0;

                if (enablePreheating) {
                    double deltaT = targetTemp - currentTemp;
                    if (deltaT < 0) {
                        deltaT = 0;
                    }

                    double dt1 = getDoubleConfig("deltaT1", 0.5);
                    double dt2 = getDoubleConfig("deltaT2", 1.0);
                    double dt3 = getDoubleConfig("deltaT3", 2.0);
                    double dt4 = getDoubleConfig("deltaT4", 4.0);

                    double h1 = getVorlaufHoursConfig("vorlauf1", 1.0);
                    double h2 = getVorlaufHoursConfig("vorlauf2", 2.5);
                    double h3 = getVorlaufHoursConfig("vorlauf3", 5.0);
                    double h4 = getVorlaufHoursConfig("vorlauf4", 8.0);

                    if (deltaT <= dt1) {
                        vorlaufH = h1;
                    } else if (deltaT <= dt2) {
                        vorlaufH = (dt2 > dt1) ? h1 + (h2 - h1) * ((deltaT - dt1) / (dt2 - dt1)) : h2;
                    } else if (deltaT <= dt3) {
                        vorlaufH = (dt3 > dt2) ? h2 + (h3 - h2) * ((deltaT - dt2) / (dt3 - dt2)) : h3;
                    } else if (deltaT <= dt4) {
                        vorlaufH = (dt4 > dt3) ? h3 + (h4 - h3) * ((deltaT - dt3) / (dt4 - dt3)) : h4;
                    } else {
                        vorlaufH = h4;
                    }
                } else {
                    latchedHeatingEventStart = null;
                    latchedVorlaufZeit = null;
                }

                int vorlaufInMinuten = (int) Math.round(vorlaufH * 60.0);
                ZonedDateTime vorlaufZeit = eventStart.minusMinutes(vorlaufInMinuten);

                // Latch preheating start once active for this event so rising room temperature does not pause
                // preheating
                ZonedDateTime localLatchedVorlauf = latchedVorlaufZeit;
                if (latchedHeatingEventStart != null && localLatchedVorlauf != null && now.isBefore(heatingEnd)) {
                    if (vorlaufZeit.isAfter(localLatchedVorlauf)) {
                        vorlaufZeit = localLatchedVorlauf;
                    } else {
                        latchedVorlaufZeit = vorlaufZeit;
                    }
                }

                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_HEATING_START, new DateTimeType(vorlaufZeit));

                logger.debug(
                        "Heating evaluation: targetTemp={}, currentTemp={}, deltaT={}, vorlaufH={}h ({} min), eventStart={}, heatingEnd={} (earlyStop={} min), vorlaufZeit={}",
                        targetTemp, currentTemp, (targetTemp - currentTemp), vorlaufH, vorlaufInMinuten, eventStart,
                        heatingEnd, earlyStopMinutes, vorlaufZeit);

                // 3. Control logic
                if (summerMode || !heatingEnabled) {
                    latchedHeatingEventStart = null;
                    latchedVorlaufZeit = null;
                    targetRelayState = OnOffType.OFF;
                } else if (now.isAfter(vorlaufZeit) && now.isBefore(heatingEnd)) {
                    targetRelayState = OnOffType.ON;
                    latchedHeatingEventStart = eventStart;
                    ZonedDateTime curLatched = latchedVorlaufZeit;
                    if (curLatched == null || vorlaufZeit.isBefore(curLatched)) {
                        latchedVorlaufZeit = vorlaufZeit;
                    }
                } else {
                    targetRelayState = OnOffType.OFF;
                }
            }

            // If a new heating phase just started, automatically reset any manual override
            if (targetRelayState == OnOffType.ON && previousTargetRelayState == OnOffType.OFF) {
                if (manualOverrideUntil != null) {
                    manualOverrideUntil = null;
                    updateState(ChurchToolsHeatingBindingConstants.CHANNEL_MANUAL_OVERRIDE_UNTIL, UnDefType.UNDEF);
                    logger.info(
                            "New event heating phase started. Automatically resetting manual override for resource {}.",
                            getConfig().get("resourceId"));
                }
            }
            previousTargetRelayState = targetRelayState;

            // Determine target HVAC mode
            BigDecimal targetHvacMode = BigDecimal.valueOf(1); // 1 = Komfort
            double actuatorTargetTempVal = targetTemp;

            if (targetRelayState == OnOffType.OFF) {
                actuatorTargetTempVal = getDoubleConfig("offTemperature", 17.0);
                int configuredOffMode = getIntConfig("offHvacMode", 3);
                BigDecimal localExpectedMode = expectedHvacMode;
                if (localExpectedMode != null
                        && (localExpectedMode.intValue() == 3 || localExpectedMode.intValue() == 4)) {
                    targetHvacMode = localExpectedMode;
                } else {
                    targetHvacMode = BigDecimal.valueOf(configuredOffMode);
                }
            }

            if (!heatingEnabled || summerMode) {
                // Automation is disabled: ensure CT heatingRelay & actualHeatingStart banner are OFF,
                // and do not interfere with the KNX bus on periodic polling (hands off).
                updateRelay(OnOffType.OFF);
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_HEATING_ENABLED,
                        heatingEnabled ? OnOffType.ON : OnOffType.OFF);
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_SUMMER_MODE,
                        summerMode ? OnOffType.ON : OnOffType.OFF);
                return;
            }

            // Check manual override
            ZonedDateTime localOverrideUntil = manualOverrideUntil;
            if (localOverrideUntil != null) {
                if (now.isBefore(localOverrideUntil)) {
                    // Override active, do not change relay or hvac mode
                    logger.debug("Manual override active until {}. Skipping control logic.", localOverrideUntil);
                } else {
                    // Override expired
                    manualOverrideUntil = null;
                    updateState(ChurchToolsHeatingBindingConstants.CHANNEL_MANUAL_OVERRIDE_UNTIL, UnDefType.UNDEF);
                    logger.info("Manual override expired. Resuming automation.");
                    updateRelay(targetRelayState);
                    updateHvacMode(targetHvacMode);
                    updateActuatorTargetTemp(actuatorTargetTempVal);
                }
            } else {
                updateRelay(targetRelayState);
                updateHvacMode(targetHvacMode);
                updateActuatorTargetTemp(actuatorTargetTempVal);
            }

            // Sync UI with internal state
            updateState(ChurchToolsHeatingBindingConstants.CHANNEL_HEATING_ENABLED,
                    heatingEnabled ? OnOffType.ON : OnOffType.OFF);
            updateState(ChurchToolsHeatingBindingConstants.CHANNEL_SUMMER_MODE,
                    summerMode ? OnOffType.ON : OnOffType.OFF);

        } catch (Exception e) {
            logger.warn("Error evaluating heating logic: {}", e.getMessage(), e);
        }
    }

    private void updateHvacMode(BigDecimal newMode) {
        BigDecimal localExpected = this.expectedHvacMode;
        if (localExpected == null || newMode.compareTo(localExpected) != 0) {
            this.expectedHvacMode = newMode;
            DecimalType command = new DecimalType(newMode);
            updateState(ChurchToolsHeatingBindingConstants.CHANNEL_HVAC_MODE, command);
            ThingHandlerCallback callback = getCallback();
            if (callback != null) {
                callback.postCommand(
                        new ChannelUID(getThing().getUID(), ChurchToolsHeatingBindingConstants.CHANNEL_HVAC_MODE),
                        command);
            }
            sendCommandToConfiguredItem("knxHvacModeItem", ChurchToolsHeatingBindingConstants.CHANNEL_HVAC_MODE,
                    command);
            logger.info("Room Heater HVAC Mode changed to {}", newMode);
        }
    }

    private void updateActuatorTargetTemp(double newTemp) {
        Double localExpected = this.expectedActuatorTargetTemp;
        if (localExpected == null || Math.abs(localExpected - newTemp) > 0.01) {
            this.expectedActuatorTargetTemp = newTemp;
            QuantityType<?> command = new QuantityType<>(newTemp + " °C");
            updateState(ChurchToolsHeatingBindingConstants.CHANNEL_ACTUATOR_TARGET_TEMP, command);
            ThingHandlerCallback callback = getCallback();
            if (callback != null) {
                callback.postCommand(new ChannelUID(getThing().getUID(),
                        ChurchToolsHeatingBindingConstants.CHANNEL_ACTUATOR_TARGET_TEMP), command);
            }
            sendCommandToConfiguredItem("knxTargetTempItem",
                    ChurchToolsHeatingBindingConstants.CHANNEL_ACTUATOR_TARGET_TEMP, new DecimalType(newTemp));
            logger.info("Room Heater Actuator Target Temp changed to {} °C", newTemp);
        }
    }

    private void updateRelay(OnOffType newState) {
        if (this.relayState != newState) {
            this.relayState = newState;
            updateState(ChurchToolsHeatingBindingConstants.CHANNEL_HEATING_RELAY, newState);
            ThingHandlerCallback callback = getCallback();
            if (callback != null) {
                callback.postCommand(
                        new ChannelUID(getThing().getUID(), ChurchToolsHeatingBindingConstants.CHANNEL_HEATING_RELAY),
                        newState);
            }
            if (newState == OnOffType.ON) {
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_ACTUAL_HEATING_START,
                        new DateTimeType(ZonedDateTime.now()));
            } else {
                updateState(ChurchToolsHeatingBindingConstants.CHANNEL_ACTUAL_HEATING_START, UnDefType.UNDEF);
            }
            logger.info("Room Heater Relay changed to {}", newState);
        }
    }
}
