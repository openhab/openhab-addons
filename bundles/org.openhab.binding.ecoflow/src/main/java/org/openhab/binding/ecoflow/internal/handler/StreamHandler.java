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

package org.openhab.binding.ecoflow.internal.handler;

import static org.openhab.binding.ecoflow.internal.EcoflowBindingConstants.StreamChannels.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Thing;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * @author Danny Baumann - Initial contribution
 * @author Thomas Foks - Operating mode tracking
 */
@NonNullByDefault
public class StreamHandler extends AbstractEcoflowHandler {
    private static final ValueConverter PERCENT_DECIMAL_CONVERTER = value -> new DecimalType(value.getAsNumber());
    private static final ValueConverter PERCENT_DIMMER_CONVERTER = value -> new PercentType(value.getAsInt());
    private static final ValueConverter SWITCH_CONVERTER = value -> value.getAsBoolean() ? OnOffType.ON : OnOffType.OFF;

    private static final ValueConverter FEED_GRID_MODE_CONVERTER = value -> value.getAsInt() == 2 ? OnOffType.ON
            : OnOffType.OFF;

    private static final String MODE_SELF_POWERED = "self-powered";
    private static final String MODE_AI_SCHEDULE = "ai-schedule";
    private static final String KEY_SELF_POWERED_OPEN = "energyStrategyOperateMode.operateSelfPoweredOpen";
    private static final String KEY_AI_SCHEDULE_OPEN = "energyStrategyOperateMode.operateIntelligentScheduleModeOpen";

    private static final List<ChannelMapping> STANDARD_MAPPINGS = List.of(
            new ChannelMapping("", "powGetSysLoad", CHANNEL_ID_LOAD_POWER, 1, Units.WATT),
            new ChannelMapping("", "feedGridMode", CHANNEL_ID_GRID_FEED_ENABLED, FEED_GRID_MODE_CONVERTER),
            new ChannelMapping("", "gridConnectionPower", CHANNEL_ID_GRID_POWER, 1, Units.WATT),
            new ChannelMapping("", "powGetPvSum", CHANNEL_ID_PV_IN_POWER, 1, Units.WATT),
            new ChannelMapping("", "cmsBattSoc", CHANNEL_ID_BATTERY_SOC, PERCENT_DECIMAL_CONVERTER),
            new ChannelMapping("", "cmsMaxChgSoc", CHANNEL_ID_BATTERY_CHARGE_LIMIT, PERCENT_DIMMER_CONVERTER),
            new ChannelMapping("", "cmsMinDsgSoc", CHANNEL_ID_BATTERY_DISCHARGE_LIMIT, PERCENT_DIMMER_CONVERTER),
            new ChannelMapping("", "backupReverseSoc", CHANNEL_ID_BATTERY_BACKUP_RESERVE, PERCENT_DIMMER_CONVERTER),
            new ChannelMapping("", "powGetBpCms", CHANNEL_ID_BATTERY_CHARGE_POWER, 1, Units.WATT));

    private static final ChannelMapping AC_OUTPUT_MAPPING = new ChannelMapping("", "relay2Onoff", CHANNEL_ID_AC_OUTPUT1,
            SWITCH_CONVERTER);
    private static final ChannelMapping AC_OUTPUT2_MAPPING = new ChannelMapping("", "relay3Onoff",
            CHANNEL_ID_AC_OUTPUT2, SWITCH_CONVERTER);

    private boolean selfPoweredActive = false;
    private boolean aiScheduleActive = false;

    public StreamHandler(Thing thing, int acOutputCount) {
        super(thing, buildMappings(acOutputCount));
    }

    @Override
    protected Optional<String> extractGroupKeyFromMqttMessage(JsonObject payload) {
        return Optional.of("");
    }

    @Override
    protected @Nullable JsonObject extractParamsFromQuotaMessage(JsonObject payload) {
        return payload;
    }

    @Override
    protected void resetCachedState() {
        selfPoweredActive = false;
        aiScheduleActive = false;
    }

    @Override
    protected void removeOutdatedValues(JsonObject snapshot, Set<String> newerIds) {
        super.removeOutdatedValues(snapshot, newerIds);
        // Only one mode can be active, so a newly activated mode also supersedes the flag of the other mode
        if (newerIds.contains(KEY_AI_SCHEDULE_OPEN) && aiScheduleActive) {
            snapshot.remove(KEY_SELF_POWERED_OPEN);
        }
        if (newerIds.contains(KEY_SELF_POWERED_OPEN) && selfPoweredActive) {
            snapshot.remove(KEY_AI_SCHEDULE_OPEN);
        }
    }

