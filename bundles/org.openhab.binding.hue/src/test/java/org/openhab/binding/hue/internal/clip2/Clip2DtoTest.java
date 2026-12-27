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
package org.openhab.binding.hue.internal.clip2;

import static org.junit.jupiter.api.Assertions.*;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.lang.reflect.Field;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.hue.internal.api.dto.clip2.ActionEntry;
import org.openhab.binding.hue.internal.api.dto.clip2.Alerts;
import org.openhab.binding.hue.internal.api.dto.clip2.Button;
import org.openhab.binding.hue.internal.api.dto.clip2.ColorXy;
import org.openhab.binding.hue.internal.api.dto.clip2.ContactReport;
import org.openhab.binding.hue.internal.api.dto.clip2.Dimming;
import org.openhab.binding.hue.internal.api.dto.clip2.Effects;
import org.openhab.binding.hue.internal.api.dto.clip2.Event;
import org.openhab.binding.hue.internal.api.dto.clip2.Gradient;
import org.openhab.binding.hue.internal.api.dto.clip2.LightLevel;
import org.openhab.binding.hue.internal.api.dto.clip2.MetaData;
import org.openhab.binding.hue.internal.api.dto.clip2.MirekSchema;
import org.openhab.binding.hue.internal.api.dto.clip2.Motion;
import org.openhab.binding.hue.internal.api.dto.clip2.PairXy;
import org.openhab.binding.hue.internal.api.dto.clip2.Power;
import org.openhab.binding.hue.internal.api.dto.clip2.ProductData;
import org.openhab.binding.hue.internal.api.dto.clip2.RelativeRotary;
import org.openhab.binding.hue.internal.api.dto.clip2.Resource;
import org.openhab.binding.hue.internal.api.dto.clip2.ResourceReference;
import org.openhab.binding.hue.internal.api.dto.clip2.Resources;
import org.openhab.binding.hue.internal.api.dto.clip2.Rotation;
import org.openhab.binding.hue.internal.api.dto.clip2.RotationEvent;
import org.openhab.binding.hue.internal.api.dto.clip2.Sound;
import org.openhab.binding.hue.internal.api.dto.clip2.TamperReport;
import org.openhab.binding.hue.internal.api.dto.clip2.Temperature;
import org.openhab.binding.hue.internal.api.dto.clip2.TimedEffects;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.ActionType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.Archetype;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.BatteryStateType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.ButtonEventType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.ChimeType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.DirectionType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.EffectType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.ResourceType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.RotationEventType;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.SoundValue;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.UpdateStatusV2;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.ZigbeeStatus;
import org.openhab.binding.hue.internal.api.dto.clip2.helper.Setters;
import org.openhab.binding.hue.internal.api.serialization.InstantDeserializer;
import org.openhab.binding.hue.internal.exceptions.CriticalFieldMissingException;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.openhab.core.util.ColorUtil;
import org.openhab.core.util.ColorUtil.Gamut;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

/**
 * JUnit test for CLIP 2 DTOs.
 *
 * @author Andrew Fiddian-Green - Initial contribution
 */
@NonNullByDefault
class Clip2DtoTest {

    private static final Gson GSON = new GsonBuilder().registerTypeAdapter(Instant.class, new InstantDeserializer())
            .create();

