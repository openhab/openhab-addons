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
package org.openhab.binding.homekit.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.homekit.internal.HomekitBindingConstants.*;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.homekit.internal.camera.go2rtc.Go2RtcCameraServlet;
import org.openhab.binding.homekit.internal.discovery.HomekitEndpoint;
import org.openhab.binding.homekit.internal.discovery.HomekitMdnsDiscoveryParticipant;
import org.openhab.binding.homekit.internal.dto.Accessory;
import org.openhab.binding.homekit.internal.dto.Characteristic;
import org.openhab.binding.homekit.internal.dto.Service;
import org.openhab.binding.homekit.internal.persistence.HomekitKeyStore;
import org.openhab.binding.homekit.internal.persistence.HomekitTypeProvider;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.io.net.mac.MacResolver;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.DefaultSystemChannelTypeProvider;
import org.openhab.core.thing.ManagedThingProvider;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.type.ChannelGroupTypeRegistry;
import org.openhab.core.thing.type.ChannelTypeRegistry;
import org.openhab.core.util.LightModel;
import org.osgi.framework.Bundle;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/**
 * Tests that accessories with several services of the same type get per-service light models and stop/move links.
 *
 * @author Andrew Fiddian-Green - Initial contribution
 */
@NonNullByDefault
class HomekitAccessoryHandlerMultiServiceTest {
    private static final String LIGHT_BULB = "00000043-0000-1000-8000-0026BB765291";
    private static final String WINDOW_COVERING = "0000008C-0000-1000-8000-0026BB765291";
    private static final String ON = "00000025-0000-1000-8000-0026BB765291";
    private static final String BRIGHTNESS = "00000008-0000-1000-8000-0026BB765291";
    private static final String HUE = "00000013-0000-1000-8000-0026BB765291";
    private static final String SATURATION = "0000002F-0000-1000-8000-0026BB765291";
    private static final String POSITION_CURRENT = "0000006D-0000-1000-8000-0026BB765291";
    private static final String POSITION_HOLD = "0000006F-0000-1000-8000-0026BB765291";

    private static final ThingUID THING_UID = new ThingUID(THING_TYPE_ACCESSORY, "multi");

    /** Two colored light services (iid 10 and 20) and one non-colored light service (iid 30). */
    private static final String TWO_LIGHTS_JSON = """
            {"aid":1,"services":[
              {"type":"%1$s","iid":10,"characteristics":[
                {"type":"%2$s","iid":11,"value":true},
                {"type":"%3$s","iid":12,"value":120},
                {"type":"%4$s","iid":13,"value":50},
                {"type":"%5$s","iid":14,"value":80}
              ]},
              {"type":"%1$s","iid":20,"characteristics":[
                {"type":"%2$s","iid":21,"value":false},
                {"type":"%3$s","iid":22,"value":200},
                {"type":"%4$s","iid":23,"value":30}
              ]},
              {"type":"%1$s","iid":30,"characteristics":[
                {"type":"%2$s","iid":31,"value":true},
                {"type":"%5$s","iid":32,"value":10}
              ]}
            ]}
            """.formatted(LIGHT_BULB, ON, HUE, SATURATION, BRIGHTNESS);

    /** Two window-covering services (iid 10 and 20), each with its own position hold and current position. */
    private static final String TWO_POSITION_SERVICES_JSON = """
            {"aid":1,"services":[
              {"type":"%1$s","iid":10,"characteristics":[
                {"type":"%2$s","iid":11,"value":0},
                {"type":"%3$s","iid":12,"value":30}
              ]},
              {"type":"%1$s","iid":20,"characteristics":[
                {"type":"%2$s","iid":21,"value":0},
                {"type":"%3$s","iid":22,"value":80}
              ]}
            ]}
            """.formatted(WINDOW_COVERING, POSITION_HOLD, POSITION_CURRENT);

    private static final String SINGLE_LIGHT_JSON = """
            {"aid":1,"services":[
              {"type":"%s","iid":10,"characteristics":[
                {"type":"%s","iid":11,"value":true},
                {"type":"%s","iid":12,"value":120}
              ]}
            ]}
            """.formatted(LIGHT_BULB, ON, HUE);