    @Override
    protected void updateStatesFromJson(JsonObject json, Map<String, ChannelMapping> mappings) {
        super.updateStatesFromJson(json, mappings);
        updateOperatingMode(json);
    }

    /**
     * The operating mode is reported as one flag per mode. Incremental updates may only contain the changed flags, so
     * the last known values of the current connection need to be remembered.
     */
    private void updateOperatingMode(JsonObject json) {
        final JsonElement selfPowered = json.get(KEY_SELF_POWERED_OPEN);
        final JsonElement aiSchedule = json.get(KEY_AI_SCHEDULE_OPEN);
        if (selfPowered == null && aiSchedule == null) {
            return;
        }
        if (selfPowered != null && selfPowered.isJsonPrimitive()) {
            selfPoweredActive = selfPowered.getAsBoolean();
            // Only one mode can be active, so an activated mode also deactivates the other one if it isn't reported
            if (selfPoweredActive && aiSchedule == null) {
                aiScheduleActive = false;
            }
        }
        if (aiSchedule != null && aiSchedule.isJsonPrimitive()) {
            aiScheduleActive = aiSchedule.getAsBoolean();
            if (aiScheduleActive && selfPowered == null) {
                selfPoweredActive = false;
            }
        }

        final State state;
        if (selfPoweredActive == aiScheduleActive) {
            // Either another mode (e.g. scheduled or time-of-use) is active, or the mode change is not complete yet
            state = UnDefType.UNDEF;
        } else {
            state = new StringType(selfPoweredActive ? MODE_SELF_POWERED : MODE_AI_SCHEDULE);
        }
        updateState(CHANNEL_ID_OPERATING_MODE, state);
    }

    @Override
    protected Optional<JsonObject> convertCommand(String channelId, Command command) {
        if (CHANNEL_ID_AC_OUTPUT1.equals(channelId) && command instanceof OnOffType value) {
            JsonObject params = new JsonObject();
            params.addProperty("cfgRelay2Onoff", value == OnOffType.ON);
            return Optional.of(createControlRequest(params));
        } else if (CHANNEL_ID_AC_OUTPUT2.equals(channelId) && command instanceof OnOffType value) {
            JsonObject params = new JsonObject();
            params.addProperty("cfgRelay3Onoff", value == OnOffType.ON);
            return Optional.of(createControlRequest(params));
        } else if (CHANNEL_ID_BATTERY_BACKUP_RESERVE.equals(channelId) && command instanceof DecimalType value) {
            JsonObject params = new JsonObject();
            params.addProperty("cfgBackupReverseSoc", value.intValue());
            return Optional.of(createControlRequest(params));
        } else if (CHANNEL_ID_GRID_FEED_ENABLED.equals(channelId) && command instanceof OnOffType value) {
            JsonObject params = new JsonObject();
            params.addProperty("cfgFeedGridMode", value == OnOffType.ON ? 2 : 1);
            return Optional.of(createControlRequest(params));
        } else if (CHANNEL_ID_OPERATING_MODE.equals(channelId) && command instanceof StringType value) {
            final String modeKey;
            switch (value.toFullString()) {
                case MODE_AI_SCHEDULE -> modeKey = "operateIntelligentScheduleModeOpen";
                case MODE_SELF_POWERED -> modeKey = "operateSelfPoweredOpen";
                default -> {
                    return Optional.empty();
                }
            }
            JsonObject strategyNode = new JsonObject();
            strategyNode.addProperty(modeKey, true);
            JsonObject params = new JsonObject();
            params.add("cfgEnergyStrategyOperateMode", strategyNode);
            return Optional.of(createControlRequest(params));
        }
        return Optional.empty();
    }

    private JsonObject createControlRequest(JsonObject params) {
        JsonObject result = new JsonObject();
        result.addProperty("cmdId", 17);
        result.addProperty("cmdFunc", 254);
        result.addProperty("dirDest", 1);
        result.addProperty("dirSrc", 1);
        result.addProperty("dest", 2);
        result.addProperty("needAck", true);
        result.add("params", params);
        return result;
    }

    private static List<ChannelMapping> buildMappings(int acOutputCount) {
        ArrayList<ChannelMapping> result = new ArrayList<>(STANDARD_MAPPINGS);
        if (acOutputCount > 0) {
            result.add(AC_OUTPUT_MAPPING);
        }
        if (acOutputCount > 1) {
            result.add(AC_OUTPUT2_MAPPING);
        }
        return result;
    }
}