    /**
     * Load the test JSON payload string from a file
     */
    private String load(String fileName) {
        try (FileReader file = new FileReader(String.format("src/test/resources/%s.json", fileName));
                BufferedReader reader = new BufferedReader(file)) {
            StringBuilder builder = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line).append("\n");
            }
            return builder.toString();
        } catch (IOException e) {
            fail(e.getMessage());
        }
        return "";
    }

    @Test
    void testButton() {
        String json = load(ResourceType.BUTTON.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.BUTTON, item.getType());
        Button button = item.getButton();
        assertNotNull(button);
        assertEquals(new DecimalType(2003),
                item.getButtonEventState(Map.of("00000000-0000-0000-0000-000000000001", 2)));
        assertEquals(new DateTimeType("2023-09-17T18:51:36.959+0000"), item.getButtonLastUpdatedState());
    }

    @Test
    void testBellButton() {
        String json = load(ResourceType.BELL_BUTTON.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.BELL_BUTTON, item.getType());
        Button button = item.getButton();
        assertNotNull(button);
        assertEquals(new DateTimeType("2023-09-17T18:51:36.959+0000"), item.getButtonLastUpdatedState());
    }

    @Test
    void testButtonDeprecated() {
        String json = load(ResourceType.BUTTON.name().toLowerCase() + "_deprecated");
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(43, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.BUTTON, item.getType());
        Button button = item.getButton();
        assertNotNull(button);
        assertEquals(ButtonEventType.SHORT_RELEASE, button.getLastEvent());
    }

    @Test
    void testDevice() {
        String json = load(ResourceType.DEVICE.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(34, list.size());
        boolean itemFound = false;
        for (Resource item : list) {
            assertEquals(ResourceType.DEVICE, item.getType());
            ProductData productData = item.getProductData();
            assertNotNull(productData);
            if (productData.getProductArchetype() == Archetype.BRIDGE_V2) {
                itemFound = true;
                assertEquals("BSB002", productData.getModelId());
                assertEquals("Signify Netherlands B.V.", productData.getManufacturerName());
                assertEquals("Philips hue", productData.getProductName());
                assertNull(productData.getHardwarePlatformType());
                assertTrue(productData.getCertified());
                assertEquals("1.53.1953188020", productData.getSoftwareVersion());
                break;
            }
        }
        assertTrue(itemFound);
    }

    @Test
    void testDevicePower() {
        String json = load(ResourceType.DEVICE_POWER.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(16, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.DEVICE_POWER, item.getType());
        Power power = item.getPowerState();
        assertNotNull(power);
        assertEquals(60, power.getBatteryLevel());
        assertEquals(BatteryStateType.NORMAL, power.getBatteryState());
    }

    @Test
    void testGroupedLight() throws CriticalFieldMissingException {
        String json = load(ResourceType.GROUPED_LIGHT.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(15, list.size());
        int itemsFound = 0;
        for (Resource item : list) {
            assertEquals(ResourceType.GROUPED_LIGHT, item.getType());
            Alerts alert;
            switch (item.getId()) {
                case "db4fd630-3798-40de-b642-c1ef464bf770":
                    itemsFound++;
                    assertEquals(OnOffType.OFF, item.getOnOffState());
                    assertEquals(PercentType.ZERO, item.getBrightnessState());
                    alert = item.getAlerts();
                    assertNotNull(alert);
                    for (ActionType actionValue : alert.getActionValues()) {
                        assertEquals(ActionType.BREATHE, actionValue);
                    }
                    break;
                case "9228d710-3c54-4ae4-8c88-bfe57d8fd220":
                    itemsFound++;
                    assertEquals(OnOffType.ON, item.getOnOffState());
                    assertEquals(PercentType.HUNDRED, item.getBrightnessState());
                    alert = item.getAlerts();
                    assertNotNull(alert);
                    for (ActionType actionValue : alert.getActionValues()) {
                        assertEquals(ActionType.BREATHE, actionValue);
                    }
                    break;
                default:
            }
        }
        assertEquals(2, itemsFound);
    }

    @Test
    void testLight() throws CriticalFieldMissingException {
        String json = load(ResourceType.LIGHT.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(18, list.size());
        int itemFoundCount = 0;
        for (Resource item : list) {
            assertEquals(ResourceType.LIGHT, item.getType());
            MetaData metaData = item.getMetaData();
            assertNotNull(metaData);
            String name = metaData.getName();
            assertNotNull(name);
            State state;
            if (name.contains("Bay Window Lamp")) {
                itemFoundCount++;
                assertEquals(ResourceType.LIGHT, item.getType());
                assertEquals(OnOffType.OFF, item.getOnOffState());
                state = item.getBrightnessState();
                PercentType percentState = assertInstanceOf(PercentType.class, state);
                assertEquals(0, percentState.doubleValue(), 0.1);
                item.setOnOff(OnOffType.ON);
                state = item.getBrightnessState();
                percentState = assertInstanceOf(PercentType.class, state);
                assertEquals(93.0, percentState.doubleValue(), 0.1);
                ColorXy colorXY = item.getColorXy();
                assertNotNull(colorXY);
                PairXy pairXy = colorXY.getXY();
                assertNotNull(pairXy);
                double[] xy = pairXy.getXY();
                assertNotNull(xy);
                assertEquals(2, xy.length);
                assertEquals(0.6367, xy[0]);
                assertEquals(0.3503, xy[1]);
                Gamut gamut = colorXY.getGamut();
                assertNotNull(gamut);
                state = item.getColorState();
                HSBType hsbState = assertInstanceOf(HSBType.class, state);
                xy = ColorUtil.hsbToXY(hsbState, gamut);
                assertEquals(0.6367, xy[0], 0.01); // note: rounding errors !!
                assertEquals(0.3503, xy[1], 0.01); // note: rounding errors !!
                assertEquals(item.getBrightnessState(), hsbState.getBrightness());
                Alerts alert = item.getAlerts();
                assertNotNull(alert);
                for (ActionType actionValue : alert.getActionValues()) {
                    assertEquals(ActionType.BREATHE, actionValue);
                }
            }
            if (name.contains("Table Lamp A")) {
                itemFoundCount++;
                assertEquals(ResourceType.LIGHT, item.getType());
                assertEquals(OnOffType.OFF, item.getOnOffState());
                state = item.getBrightnessState();
                PercentType percentState = assertInstanceOf(PercentType.class, state);
                assertEquals(0, percentState.doubleValue(), 0.1);
                item.setOnOff(OnOffType.ON);
                state = item.getBrightnessState();
                percentState = assertInstanceOf(PercentType.class, state);
                assertEquals(56.7, percentState.doubleValue(), 0.1);
                MirekSchema mirekSchema = item.getMirekSchema();
                assertNotNull(mirekSchema);
                assertEquals(153, mirekSchema.getMirekMinimum());
                assertEquals(454, mirekSchema.getMirekMaximum());

                // test color temperature percent value on light's own scale
                state = item.getColorTemperaturePercentState();
                percentState = assertInstanceOf(PercentType.class, state);
                assertEquals(96.3, percentState.doubleValue(), 0.1);
                state = item.getColorTemperatureAbsoluteState();
                QuantityType<?> quantityState = assertInstanceOf(QuantityType.class, state);
                assertEquals(2257.3, quantityState.doubleValue(), 0.1);

                // test color temperature percent value on the default (full) scale
                MirekSchema temp = item.getMirekSchema();
                item.setMirekSchema(MirekSchema.DEFAULT_SCHEMA);
                state = item.getColorTemperaturePercentState();
                percentState = assertInstanceOf(PercentType.class, state);
                assertEquals(83.6, percentState.doubleValue(), 0.1);
                state = item.getColorTemperatureAbsoluteState();
                quantityState = assertInstanceOf(QuantityType.class, state);
                assertEquals(2257.3, quantityState.doubleValue(), 0.1);
                item.setMirekSchema(temp);

                // change colour temperature percent to zero
                Setters.setColorTemperaturePercent(item, PercentType.ZERO, null);
                assertEquals(PercentType.ZERO, item.getColorTemperaturePercentState());
                state = item.getColorTemperatureAbsoluteState();
                quantityState = assertInstanceOf(QuantityType.class, state);
                assertEquals(6535.9, quantityState.doubleValue(), 0.1);

                // change colour temperature percent to 100
                Setters.setColorTemperaturePercent(item, PercentType.HUNDRED, null);
                assertEquals(PercentType.HUNDRED, item.getColorTemperaturePercentState());
                state = item.getColorTemperatureAbsoluteState();
                quantityState = assertInstanceOf(QuantityType.class, state);
                assertEquals(2202.6, quantityState.doubleValue(), 0.1);

                // change colour temperature kelvin to 4000 K
                Setters.setColorTemperatureAbsolute(item, QuantityType.valueOf("4000 K"), null);
                state = item.getColorTemperaturePercentState();
                percentState = assertInstanceOf(PercentType.class, state);
                assertEquals(32.2, percentState.doubleValue(), 0.1);
                assertEquals(QuantityType.valueOf("4000 K"), item.getColorTemperatureAbsoluteState());

                assertEquals(UnDefType.NULL, item.getColorState());
                Alerts alert = item.getAlerts();
                assertNotNull(alert);
                for (ActionType actionValue : alert.getActionValues()) {
                    assertEquals(ActionType.BREATHE, actionValue);
                }
            }
            if (name.contains("Signe gulvlampe")) {
                itemFoundCount++;
                assertEquals(ResourceType.LIGHT, item.getType());

                // test gradient points (get)
                Gradient gradient = item.getGradient();
                assertNotNull(gradient);
                List<PairXy> points = gradient.getXyPoints();
                assertNotNull(points);
                assertEquals(5, points.size());
                PairXy point1 = points.get(0);
                assertNotNull(point1);
                double[] xy1 = point1.getXY();
                assertNotNull(xy1);
                assertEquals(2, xy1.length);
                assertEquals(0.5791, xy1[0]);
                assertEquals(0.3876, xy1[1]);
                PairXy point5 = points.get(4);
                assertNotNull(point5);
                double[] xy5 = point5.getXY();
                assertNotNull(xy5);
                assertEquals(2, xy5.length);
                assertEquals(0.5704, xy5[0]);
                assertEquals(0.2691, xy5[1]);

                // test gradient points (set + get)
                gradient.setPointXy(2, new PairXy().setXY(new double[] { 0.5, 0.3 }));
                points = gradient.getXyPoints();
                assertNotNull(points);
                assertEquals(5, points.size());
                PairXy point2 = points.get(2);
                assertNotNull(point2);
                double[] xy2 = point2.getXY();
                assertNotNull(xy2);
                assertEquals(2, xy2.length);
                assertEquals(0.5, xy2[0]);
                assertEquals(0.3, xy2[1]);

                List<PairXy> points2 = gradient.getXyPoints();
                assertThrows(IndexOutOfBoundsException.class, () -> points2.get(-1));
                assertThrows(IndexOutOfBoundsException.class, () -> points2.get(5));

                PairXy pairXy = new PairXy().setXY(new double[] { 0.5, 0.3 });
                assertThrows(IndexOutOfBoundsException.class, () -> gradient.setPointXy(-1, pairXy));
                assertThrows(IndexOutOfBoundsException.class, () -> gradient.setPointXy(5, pairXy));
            }
        }
        assertEquals(3, itemFoundCount);
    }

    @Test
    void testLightLevel() {
        String json = load(ResourceType.LIGHT_LEVEL.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.LIGHT_LEVEL, item.getType());
        Boolean enabled = item.getEnabled();
        assertNotNull(enabled);
        assertTrue(enabled);
        assertEquals(QuantityType.valueOf("1.2792921774337476 lx"), item.getLightLevelState());
        assertEquals(new DateTimeType("2023-09-11T19:20:02.958+0000"), item.getLightLevelLastUpdatedState());
    }

    @Test
    void testLightLevelDeprecated() {
        String json = load(ResourceType.LIGHT_LEVEL.name().toLowerCase() + "_deprecated");
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.LIGHT_LEVEL, item.getType());
        Boolean enabled = item.getEnabled();
        assertNotNull(enabled);
        assertTrue(enabled);
        LightLevel lightLevel = item.getLightLevel();
        assertNotNull(lightLevel);
        assertEquals(12725, lightLevel.getLightLevel());
        assertTrue(lightLevel.isLightLevelValid());
    }

    @Test
    void testRelativeRotaryDeprecated() {
        String json = load(ResourceType.RELATIVE_ROTARY.name().toLowerCase() + "_deprecated");
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.RELATIVE_ROTARY, item.getType());
        RelativeRotary relativeRotary = item.getRelativeRotary();
        assertNotNull(relativeRotary);
        RotationEvent rotationEvent = relativeRotary.getLastEvent();
        assertNotNull(rotationEvent);
        assertEquals(RotationEventType.REPEAT, rotationEvent.getAction());
        Rotation rotation = rotationEvent.getRotation();
        assertNotNull(rotation);
        assertEquals(DirectionType.CLOCK_WISE, rotation.getDirection());
        assertEquals(400, rotation.getDuration());
        assertEquals(30, rotation.getSteps());
        assertEquals(new DecimalType(30), relativeRotary.getStepsState());
        assertEquals(new StringType(ButtonEventType.REPEAT.name()), relativeRotary.getActionState());
    }

    @Test
    void testResourceMerging() throws CriticalFieldMissingException {
        // create resource one
        Resource one = new Resource(ResourceType.LIGHT).setId("AARDVARK");
        assertNotNull(one);
        Setters.setColorXy(one, HSBType.RED, null);
        one.setBrightness(PercentType.HUNDRED);
        ColorXy xy = one.getColorXy();
        assertNotNull(xy);
        xy.setGamut(ColorUtil.DEFAULT_GAMUT);
        HSBType colorState = assertInstanceOf(HSBType.class, one.getColorState());
        assertEquals(PercentType.HUNDRED, one.getBrightnessState());
        assertTrue(HSBType.RED.closeTo(colorState, 0.01));

        // switching off should change HSB and Brightness
        one.setOnOff(OnOffType.OFF);
        colorState = assertInstanceOf(HSBType.class, one.getColorState());
        assertEquals(PercentType.ZERO, colorState.getBrightness());
        assertEquals(PercentType.ZERO, one.getBrightnessState());
        one.setOnOff(OnOffType.ON);

        // setting brightness to zero should change it to the minimum dimming level
        one.setBrightness(PercentType.ZERO);
        colorState = assertInstanceOf(HSBType.class, one.getColorState());
        assertEquals(0.0, colorState.getBrightness().doubleValue(), 0.01);
        assertEquals(0.0, ((PercentType) one.getBrightnessState()).doubleValue(), 0.01);
        one.setOnOff(OnOffType.ON);

        // null its Dimming field
        try {
            Field dimming = one.getClass().getDeclaredField("dimming");
            dimming.setAccessible(true);
            dimming.set(one, null);
        } catch (NoSuchFieldException | SecurityException | IllegalArgumentException | IllegalAccessException e) {
            fail();
        }

        // confirm that brightness is no longer valid, and therefore that color is also no longer valid
        assertEquals(UnDefType.NULL, one.getBrightnessState());
        assertThrows(CriticalFieldMissingException.class, () -> one.getColorState());

        PercentType testBrightness = new PercentType(42);

        // create resource two
        Resource two = new Resource(ResourceType.DEVICE).setId("ALLIGATOR");
        assertNotNull(two);
        two.setBrightness(testBrightness);
        assertEquals(UnDefType.NULL, two.getColorState());
        assertEquals(testBrightness, two.getBrightnessState());

        // merge two => one
        Setters.setResource(one, two);

        // confirm that brightness and color are both once more valid
        assertEquals("AARDVARK", one.getId());
        assertEquals(ResourceType.LIGHT, one.getType());
        assertEquals(testBrightness, one.getBrightnessState());
        colorState = assertInstanceOf(HSBType.class, one.getColorState());
        assertTrue((new HSBType(DecimalType.ZERO, PercentType.HUNDRED, testBrightness)).closeTo(colorState, 0.01));
    }

    @Test
    void testOnOff() throws CriticalFieldMissingException {
        Resource light = new Resource(ResourceType.LIGHT).setId("AARDVARK");
        assertNotNull(light);

        State state = light.getOnOffState();
        assertEquals(UnDefType.NULL, state);

        // pure on/off device OFF
        light.setOnOff(OnOffType.OFF);
        state = light.getOnOffState();
        assertEquals(OnOffType.OFF, state);
        state = light.getSwitchState();
        assertEquals(OnOffType.OFF, state);

        // pure on/off device OFF
        light.setOnOff(OnOffType.ON);
        state = light.getOnOffState();
        assertEquals(OnOffType.ON, state);
        state = light.getSwitchState();
        assertEquals(OnOffType.ON, state);

        // add an empty dimming field to the light
        Dimming dimming = new Dimming();
        light.setDimming(dimming);
        light.setOnOff(OnOffType.ON);
        light.setOnOff(OnOffType.OFF);
        state = light.getOnOffState();
        assertEquals(OnOffType.OFF, state);
        state = light.getSwitchState();
        assertEquals(OnOffType.OFF, state);

        // add a 100% brightness value
        dimming.setBrightness(100.0);
        light.setOnOff(OnOffType.OFF);
        state = light.getOnOffState();
        assertEquals(OnOffType.OFF, state);
        state = light.getSwitchState();
        assertEquals(OnOffType.OFF, state);
    }

    @Test
    void testRoomGroup() {
        String json = load(ResourceType.ROOM.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(6, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.ROOM, item.getType());
        List<ResourceReference> children = item.getChildren();
        assertEquals(2, children.size());
        ResourceReference child = children.get(0);
        assertNotNull(child);
        assertEquals("0d47bd3d-d82b-4a21-893c-299bff18e22a", child.getId());
        assertEquals(ResourceType.DEVICE, child.getType());
        List<ResourceReference> services = item.getServiceReferences();
        assertEquals(1, services.size());
        ResourceReference service = services.get(0);
        assertNotNull(service);
        assertEquals("08947162-67be-4ed5-bfce-f42dade42416", service.getId());
        assertEquals(ResourceType.GROUPED_LIGHT, service.getType());
    }

    @Test
    void testScene() throws CriticalFieldMissingException {
        String json = load(ResourceType.SCENE.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(123, list.size());
        Resource item = list.get(0);
        List<ActionEntry> actions = item.getActions();
        assertNotNull(actions);
        assertEquals(3, actions.size());
        ActionEntry actionEntry = actions.get(0);
        assertNotNull(actionEntry);
        Resource action = actionEntry.getAction();
        assertNotNull(action);
        assertEquals(OnOffType.ON, action.getOnOffState());
    }

    @Test
    void testSmartScene() {
        String json = load(ResourceType.SMART_SCENE.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        ResourceReference group = item.getGroup();
        assertNotNull(group);
        String groupId = group.getId();
        assertNotNull(groupId);
        assertFalse(groupId.isBlank());
        ResourceType type = group.getType();
        assertNotNull(type);
        assertEquals(ResourceType.ROOM, type);
        Boolean state = item.getSmartSceneActive();
        assertNotNull(state);
        assertFalse(state);
    }

    @Test
    void testSensor2Motion() {
        String json = load(ResourceType.MOTION.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.MOTION, item.getType());
        Boolean enabled = item.getEnabled();
        assertNotNull(enabled);
        assertTrue(enabled);
        assertEquals(OnOffType.ON, item.getMotionState());
        assertEquals(new DateTimeType("2023-09-04T20:04:30.395+0000"), item.getMotionLastUpdatedState());
    }

    @Test
    void testSensor2MotionDeprecated() {
        String json = load(ResourceType.MOTION.name().toLowerCase() + "_deprecated");
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.MOTION, item.getType());
        Boolean enabled = item.getEnabled();
        assertNotNull(enabled);
        assertTrue(enabled);
        Motion motion = item.getMotion();
        assertNotNull(motion);
        assertTrue(motion.isMotion());
        assertTrue(motion.isMotionValid());
    }

    @Test
    void testSetGetPureColors() throws CriticalFieldMissingException {
        Resource resource = new Resource(ResourceType.LIGHT);
        assertNotNull(resource);
        resource.setDimming(new Dimming().setBrightness(100.0));

        HSBType cyan = new HSBType("180,100,100");
        HSBType yellow = new HSBType("60,100,100");
        HSBType magenta = new HSBType("300,100,100");

        for (HSBType color : Set.of(HSBType.WHITE, HSBType.RED, HSBType.GREEN, HSBType.BLUE, cyan, yellow, magenta)) {
            Setters.setColorXy(resource, color, null);
            ColorXy xy = resource.getColorXy();
            assertNotNull(xy);
            xy.setGamut(ColorUtil.DEFAULT_GAMUT);
            State state = resource.getColorState();
            HSBType hsbState = assertInstanceOf(HSBType.class, state);
            assertTrue(color.closeTo(hsbState, 0.01));
        }
    }

    @Test
    void testSseLightOrGroupEvent() {
        String json = load("event");
        List<Event> eventList = GSON.fromJson(json, Event.EVENT_LIST_TYPE);
        assertNotNull(eventList);
        assertEquals(3, eventList.size());
        Event event = eventList.get(0);
        List<Resource> resources = event.getData();
        assertEquals(9, resources.size());
        for (Resource r : resources) {
            ResourceType type = r.getType();
            assertTrue(ResourceType.LIGHT == type || ResourceType.GROUPED_LIGHT == type);
        }
    }

    @Test
    void testSseSceneEvent() {
        String json = load("event");
        List<Event> eventList = GSON.fromJson(json, Event.EVENT_LIST_TYPE);
        assertNotNull(eventList);
        assertEquals(3, eventList.size());
        Event event = eventList.get(2);
        List<Resource> resources = event.getData();
        assertEquals(6, resources.size());
        Resource resource = resources.get(1);
        assertEquals(ResourceType.SCENE, resource.getType());
        JsonObject status = resource.getStatus();
        assertNotNull(status);
        JsonElement active = status.get("active");
        assertNotNull(active);
        assertTrue(active.isJsonPrimitive());
        assertEquals("inactive", active.getAsString());
        Boolean isActive = resource.getSceneActive();
        assertNotNull(isActive);
        assertEquals(Boolean.FALSE, isActive);
    }

    @Test
    void testTemperature() {
        String json = load(ResourceType.TEMPERATURE.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.TEMPERATURE, item.getType());
        Boolean enabled = item.getEnabled();
        assertNotNull(enabled);
        assertTrue(enabled);
        assertEquals(QuantityType.valueOf("23.34 °C"), item.getTemperatureState());
        assertEquals(new DateTimeType("2023-09-06T18:22:07.016+0000"), item.getTemperatureLastUpdatedState());
    }

    @Test
    void testTemperatureDeprecated() {
        String json = load(ResourceType.TEMPERATURE.name().toLowerCase() + "_deprecated");
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.TEMPERATURE, item.getType());
        Boolean enabled = item.getEnabled();
        assertNotNull(enabled);
        assertTrue(enabled);
        Temperature temperature = item.getTemperature();
        assertNotNull(temperature);
        assertEquals(17.2, temperature.getTemperature(), 0.1);
        assertTrue(temperature.isTemperatureValid());
    }

    @Test
    void testValidJson() {
        for (ResourceType res : ResourceType.values()) {
            if (!ResourceType.SSE_TYPES.contains(res)) {
                try {
                    String file = res.name().toLowerCase();
                    String json = load(file);
                    JsonElement jsonElement = JsonParser.parseString(json);
                    assertTrue(jsonElement.isJsonObject());
                } catch (JsonSyntaxException e) {
                    fail(res.name());
                }
            }
        }
    }

    @Test
    void testZigbeeStatus() {
        String json = load(ResourceType.ZIGBEE_CONNECTIVITY.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(35, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.ZIGBEE_CONNECTIVITY, item.getType());
        ZigbeeStatus zigbeeStatus = item.getZigbeeStatus();
        assertNotNull(zigbeeStatus);
        assertEquals("Connected", zigbeeStatus.toString());
    }

    @Test
    void testZoneGroup() {
        String json = load(ResourceType.ZONE.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(7, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.ZONE, item.getType());
        List<ResourceReference> children = item.getChildren();
        assertEquals(1, children.size());
        ResourceReference child = children.get(0);
        assertNotNull(child);
        assertEquals("bcad47a0-3f1f-498c-a8aa-3cf389965219", child.getId());
        assertEquals(ResourceType.LIGHT, child.getType());
        List<ResourceReference> services = item.getServiceReferences();
        assertEquals(1, services.size());
        ResourceReference service = services.get(0);
        assertNotNull(service);
        assertEquals("db4fd630-3798-40de-b642-c1ef464bf770", service.getId());
        assertEquals(ResourceType.GROUPED_LIGHT, service.getType());
    }

    @Test
    void testSecurityContact() {
        String json = load(ResourceType.CONTACT.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource resource = list.get(0);
        assertEquals(ResourceType.CONTACT, resource.getType());

        assertEquals(OpenClosedType.CLOSED, resource.getContactState());
        assertEquals(new DateTimeType("2023-10-10T19:10:55.919Z"), resource.getContactLastUpdatedState());

        resource.setContactReport(new ContactReport().setLastChanged(Instant.now()).setContactState("no_contact"));
        assertEquals(OpenClosedType.OPEN, resource.getContactState());
        assertInstanceOf(DateTimeType.class, resource.getContactLastUpdatedState());
    }

    @Test
    void testSecurityTamper() {
        String json = load(ResourceType.TAMPER.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource resource = list.get(0);
        assertEquals(ResourceType.TAMPER, resource.getType());

        assertEquals(OpenClosedType.CLOSED, resource.getTamperState());
        assertEquals(new DateTimeType("2023-01-01T00:00:00.001Z"), resource.getTamperLastUpdatedState());

        Instant start = Instant.now();
        List<TamperReport> tamperReports;
        State state;

        tamperReports = new ArrayList<>();
        tamperReports.add(new TamperReport().setTamperState("not_tampered").setLastChanged(start));
        resource.setTamperReports(tamperReports);
        assertEquals(OpenClosedType.CLOSED, resource.getTamperState());
        state = resource.getTamperLastUpdatedState();
        DateTimeType dateTimeState = assertInstanceOf(DateTimeType.class, state);
        assertEquals(start, dateTimeState.getInstant());

        tamperReports = new ArrayList<>();
        tamperReports.add(new TamperReport().setTamperState("not_tampered").setLastChanged(start));
        tamperReports.add(new TamperReport().setTamperState("tampered").setLastChanged(start.plusSeconds(1)));
        resource.setTamperReports(tamperReports);
        assertEquals(OpenClosedType.OPEN, resource.getTamperState());
        state = resource.getTamperLastUpdatedState();
        dateTimeState = assertInstanceOf(DateTimeType.class, state);
        assertEquals(start.plusSeconds(1), dateTimeState.getInstant());

        tamperReports = new ArrayList<>();
        tamperReports.add(new TamperReport().setTamperState("not_tampered").setLastChanged(start));
        tamperReports.add(new TamperReport().setTamperState("tampered").setLastChanged(start.plusSeconds(1)));
        tamperReports.add(new TamperReport().setTamperState("not_tampered").setLastChanged(start.plusSeconds(2)));
        resource.setTamperReports(tamperReports);
        assertEquals(OpenClosedType.CLOSED, resource.getTamperState());
        state = resource.getTamperLastUpdatedState();
        dateTimeState = assertInstanceOf(DateTimeType.class, state);
        assertEquals(start.plusSeconds(2), dateTimeState.getInstant());
    }

    @Test
    void testCameraMotion() {
        String json = load(ResourceType.CAMERA_MOTION.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource resource = list.get(0);
        assertEquals(ResourceType.CAMERA_MOTION, resource.getType());

        Boolean enabled = resource.getEnabled();
        assertNotNull(enabled);
        assertTrue(enabled);
        assertEquals(OnOffType.ON, resource.getMotionState());
        assertEquals(new DateTimeType("2020-04-01T20:04:30.395Z"), resource.getMotionLastUpdatedState());
    }

    @Test
    void testFixedEffectSetter() {
        Resource source;
        Resource target;
        Effects resultEffect;

        // no source effects
        source = new Resource(ResourceType.LIGHT);
        target = new Resource(ResourceType.LIGHT);
        Setters.setResource(target, source);
        assertNull(target.getFixedEffects());

        // valid source fixed effects
        source = new Resource(ResourceType.LIGHT).setFixedEffects(
                new Effects().setStatusValues(List.of("NO_EFFECT", "SPARKLE", "CANDLE")).setEffect(EffectType.SPARKLE));
        target = new Resource(ResourceType.LIGHT);
        Setters.setResource(target, source);
        resultEffect = target.getFixedEffects();
        assertNotNull(resultEffect);
        assertEquals(EffectType.SPARKLE, resultEffect.getEffect());
        assertEquals(3, resultEffect.getStatusValues().size());

        // valid but different source and target fixed effects
        source = new Resource(ResourceType.LIGHT).setFixedEffects(
                new Effects().setStatusValues(List.of("NO_EFFECT", "SPARKLE", "CANDLE")).setEffect(EffectType.SPARKLE));
        target = new Resource(ResourceType.LIGHT).setFixedEffects(
                new Effects().setStatusValues(List.of("NO_EFFECT", "FIRE")).setEffect(EffectType.FIRE));
        Setters.setResource(target, source);
        resultEffect = target.getFixedEffects();
        assertNotNull(resultEffect);
        assertNotEquals(EffectType.SPARKLE, resultEffect.getEffect());
        assertEquals(3, resultEffect.getStatusValues().size());

        // partly valid source fixed effects
        source = new Resource(ResourceType.LIGHT).setFixedEffects(new Effects().setStatusValues(List.of("SPARKLE"))
                .setEffect(EffectType.SPARKLE).setStatusValues(List.of()));
        target = new Resource(ResourceType.LIGHT);
        Setters.setResource(target, source);
        resultEffect = target.getFixedEffects();
        assertNotNull(resultEffect);
        assertEquals(EffectType.SPARKLE, resultEffect.getEffect());
        assertEquals(0, resultEffect.getStatusValues().size());
        assertFalse(resultEffect.allows(EffectType.SPARKLE));
        assertFalse(resultEffect.allows(EffectType.NO_EFFECT));
    }

    @Test
    void testTimedEffectSetter() {
        Resource source;
        Resource target;
        Effects resultEffect;

        // no source effects
        source = new Resource(ResourceType.LIGHT);
        target = new Resource(ResourceType.LIGHT);
        Setters.setResource(target, source);
        assertNull(target.getTimedEffects());

        // valid source timed effects
        source = new Resource(ResourceType.LIGHT).setTimedEffects((TimedEffects) new TimedEffects()
                .setStatusValues(List.of("NO_EFFECT", "SUNRISE")).setEffect(EffectType.NO_EFFECT));
        target = new Resource(ResourceType.LIGHT);
        Setters.setResource(target, source);
        resultEffect = target.getTimedEffects();
        assertNotNull(resultEffect);
        assertEquals(EffectType.NO_EFFECT, resultEffect.getEffect());
        assertEquals(2, resultEffect.getStatusValues().size());

        // valid but different source and target timed effects
        source = new Resource(ResourceType.LIGHT)
                .setTimedEffects((TimedEffects) new TimedEffects().setDuration(Duration.ofMinutes(11))
                        .setStatusValues(List.of("NO_EFFECT", "SPARKLE", "CANDLE")).setEffect(EffectType.SPARKLE));
        target = new Resource(ResourceType.LIGHT).setTimedEffects((TimedEffects) new TimedEffects()
                .setStatusValues(List.of("NO_EFFECT", "FIRE")).setEffect(EffectType.FIRE));
        Setters.setResource(target, source);
        resultEffect = target.getTimedEffects();
        assertNotNull(resultEffect);
        assertNotEquals(EffectType.SPARKLE, resultEffect.getEffect());
        assertEquals(3, resultEffect.getStatusValues().size());
        TimedEffects resultTimedEffects = assertInstanceOf(TimedEffects.class, resultEffect);
        assertEquals(Duration.ofMinutes(11), resultTimedEffects.getDuration());

        // partly valid source timed effects
        source = new Resource(ResourceType.LIGHT).setTimedEffects((TimedEffects) new TimedEffects()
                .setStatusValues(List.of("SUNRISE")).setEffect(EffectType.SUNRISE).setStatusValues(List.of()));
        target = new Resource(ResourceType.LIGHT);
        Setters.setResource(target, source);
        resultEffect = target.getTimedEffects();
        assertNotNull(resultEffect);
        assertEquals(EffectType.SUNRISE, resultEffect.getEffect());
        assertEquals(0, resultEffect.getStatusValues().size());
        assertFalse(resultEffect.allows(EffectType.SPARKLE));
        assertFalse(resultEffect.allows(EffectType.NO_EFFECT));
        resultTimedEffects = assertInstanceOf(TimedEffects.class, resultEffect);
        assertNull(resultTimedEffects.getDuration());

        target.setTimedEffectsDuration(Duration.ofSeconds(22));
        assertEquals(Duration.ofSeconds(22), ((TimedEffects) resultEffect).getDuration());

        // source timed effect with duration
        source = new Resource(ResourceType.LIGHT)
                .setTimedEffects((TimedEffects) new TimedEffects().setDuration(Duration.ofMillis(44))
                        .setStatusValues(List.of("SUNRISE")).setEffect(EffectType.SUNRISE).setStatusValues(List.of()));
        target = new Resource(ResourceType.LIGHT);
        Setters.setResource(target, source);
        resultEffect = target.getTimedEffects();
        assertNotNull(resultEffect);
        resultTimedEffects = assertInstanceOf(TimedEffects.class, resultEffect);
        assertEquals(Duration.ofMillis(44), resultTimedEffects.getDuration());
    }

    @Test
    void testBehaviorInstance() {
        String json = load(ResourceType.BEHAVIOR_INSTANCE.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(2, list.size());
    }

    @Test
    void testGroupedMotion() {
        String json = load(ResourceType.GROUPED_MOTION.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.GROUPED_MOTION, item.getType());
        Boolean enabled = item.getEnabled();
        assertNotNull(enabled);
        assertTrue(enabled);
        assertEquals(OnOffType.ON, item.getMotionState());
        assertEquals(new DateTimeType("2024-12-13T11:01:25.156Z"), item.getMotionLastUpdatedState());
    }

    @Test
    void testConvenienceAreaMotion() {
        String json = load(ResourceType.CONVENIENCE_AREA_MOTION.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.CONVENIENCE_AREA_MOTION, item.getType());
        Motion motion = item.getMotion();
        assertNotNull(motion);
        assertFalse(motion.isMotion());
        assertEquals(new DateTimeType("2025-10-20T20:58:23.718Z"), item.getMotionLastUpdatedState());
        assertEquals(OnOffType.OFF, item.getMotionValidState());
        assertEquals(OnOffType.ON, item.getEnabledState());
    }

    @Test
    void testSecurityAreaMotion() {
        String json = load(ResourceType.SECURITY_AREA_MOTION.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.SECURITY_AREA_MOTION, item.getType());
        Motion motion = item.getMotion();
        assertNotNull(motion);
        assertFalse(motion.isMotion());
        assertEquals(new DateTimeType("2025-10-20T16:47:14.733Z"), item.getMotionLastUpdatedState());
        assertEquals(OnOffType.OFF, item.getMotionValidState());
        assertEquals(OnOffType.ON, item.getEnabledState());
    }

    @Test
    void testMotionAreaConfiguration() {
        String json = load(ResourceType.MOTION_AREA_CONFIGURATION.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.MOTION_AREA_CONFIGURATION, item.getType());
        List<ResourceReference> serviceReferences = item.getServiceReferences();
        assertEquals(2, serviceReferences.size());
        ResourceReference resourceReference = serviceReferences.stream()
                .filter(sr -> sr.getType() == ResourceType.CONVENIENCE_AREA_MOTION).findFirst().orElse(null);
        assertNotNull(resourceReference);
        resourceReference = serviceReferences.stream().filter(sr -> sr.getType() == ResourceType.SECURITY_AREA_MOTION)
                .findFirst().orElse(null);
        assertNotNull(resourceReference);
    }

    @Test
    void testSpeaker() {
        String json = load(ResourceType.SPEAKER.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.SPEAKER, item.getType());
        State state = item.getSoundMuteState();
        assertEquals(OnOffType.OFF, state);
        state = item.getSoundState(ChimeType.ALARM);
        assertEquals(new StringType("NO_SOUND"), state);
        state = item.getSoundState(ChimeType.ALERT);
        assertEquals(new StringType("NO_SOUND"), state);
        state = item.getSoundState(ChimeType.CHIME);
        assertEquals(new StringType("NO_SOUND"), state);
        Sound sound = item.getSound(ChimeType.CHIME);
        assertNotNull(sound);
        assertEquals(SoundValue.NO_SOUND, sound.getSoundValue());
        List<SoundValue> soundValues = sound.getSoundValues();
        assertNotNull(soundValues);
        assertEquals(12, soundValues.size());
    }

    @Test
    void testServiceGroup() {
        String json = load(ResourceType.SERVICE_GROUP.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.SERVICE_GROUP, item.getType());
        assertEquals("Sensor group", item.getName());
        List<ResourceReference> services = item.getServiceReferences();
        assertNotNull(services);
        assertEquals(2, services.size());
        List<ResourceReference> children = item.getChildren();
        assertNotNull(children);
        assertEquals(4, children.size());
    }

    @Test
    void testDeviceSoftwareUpdate() {
        String json = load(ResourceType.DEVICE_SOFTWARE_UPDATE.name().toLowerCase());
        Resources resources = GSON.fromJson(json, Resources.class);
        assertNotNull(resources);
        List<Resource> list = resources.getResources();
        assertNotNull(list);
        assertEquals(1, list.size());
        Resource item = list.get(0);
        assertEquals(ResourceType.DEVICE_SOFTWARE_UPDATE, item.getType());
        UpdateStatusV2 status = item.getUpdateStatus();
        assertNotNull(status);
        assertEquals(UpdateStatusV2.NO_UPDATE, status);
    }
}
