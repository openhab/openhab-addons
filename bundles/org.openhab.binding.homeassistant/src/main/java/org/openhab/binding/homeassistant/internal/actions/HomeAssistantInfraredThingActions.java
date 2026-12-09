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
package org.openhab.binding.homeassistant.internal.actions;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.homeassistant.internal.handler.HomeAssistantThingHandler;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Automation action for sending infrared signals.
 *
 * @author Cody Cutrer - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = HomeAssistantInfraredThingActions.class)
@ThingActionsScope(name = "homeassistant-infrared")
@NonNullByDefault
public class HomeAssistantInfraredThingActions implements ThingActions {
    private static final String INVALID_TIMINGS = "Timings must contain a non-empty sequence of non-zero 32-bit integers";

    private volatile @Nullable HomeAssistantThingHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        this.handler = (HomeAssistantThingHandler) handler;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    @RuleAction(label = "@text/sendInfraredActionLabel", description = "@text/sendInfraredActionDesc")
    public void sendInfrared(
            @ActionInput(name = "timings", type = "java.lang.String", label = "@text/sendInfraredTimingsLabel", description = "@text/sendInfraredTimingsDesc", required = true) @Nullable String timings,
            @ActionInput(name = "modulation", type = "java.lang.Integer", label = "@text/sendInfraredModulationLabel", description = "@text/sendInfraredModulationDesc") @Nullable Integer modulation,
            @ActionInput(name = "repeat_count", type = "java.lang.Integer", label = "@text/sendInfraredRepeatCountLabel", description = "@text/sendInfraredRepeatCountDesc") @Nullable Integer repeatCount,
            @ActionInput(name = "id", type = "java.lang.String", label = "@text/sendInfraredIdLabel", description = "@text/sendInfraredIdDesc") @Nullable String id) {
        sendValidatedTimings(parseTimings(timings), modulation, repeatCount, id);
    }

    private void sendValidatedTimings(List<Integer> timings, @Nullable Integer modulation,
            @Nullable Integer repeatCount, @Nullable String id) {
        HomeAssistantThingHandler handler = this.handler;
        if (handler == null) {
            throw new IllegalStateException("The infrared action has no Thing handler");
        }
        if ((modulation != null && modulation < 0) || (repeatCount != null && repeatCount < 0)) {
            throw new IllegalArgumentException("Modulation and repeat count must be non-negative");
        }
        handler.sendInfrared(timings, modulation, repeatCount == null ? 0 : repeatCount,
                id == null || id.isBlank() ? null : id);
    }

    public void sendInfrared(String timings) {
        sendInfrared(timings, null, null, null);
    }

    public void sendInfrared(String timings, @Nullable Integer modulation) {
        sendInfrared(timings, modulation, null, null);
    }

    public void sendInfrared(String timings, @Nullable Integer modulation, int repeatCount) {
        sendInfrared(timings, modulation, repeatCount, null);
    }

    public void sendInfrared(String timings, @Nullable Integer modulation, @Nullable String id) {
        sendInfrared(timings, modulation, null, id);
    }

    public static void sendInfrared(ThingActions actions, String timings) {
        ((HomeAssistantInfraredThingActions) actions).sendInfrared(timings);
    }

    public static void sendInfrared(ThingActions actions, String timings, @Nullable Integer modulation) {
        ((HomeAssistantInfraredThingActions) actions).sendInfrared(timings, modulation);
    }

    public static void sendInfrared(ThingActions actions, String timings, @Nullable Integer modulation,
            int repeatCount) {
        ((HomeAssistantInfraredThingActions) actions).sendInfrared(timings, modulation, repeatCount);
    }

    public static void sendInfrared(ThingActions actions, String timings, @Nullable Integer modulation,
            @Nullable String id) {
        ((HomeAssistantInfraredThingActions) actions).sendInfrared(timings, modulation, id);
    }