    /** Only the second colored light service (iid 20) of {@link #TWO_LIGHTS_JSON}, i.e. the first one was removed. */
    private static final String SECOND_LIGHT_ONLY_JSON = """
            {"aid":1,"services":[
              {"type":"%1$s","iid":20,"characteristics":[
                {"type":"%2$s","iid":21,"value":false},
                {"type":"%3$s","iid":22,"value":200},
                {"type":"%4$s","iid":23,"value":30}
              ]}
            ]}
            """.formatted(LIGHT_BULB, ON, HUE, BRIGHTNESS);

    /**
     * Two colored light services where the HUE characteristic of the second service (iid 24) is first in channel map
     * iteration order, so the legacy combined HSB channel was linked to the second service, not the lowest iid.
     */
    private static final String LEGACY_HUE_ON_SECOND_LIGHT_JSON = """
            {"aid":1,"services":[
              {"type":"%1$s","iid":10,"characteristics":[
                {"type":"%2$s","iid":11,"value":true},
                {"type":"%3$s","iid":12,"value":120},
                {"type":"%4$s","iid":13,"value":50},
                {"type":"%5$s","iid":14,"value":80}
              ]},
              {"type":"%1$s","iid":20,"characteristics":[
                {"type":"%2$s","iid":21,"value":false},
                {"type":"%3$s","iid":24,"value":200},
                {"type":"%4$s","iid":23,"value":30},
                {"type":"%5$s","iid":22,"value":60}
              ]}
            ]}
            """.formatted(LIGHT_BULB, ON, HUE, SATURATION, BRIGHTNESS);

    private static class TestHandler extends HomekitAccessoryHandler {
        final List<String> writes = new ArrayList<>();

        TestHandler(Thing thing, Go2RtcCameraServlet servlet) {
            this(thing, servlet, mock(ChannelTypeRegistry.class));
        }

        TestHandler(Thing thing, Go2RtcCameraServlet servlet, ChannelTypeRegistry channelTypeRegistry) {
            super(thing, mock(HomekitTypeProvider.class), channelTypeRegistry, mock(ChannelGroupTypeRegistry.class),
                    mock(HomekitKeyStore.class), mock(TranslationProvider.class), mock(Bundle.class),
                    mock(ManagedThingProvider.class), mock(HomekitMdnsDiscoveryParticipant.class),
                    mock(MacResolver.class), servlet);
        }

        @Override
        protected void scheduleConnectionAttempt() {
        }

        @Override
        protected String writeCharacteristics(String json) {
            writes.add(json);
            return "";
        }
    }

    private TestHandler newHandler() {
        return newHandler(mock(Thing.class));
    }

    private TestHandler newHandler(Thing thing) {
        Configuration config = new Configuration();
        config.put(CONFIG_UNIQUE_ID, "AA:BB:CC:DD:EE");
        when(thing.getConfiguration()).thenReturn(config);
        when(thing.getUID()).thenReturn(THING_UID);
        TestHandler handler = new TestHandler(thing, mock(Go2RtcCameraServlet.class));
        handler.setCallback(mock(ThingHandlerCallback.class));
        return handler;
    }

    /** Returns a thing with the given thing properties, which may record the owner of the legacy HSB channel ID. */
    private static Thing thingWithProperties(Map<String, String> properties) {
        Thing thing = mock(Thing.class);
        when(thing.getProperties()).thenReturn(properties);
        return thing;
    }

    private static List<String> hsbChannelIds(HomekitAccessoryHandler handler) throws Exception {
        List<String> ids = new ArrayList<>();
        for (Object instance : lightModelInstances(handler)) {
            ids.add(((ChannelUID) accessor(instance, "hsbChannelUID")).getId());
        }
        return ids;
    }

    private static Accessory parseAccessory(String json) {
        Accessory accessory = new Gson().fromJson(json, Accessory.class);
        assertNotNull(accessory);
        return accessory;
    }

    private static Channel channel(long iid) {
        return ChannelBuilder.create(new ChannelUID(THING_UID, "ch-" + iid), CoreItemFactory.NUMBER)
                .withProperties(Map.of(PROPERTY_IID, String.valueOf(iid))).build();
    }

    private static Map<String, Channel> channels(long... iids) {
        Map<String, Channel> channels = new LinkedHashMap<>();
        for (long iid : iids) {
            channels.put("ch-" + iid, channel(iid));
        }
        return channels;
    }

