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

import java.util.Collections;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.miio.internal.basic.ActionConditions;
import org.openhab.binding.miio.internal.basic.MiIoDeviceActionCondition;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.types.Command;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/**
 * Test case for {@link ActionConditions}
 *
 * @author Marcel Verpaalen - Initial contribution
 *
 */
@NonNullByDefault
public class ActionConditionTest {

    @Test
    public void assertBrightnessExisting() {
        MiIoDeviceActionCondition condition = new MiIoDeviceActionCondition();
        condition.setName("BrightnessExisting");
        Map<String, Object> deviceVariables = Collections.emptyMap();
        JsonElement value = new JsonPrimitive(1);
        JsonElement resp = ActionConditions.executeAction(condition, deviceVariables, value, null);
        // dimmed to 1
        assertNotNull(resp);
        assertEquals(new JsonPrimitive(1), resp);

        // fully on
        value = new JsonPrimitive(100);
        resp = ActionConditions.executeAction(condition, deviceVariables, value, null);
        assertNotNull(resp);
        assertEquals(new JsonPrimitive(100), resp);

        // >100
        value = new JsonPrimitive(200);
        resp = ActionConditions.executeAction(condition, deviceVariables, value, null);
        assertNotNull(resp);
        assertEquals(new JsonPrimitive(100), resp);

        // switched off = invalid brightness
        value = new JsonPrimitive(0);
        resp = ActionConditions.executeAction(condition, deviceVariables, value, null);
        assertNull(resp);
        assertNotEquals(new JsonPrimitive(0), resp);

        value = new JsonPrimitive(-1);
        resp = ActionConditions.executeAction(condition, deviceVariables, value, null);
        assertNull(resp);
        assertNotEquals(new JsonPrimitive(-1), resp);
    }

    @Test
    public void assertLowerCase() {
        MiIoDeviceActionCondition condition = new MiIoDeviceActionCondition();
        condition.setName("LowerCase");
        Map<String, Object> deviceVariables = Collections.emptyMap();

        assertEquals(new JsonPrimitive("on"),
                ActionConditions.executeAction(condition, deviceVariables, new JsonPrimitive("ON"), null));
        assertEquals(new JsonPrimitive("auto"),
                ActionConditions.executeAction(condition, deviceVariables, new JsonPrimitive("auto"), null));
        assertEquals(new JsonPrimitive(5),
                ActionConditions.executeAction(condition, deviceVariables, new JsonPrimitive(5), null));
        assertEquals(new JsonPrimitive(true),
                ActionConditions.executeAction(condition, deviceVariables, new JsonPrimitive(true), null));
        assertNull(ActionConditions.executeAction(condition, deviceVariables, null, null));
    }

    @Test
    public void assertHsbToHue() {
        assertEquals(new JsonPrimitive(240L), hsbToHue(HSBType.valueOf("240,100,50")));
        assertEquals(new JsonPrimitive(0L), hsbToHue(HSBType.valueOf("0,100,50")));
        assertEquals(new JsonPrimitive(359L), hsbToHue(HSBType.valueOf("359,100,50")));
        assertEquals(new JsonPrimitive(359L), hsbToHue(HSBType.valueOf("359.4,100,50")));
        // rounds to 360
        assertEquals(new JsonPrimitive(0L), hsbToHue(HSBType.valueOf("359.6,100,50")));
        assertEquals(new JsonPrimitive(240L), hsbToHue(HSBType.valueOf("240,1,1")));
    }

    @Test
    public void assertHsbToHueRejectsCommandsWithoutHue() {
        assertNull(hsbToHue(HSBType.valueOf("240,100,0")));
        assertNull(hsbToHue(HSBType.valueOf("240,100,0.5")));
        assertNull(hsbToHue(HSBType.valueOf("240,0,50")));
        assertNull(hsbToHue(HSBType.valueOf("240,0.5,50")));
        assertNull(hsbToHue(new PercentType(40)));
        assertNull(hsbToHue(new DecimalType(240)));
        assertNull(hsbToHue(OnOffType.ON));
        assertNull(hsbToHue(new StringType("240")));
        assertNull(hsbToHue(null));
    }

    private static @Nullable JsonElement hsbToHue(@Nullable Command command) {
        MiIoDeviceActionCondition condition = new MiIoDeviceActionCondition();
        condition.setName("HSBToHue");
        return ActionConditions.executeAction(condition, Map.of(), new JsonPrimitive(50), command);
    }
}