    public static void sendInfrared(ThingActions actions, String timings, @Nullable Integer modulation,
            @Nullable Integer repeatCount, @Nullable String id) {
        ((HomeAssistantInfraredThingActions) actions).sendInfrared(timings, modulation, repeatCount, id);
    }

    public void sendInfrared(List<Integer> timings) {
        sendInfrared(timings, null, null, null);
    }

    public void sendInfrared(List<Integer> timings, @Nullable Integer modulation) {
        sendInfrared(timings, modulation, null, null);
    }

    public void sendInfrared(List<Integer> timings, @Nullable Integer modulation, int repeatCount) {
        sendInfrared(timings, modulation, repeatCount, null);
    }

    public void sendInfrared(List<Integer> timings, @Nullable Integer modulation, @Nullable String id) {
        sendInfrared(timings, modulation, null, id);
    }

    public void sendInfrared(List<Integer> timings, @Nullable Integer modulation, @Nullable Integer repeatCount,
            @Nullable String id) {
        sendValidatedTimings(normalizeTimings(timings), modulation, repeatCount, id);
    }

    public static void sendInfrared(ThingActions actions, List<Integer> timings) {
        ((HomeAssistantInfraredThingActions) actions).sendInfrared(timings);
    }

    public static void sendInfrared(ThingActions actions, List<Integer> timings, @Nullable Integer modulation) {
        ((HomeAssistantInfraredThingActions) actions).sendInfrared(timings, modulation);
    }

    public static void sendInfrared(ThingActions actions, List<Integer> timings, @Nullable Integer modulation,
            int repeatCount) {
        ((HomeAssistantInfraredThingActions) actions).sendInfrared(timings, modulation, repeatCount);
    }

    public static void sendInfrared(ThingActions actions, List<Integer> timings, @Nullable Integer modulation,
            @Nullable String id) {
        ((HomeAssistantInfraredThingActions) actions).sendInfrared(timings, modulation, id);
    }

    public static void sendInfrared(ThingActions actions, List<Integer> timings, @Nullable Integer modulation,
            @Nullable Integer repeatCount, @Nullable String id) {
        ((HomeAssistantInfraredThingActions) actions).sendInfrared(timings, modulation, repeatCount, id);
    }

    private static List<Integer> parseTimings(@Nullable String timings) {
        if (timings == null || timings.isBlank()) {
            throw new IllegalArgumentException(INVALID_TIMINGS);
        }
        try {
            var value = JsonParser.parseString(timings);
            if (!value.isJsonArray() || value.getAsJsonArray().isEmpty()) {
                throw new IllegalArgumentException(INVALID_TIMINGS);
            }
            List<Integer> result = new ArrayList<>();
            for (var timing : value.getAsJsonArray()) {
                if (!timing.isJsonPrimitive() || !timing.getAsJsonPrimitive().isNumber()) {
                    throw new IllegalArgumentException(INVALID_TIMINGS);
                }
                result.add(toDuration(timing.getAsNumber()));
            }
            return result;
        } catch (JsonParseException e) {
            throw new IllegalArgumentException(INVALID_TIMINGS, e);
        }
    }

    private static List<Integer> normalizeTimings(@Nullable List<?> timings) {
        if (timings == null || timings.isEmpty()) {
            throw new IllegalArgumentException(INVALID_TIMINGS);
        }
        List<Integer> result = new ArrayList<>(timings.size());
        // Scripts can pass a Java List containing numeric types other than Integer.
        for (Object timing : timings) {
            if (!(timing instanceof Number number)) {
                throw new IllegalArgumentException(INVALID_TIMINGS);
            }
            result.add(toDuration(number));
        }
        return result;
    }

    private static int toDuration(Number number) {
        try {
            int duration = new BigDecimal(number.toString()).intValueExact();
            if (duration == 0) {
                throw new IllegalArgumentException(INVALID_TIMINGS);
            }
            return duration;
        } catch (NumberFormatException | ArithmeticException e) {
            throw new IllegalArgumentException(INVALID_TIMINGS, e);
        }
    }
}