    private static @Nullable Object invokePrivate(HomekitAccessoryHandler handler, String name, Class<?>[] types,
            Object... args) throws Exception {
        Method method = HomekitAccessoryHandler.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method.invoke(handler, args);
    }

    private static Object field(HomekitAccessoryHandler handler, String name) throws Exception {
        Field field;
        try {
            field = HomekitAccessoryHandler.class.getDeclaredField(name);
        } catch (NoSuchFieldException e) {
            field = HomekitBaseAccessoryHandler.class.getDeclaredField(name);
        }
        field.setAccessible(true);
        return Objects.requireNonNull(field.get(handler));
    }

    /** Invokes a private method by name, for methods whose parameter types are private records. */
    private static @Nullable Object invokeByName(HomekitAccessoryHandler handler, String name, Object... args)
            throws Exception {
        for (Method method : HomekitAccessoryHandler.class.getDeclaredMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == args.length) {
                method.setAccessible(true);
                return method.invoke(handler, args);
            }
        }
        throw new NoSuchMethodException(name);
    }

    /** Invokes a no-argument accessor of a private record, e.g. {@code hsbChannelUID()}. */
    private static Object accessor(Object record, String name) throws Exception {
        Method method = record.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return Objects.requireNonNull(method.invoke(record));
    }

    private static Map<Long, LightModel> lightModelsByService(HomekitAccessoryHandler handler, Accessory accessory)
            throws Exception {
        @SuppressWarnings("unchecked")
        Map<Long, LightModel> models = (Map<Long, LightModel>) Objects.requireNonNull(
                invokePrivate(handler, "lightModelInitialize", new Class<?>[] { Accessory.class }, accessory));
        return models;
    }

    private static void finalizeLights(HomekitAccessoryHandler handler, Accessory accessory,
            Map<String, Channel> channels) throws Exception {
        Map<Long, LightModel> models = lightModelsByService(handler, accessory);
        invokePrivate(handler, "lightModelFinalize",
                new Class<?>[] { Accessory.class, Map.class, String.class, Map.class }, accessory, models,
                legacyOwnerRecord(handler, accessory, models, channels), channels);
    }

    private static @Nullable String legacyOwnerRecord(HomekitAccessoryHandler handler, Accessory accessory,
            Map<Long, LightModel> models, Map<String, Channel> channels) throws Exception {
        return (String) invokePrivate(handler, "legacyHsbOwnerRecord",
                new Class<?>[] { Accessory.class, Map.class, Map.class }, accessory, models, channels);
    }

    /** Returns characteristic channels keyed by channel ID, inserted in accessory order as createChannels() does. */
    private static Map<String, Channel> characteristicChannels(Accessory accessory) {
        Map<String, Channel> channels = new HashMap<>();
        for (Service service : accessory.services) {
            for (Characteristic cxx : service.characteristics) {
                channels.put(cxx.getCharacteristicType().getOpenhabType() + "-" + cxx.iid, channel(cxx.iid));
            }
        }
        return channels;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object value) {
        return (List<Object>) value;
    }

    private static List<Object> lightModelInstances(HomekitAccessoryHandler handler) throws Exception {
        return asList(field(handler, "lightModelInstances"));
    }

    @Test
    void eachColoredLightServiceGetsItsOwnModel() throws Exception {
        TestHandler handler = newHandler();
        try {
            Map<Long, LightModel> models = lightModelsByService(handler, parseAccessory(TWO_LIGHTS_JSON));
            assertEquals(List.of(10L, 20L), List.copyOf(models.keySet()));
        } finally {
            handler.dispose();
        }
    }

    @Test
    void eachLightInstanceLinksOnlyItsOwnServiceChannels() throws Exception {
        TestHandler handler = newHandler();
        try {
            Map<String, Channel> channels = channels(11, 12, 13, 14, 21, 22, 23, 31, 32);
            finalizeLights(handler, parseAccessory(TWO_LIGHTS_JSON), channels);

            List<Object> instances = lightModelInstances(handler);
            assertEquals(2, instances.size());
            assertEquals("hsb-combined-channel", ((ChannelUID) accessor(instances.get(0), "hsbChannelUID")).getId());
            assertEquals("hsb-combined-channel-20", ((ChannelUID) accessor(instances.get(1), "hsbChannelUID")).getId());
            assertTrue(channels.containsKey("hsb-combined-channel-20"));

            List<Long> secondIids = asList(accessor(instances.get(1), "links")).stream().map(link -> {
                try {
                    return (Long) accessor(link, "cxxIid");
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).toList();
            assertEquals(List.of(21L, 22L, 23L), secondIids);
        } finally {
            handler.dispose();
        }
    }

    @Test
    void hsbChannelsOfSeveralLightsAreLabelledWithTheirServiceName() throws Exception {
        ChannelTypeRegistry channelTypeRegistry = mock(ChannelTypeRegistry.class);
        when(channelTypeRegistry.getChannelType(DefaultSystemChannelTypeProvider.SYSTEM_CHANNEL_TYPE_UID_COLOR))
                .thenReturn(DefaultSystemChannelTypeProvider.SYSTEM_COLOR);
        Thing thing = mock(Thing.class);
        Configuration config = new Configuration();
        config.put(CONFIG_UNIQUE_ID, "AA:BB:CC:DD:EE");
        when(thing.getConfiguration()).thenReturn(config);
        when(thing.getUID()).thenReturn(THING_UID);
        TestHandler handler = new TestHandler(thing, mock(Go2RtcCameraServlet.class), channelTypeRegistry);
        handler.setCallback(mock(ThingHandlerCallback.class));
        try {
            Accessory accessory = parseAccessory(TWO_LIGHTS_JSON);
            accessory.services.get(0).name = "Ceiling";
            accessory.services.get(1).name = "Desk";
            Map<String, Channel> channels = channels(11, 12, 13, 14, 21, 22, 23, 31, 32);
            finalizeLights(handler, accessory, channels);

            String color = DefaultSystemChannelTypeProvider.SYSTEM_COLOR.getLabel();
            assertEquals("Ceiling " + color, channels.get("hsb-combined-channel").getLabel());
            assertEquals("Desk " + color, channels.get("hsb-combined-channel-20").getLabel());
        } finally {
            handler.dispose();
        }
    }

    @Test
    void hsbChannelsOfLightsWithoutServiceNameKeepTheDefaultLabel() throws Exception {
        TestHandler handler = newHandler();
        when(((ChannelTypeRegistry) field(handler, "channelTypeRegistry"))
                .getChannelType(DefaultSystemChannelTypeProvider.SYSTEM_CHANNEL_TYPE_UID_COLOR))
                .thenReturn(DefaultSystemChannelTypeProvider.SYSTEM_COLOR);
        try {
            Map<String, Channel> channels = channels(11, 12, 13, 14, 21, 22, 23, 31, 32);
            finalizeLights(handler, parseAccessory(TWO_LIGHTS_JSON), channels);

            assertNull(channels.get("hsb-combined-channel").getLabel());
            assertNull(channels.get("hsb-combined-channel-20").getLabel());
        } finally {
            handler.dispose();
        }
    }

    @Test
    void hsbChannelOfAnUnnamedCustomLightServiceKeepsTheDefaultLabel() throws Exception {
        TestHandler handler = newHandler();
        when(((ChannelTypeRegistry) field(handler, "channelTypeRegistry"))
                .getChannelType(DefaultSystemChannelTypeProvider.SYSTEM_CHANNEL_TYPE_UID_COLOR))
                .thenReturn(DefaultSystemChannelTypeProvider.SYSTEM_COLOR);
        try {
            Accessory accessory = parseAccessory(TWO_LIGHTS_JSON);
            accessory.services.get(1).type = "E863F007-079E-48FF-8F27-9C2605A29F52"; // a vendor specific service
            Map<String, Channel> channels = channels(11, 12, 13, 14, 21, 22, 23, 31, 32);
            finalizeLights(handler, accessory, channels);

            assertNull(channels.get("hsb-combined-channel-20").getLabel());
        } finally {
            handler.dispose();
        }
    }

    @Test
    void cameraSessionUsesTheAddressOfTheCurrentConnection() throws Exception {
        TestHandler handler = newHandler();
        try {
            Class<?> endpointType = Class.forName(HomekitAccessoryHandler.class.getName() + "$Go2RtcEndpoint");
            Constructor<?> constructor = endpointType.getDeclaredConstructor(int.class, String.class, String.class);
            constructor.setAccessible(true);
            Object started = constructor.newInstance(1984, "stream", "192.168.1.2:51827");
            Method sessionAddress = HomekitAccessoryHandler.class.getDeclaredMethod("cameraSessionAddress",
                    endpointType);
            sessionAddress.setAccessible(true);

            assertEquals("192.168.1.2:51827", sessionAddress.invoke(handler, started),
                    "without a connection, the address go2rtc was started with");

            Field transportEndpoint = HomekitBaseAccessoryHandler.class.getDeclaredField("transportEndpoint");
            transportEndpoint.setAccessible(true);
            transportEndpoint.set(handler, new HomekitEndpoint("192.168.1.3:40000", "camera.local:40000"));

            assertEquals("192.168.1.3:40000", sessionAddress.invoke(handler, started),
                    "the camera moved after go2rtc was started");
        } finally {
            handler.dispose();
        }
    }

    @Test
    void singleLightKeepsOriginalHsbChannelId() throws Exception {
        TestHandler handler = newHandler();
        try {
            finalizeLights(handler, parseAccessory(SINGLE_LIGHT_JSON), channels(11, 12));

            List<Object> instances = lightModelInstances(handler);
            assertEquals(1, instances.size());
            assertEquals("hsb-combined-channel", ((ChannelUID) accessor(instances.get(0), "hsbChannelUID")).getId());
        } finally {
            handler.dispose();
        }
    }

    @Test
    void refreshUpdatesOnlyTheOwningLightModel() throws Exception {
        TestHandler handler = newHandler();
        try {
            finalizeLights(handler, parseAccessory(TWO_LIGHTS_JSON), channels(11, 12, 13, 14, 21, 22, 23));
            Characteristic hue = new Gson().fromJson("{\"iid\":22,\"value\":300}", Characteristic.class);
            assertNotNull(hue);

            Object changed = Objects.requireNonNull(
                    invokePrivate(handler, "lightModelRefresh", new Class<?>[] { Characteristic.class }, hue),
                    "lightModelRefresh did not update a light model");
            assertEquals("hsb-combined-channel-20", ((ChannelUID) accessor(changed, "hsbChannelUID")).getId());

            List<Object> instances = lightModelInstances(handler);
            LightModel first = (LightModel) accessor(instances.get(0), "lightModel");
            LightModel second = (LightModel) accessor(instances.get(1), "lightModel");
            assertEquals(300.0, second.getHue(), 0.0001);
            assertNotEquals(300.0, first.getHue(), 0.0001);
        } finally {
            handler.dispose();
        }
    }

    @Test
    void firstRebuildKeepsLegacyHsbChannelWithTheLightItControlled() throws Exception {
        TestHandler handler = newHandler(thingWithProperties(Map.of()));
        try {
            Accessory accessory = parseAccessory(LEGACY_HUE_ON_SECOND_LIGHT_JSON);
            Map<String, Channel> channels = characteristicChannels(accessory);

            assertEquals("20",
                    legacyOwnerRecord(handler, accessory, lightModelsByService(handler, accessory), channels));
            finalizeLights(handler, accessory, channels);

            assertEquals(List.of("hsb-combined-channel-10", "hsb-combined-channel"), hsbChannelIds(handler));
        } finally {
            handler.dispose();
        }
    }

    @Test
    void legacyHsbChannelStaysWithItsOwnerWhenServiceOrderChanges() throws Exception {
        TestHandler handler = newHandler(thingWithProperties(Map.of(PROPERTY_LEGACY_HSB_OWNER, "20")));
        try {
            finalizeLights(handler, parseAccessory(TWO_LIGHTS_JSON), channels(11, 12, 13, 14, 21, 22, 23));

            assertEquals(List.of("hsb-combined-channel-10", "hsb-combined-channel"), hsbChannelIds(handler));
        } finally {
            handler.dispose();
        }
    }

    @Test
    void legacyHsbChannelIsNotTransferredWhenItsOwnerIsRemoved() throws Exception {
        Map<String, String> properties = Map.of(PROPERTY_LEGACY_HSB_OWNER, "10");
        TestHandler handler = newHandler(thingWithProperties(properties));
        try {
            finalizeLights(handler, parseAccessory(SECOND_LIGHT_ONLY_JSON), channels(21, 22, 23));

            assertEquals(List.of("hsb-combined-channel-20"), hsbChannelIds(handler));
        } finally {
            handler.dispose();
        }
    }

    @Test
    void linkedLightInstanceRegistersOnlyItsOwnCharacteristics() throws Exception {
        TestHandler handler = newHandler();
        try {
            Accessory accessory = parseAccessory(TWO_LIGHTS_JSON);
            for (Service service : accessory.services) {
                for (Characteristic cxx : service.characteristics) {
                    if (cxx.iid == 21L) {
                        cxx.perms = List.of("pr", "ev");
                    }
                }
            }
            finalizeLights(handler, accessory, channels(11, 12, 13, 14, 21, 22, 23));

            Object secondInstance = lightModelInstances(handler).get(1);
            invokeByName(handler, "addLightModelCharacteristics", secondInstance, 1L);

            Map<?, ?> polled = (Map<?, ?>) field(handler, "polledCharacteristics");
            Map<?, ?> evented = (Map<?, ?>) field(handler, "eventedCharacteristics");
            assertEquals(Set.of("1,21", "1,22", "1,23"), polled.keySet());
            assertEquals(Set.of("1,21"), evented.keySet());
            Characteristic entry = (Characteristic) polled.get("1,22");
            assertNotNull(entry);
            assertEquals(Long.valueOf(22L), entry.iid);
            assertEquals(Long.valueOf(1L), entry.aid);
        } finally {
            handler.dispose();
        }
    }

    @Test
    void stopLinksUseTheOwnServicePositionChannels() throws Exception {
        TestHandler handler = newHandler();
        try {
            Map<String, Channel> channels = channels(11, 12, 21, 22);
            invokePrivate(handler, "stopMoveFinalize", new Class<?>[] { Accessory.class, Map.class },
                    parseAccessory(TWO_POSITION_SERVICES_JSON), channels);

            Map<?, ?> links = (Map<?, ?>) field(handler, "stopMoveLinks");
            Channel holdOne = channels.get("ch-11");
            Channel currentOne = channels.get("ch-12");
            Channel holdTwo = channels.get("ch-21");
            Channel currentTwo = channels.get("ch-22");
            assertNotNull(holdOne);
            assertNotNull(currentOne);
            assertNotNull(holdTwo);
            assertNotNull(currentTwo);

            Object forSecond = links.get(holdTwo.getUID());
            assertNotNull(forSecond);
            assertSame(holdTwo, accessor(forSecond, "stopMoveChannel"));
            assertSame(currentTwo, accessor(forSecond, "positionCurrentChannel"));

            Object forFirst = links.get(currentOne.getUID());
            assertNotNull(forFirst);
            assertSame(holdOne, accessor(forFirst, "stopMoveChannel"));
            assertSame(currentOne, accessor(forFirst, "positionCurrentChannel"));
        } finally {
            handler.dispose();
        }
    }

    @Test
    void hsbCommandIsWrittenInOneRequest() throws Exception {
        TestHandler handler = newHandler();
        try {
            finalizeLights(handler, parseAccessory(TWO_LIGHTS_JSON), channels(11, 12, 13, 14, 21, 22, 23));
            Object instance = lightModelInstances(handler).get(0);

            invokeByName(handler, "lightModelHandleCommand", instance, new HSBType("240,50,80"));

            assertEquals(1, handler.writes.size());
            Service sent = new Gson().fromJson(handler.writes.get(0), Service.class);
            assertNotNull(sent);
            List<Characteristic> characteristics = Objects.requireNonNull(sent.characteristics);
            assertEquals(List.of(11L, 12L, 13L, 14L), characteristics.stream().map(c -> c.iid).sorted().toList());
            assertTrue(characteristics.stream().allMatch(c -> Long.valueOf(1L).equals(c.aid)));
            Characteristic hue = characteristics.stream().filter(c -> Long.valueOf(12L).equals(c.iid)).findFirst()
                    .orElseThrow();
            JsonElement hueValue = hue.value;
            assertNotNull(hueValue);
            JsonPrimitive huePrimitive = hueValue.getAsJsonPrimitive();
            assertNotNull(huePrimitive);
            assertTrue(huePrimitive.isNumber());
            assertEquals(240.0, hueValue.getAsDouble(), 0.0001);
        } finally {
            handler.dispose();
        }
    }
}
