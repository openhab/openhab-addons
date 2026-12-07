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
package org.openhab.binding.miio.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.miio.internal.basic.ActionConditions;
import org.openhab.binding.miio.internal.basic.Conversions;
import org.openhab.binding.miio.internal.basic.MiIoDeviceActionCondition;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.types.Command;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * Tests the {@code reversePercent} transformation and the {@code ReversePercent} condition.
 *
 * @author Marcel Verpaalen - Initial contribution
 */
@NonNullByDefault
public class ReversePercentTest {

    private static MiIoDeviceActionCondition condition(@Nullable String parameters) {
        MiIoDeviceActionCondition condition = new MiIoDeviceActionCondition();
        condition.setName("ReversePercent");
        if (parameters != null) {
            condition.setParameters(JsonParser.parseString(parameters).getAsJsonArray());
        }
        return condition;
    }

    private static @Nullable JsonElement write(MiIoDeviceActionCondition condition, Command command) {
        return ActionConditions.executeAction(condition, Map.of(), null, command);
    }

    private static JsonElement read(String transformation, JsonElement value) {
        return Conversions.execute(transformation, value, Map.of());
    }

    @Test
    public void writeDeviceRangeTest() {
        MiIoDeviceActionCondition condition = condition("[1, 100]");
        assertEquals(new JsonPrimitive(100), write(condition, new PercentType(0)));
        assertEquals(new JsonPrimitive(100), write(condition, new PercentType(1)));
        assertEquals(new JsonPrimitive(61), write(condition, new PercentType(40)));
        assertEquals(new JsonPrimitive(51), write(condition, new PercentType(50)));
        assertEquals(new JsonPrimitive(2), write(condition, new PercentType(99)));
        assertEquals(new JsonPrimitive(1), write(condition, new PercentType(100)));
    }

    @Test
    public void readDeviceRangeTest() {
        String transformation = "reversePercent-1,100";
        assertEquals(new JsonPrimitive(100), read(transformation, new JsonPrimitive(0)));
        assertEquals(new JsonPrimitive(100), read(transformation, new JsonPrimitive(1)));
        assertEquals(new JsonPrimitive(61), read(transformation, new JsonPrimitive(40)));
        assertEquals(new JsonPrimitive(51), read(transformation, new JsonPrimitive(50)));
        assertEquals(new JsonPrimitive(50), read(transformation, new JsonPrimitive(51)));
        assertEquals(new JsonPrimitive(2), read(transformation, new JsonPrimitive(99)));
        assertEquals(new JsonPrimitive(0), read(transformation, new JsonPrimitive(100)));
        assertEquals(new JsonPrimitive(0), read(transformation, new JsonPrimitive(101)));
        assertEquals(new JsonPrimitive(61), read("ReversePercent-1,100", new JsonPrimitive("40")));
    }

    @Test
    public void roundTripDeviceRangeTest() {
        MiIoDeviceActionCondition condition = condition("[1, 100]");
        for (int percent = 0; percent <= 100; percent++) {
            JsonElement sent = write(condition, new PercentType(percent));
            assertNotNull(sent);
            // 100 device values cannot hold 101 percentages: 1 % is sent as the coldest value, which reads as 0 %
            int expected = percent == 1 ? 0 : percent;
            assertEquals(new JsonPrimitive(expected), read("reversePercent-1,100", sent), "percent " + percent);
        }
        for (int device = 1; device <= 100; device++) {
            JsonElement percent = read("reversePercent-1,100", new JsonPrimitive(device));
            assertEquals(new JsonPrimitive(device), write(condition, new PercentType(percent.getAsInt())),
                    "device value " + device);
        }
    }

    @Test
    public void roundTripDefaultRangeTest() {
        MiIoDeviceActionCondition condition = condition(null);
        for (int percent = 0; percent <= 100; percent++) {
            JsonElement sent = write(condition, new PercentType(percent));
            assertEquals(new JsonPrimitive(100 - percent), sent);
            assertEquals(new JsonPrimitive(percent), read("reversePercent", new JsonPrimitive(100 - percent)));
        }
    }

    @Test
    public void writeOtherCommandsTest() {
        MiIoDeviceActionCondition condition = condition("[1, 100]");
        assertEquals(new JsonPrimitive(61), write(condition, new DecimalType(40.4)));
        assertEquals(new JsonPrimitive(1), write(condition, new DecimalType(250)));
        assertEquals(new JsonPrimitive(100), write(condition, new DecimalType(-5)));
        assertNull(write(condition, OnOffType.ON));
        assertNull(write(condition, OnOffType.OFF));
        assertNull(write(condition, IncreaseDecreaseType.INCREASE));
        assertNull(write(condition, IncreaseDecreaseType.DECREASE));
        assertNull(write(condition, new StringType("40")));
        assertNull(ActionConditions.executeAction(condition, Map.of(), new JsonPrimitive(40), null));
    }

    @Test
    public void readOtherValuesTest() {
        assertEquals(JsonNull.INSTANCE, read("reversePercent-1,100", new JsonPrimitive("abc")));
        assertEquals(JsonNull.INSTANCE, read("reversePercent-1,100", new JsonObject()));
        assertEquals(JsonNull.INSTANCE, read("reversePercent-1,100", new JsonArray()));
        assertEquals(new JsonPrimitive(61), read("reversePercent-1,100", new JsonPrimitive(39.6)));
    }

    @Test
    public void largeRangeTest() {
        assertEquals(new JsonPrimitive(0), write(condition("[0, 30000000]"), new PercentType(100)));
        assertEquals(new JsonPrimitive(100), read("reversePercent-0,30000000", new JsonPrimitive(0)));
        assertEquals(new JsonPrimitive(Integer.MIN_VALUE),
                write(condition("[" + Integer.MIN_VALUE + ", " + Integer.MAX_VALUE + "]"), new PercentType(100)));
        assertEquals(new JsonPrimitive(50),
                read("reversePercent-" + Integer.MIN_VALUE + "," + Integer.MAX_VALUE, new JsonPrimitive(0)));
    }

    @Test
    public void invalidRangeTest() {
        JsonElement value = new JsonPrimitive(40);
        assertEquals(value, read("reversePercent-100,1", value));
        assertEquals(value, read("reversePercent-1", value));
        assertEquals(value, read("reversePercent-a,100", value));
        assertNull(write(condition("[100, 1]"), new PercentType(40)));
        assertNull(write(condition("[1]"), new PercentType(40)));
        assertNull(write(condition("[{\"min\": 1}, 100]"), new PercentType(40)));
    }
}
