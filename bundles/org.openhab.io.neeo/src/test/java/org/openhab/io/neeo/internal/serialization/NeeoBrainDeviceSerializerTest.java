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
package org.openhab.io.neeo.internal.serialization;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.io.neeo.internal.NeeoUtil;
import org.openhab.io.neeo.internal.models.ItemSubType;
import org.openhab.io.neeo.internal.models.NeeoCapabilityType;
import org.openhab.io.neeo.internal.models.NeeoDevice;
import org.openhab.io.neeo.internal.models.NeeoDeviceChannel;
import org.openhab.io.neeo.internal.models.NeeoDeviceChannelKind;
import org.openhab.io.neeo.internal.models.NeeoDeviceType;
import org.openhab.io.neeo.internal.models.NeeoThingUID;
import org.openhab.io.neeo.internal.servletservices.models.PathInfo;
import org.openhab.io.neeo.internal.util.StringUtils;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Tests the capability paths the {@link NeeoBrainDeviceSerializer} registers with the brain: the brain calls them
 * verbatim, so they must not contain an encoded '/' or '%' (Jetty rejects those) and must parse back to the same
 * channel.
 *
 * @author Mark Herwege - Initial contribution
 */
@NonNullByDefault
public class NeeoBrainDeviceSerializerTest {

    private static final ThingUID THING_UID = new ThingUID(new ThingTypeUID("lghorizon", "box"), "settopbox");
    private static final String BUTTON_VALUE = "http://host/cmd?a=b c%20+ü";

    private final Gson gson = createGson();

    private static Gson createGson() {
        final GsonBuilder builder = NeeoUtil.createGsonBuilder();
        builder.registerTypeAdapter(NeeoDevice.class, new NeeoBrainDeviceSerializer());
        return builder.create();
    }

    private static NeeoDeviceChannel channel(NeeoDeviceChannelKind kind, String itemName, NeeoCapabilityType type,
            String label, @Nullable String value) {
        return new NeeoDeviceChannel(kind, itemName, 1, type, ItemSubType.NONE, label, value, null);
    }

    private List<String> serializedPaths() {
        final NeeoDevice device = new NeeoDevice(new NeeoThingUID(THING_UID), 1, NeeoDeviceType.parse("MEDIAPLAYER"),
                "openHAB", "Set-top box",
                List.of(channel(NeeoDeviceChannelKind.ITEM, "Box_Power", NeeoCapabilityType.SWITCH, "Power", null),
                        channel(NeeoDeviceChannelKind.ITEM, "Box_Title", NeeoCapabilityType.TEXTLABEL, "Title", null),
                        channel(NeeoDeviceChannelKind.ITEM, "Box_KeyCode", NeeoCapabilityType.BUTTON, "Key",
                                BUTTON_VALUE),
                        channel(NeeoDeviceChannelKind.ITEM, "Box_Enter", NeeoCapabilityType.BUTTON, "Enter", "KEY_1"),
                        channel(NeeoDeviceChannelKind.ITEM, "Box_Info", NeeoCapabilityType.BUTTON, "Info", null),
                        channel(NeeoDeviceChannelKind.TRIGGER, "button-a", NeeoCapabilityType.BUTTON, "button-a", "")),
                null, null, null, null);

        final List<String> paths = new ArrayList<>();
        for (JsonElement cap : gson.toJsonTree(device).getAsJsonObject().getAsJsonArray("capabilities")) {
            paths.add(((JsonObject) cap).get("path").getAsString());
        }
        return paths;
    }

    /**
     * Simulates the brain calling path + "/default": Jetty decodes the path, the servlet decodes it again
     * (AbstractServlet) and splits it.
     */
    private static PathInfo requestPathInfo(String path) {
        final String containerDecoded = URI.create(path + "/default").getPath();
        final String pathInfo = NeeoUtil.decodeURIComponent(containerDecoded);
        return new PathInfo(StringUtils.split(pathInfo.substring(1), "/"));
    }

    private PathInfo find(List<String> paths, String itemName, String componentType, String componentSubType) {
        for (String path : paths) {
            final PathInfo info = requestPathInfo(path);
            if (info.getItemName().equals(itemName) && info.getComponentType().equals(componentType)
                    && info.getComponentSubType().equals(componentSubType)) {
                return info;
            }
        }
        return fail("No path for " + itemName + "/" + componentType + "/" + componentSubType + " in " + paths);
    }

    @Test
    public void pathsHaveNoAmbiguousEncoding() {
        final List<String> paths = serializedPaths();
        assertFalse(paths.isEmpty());
        for (String path : paths) {
            final String upper = path.toUpperCase(Locale.ROOT);
            assertFalse(upper.contains("%2F"), "encoded slash in " + path);
            assertFalse(upper.contains("%25"), "encoded percent in " + path);
            assertTrue(path.startsWith("/device/apt-lghorizon%3Abox%3Asettopbox/"), path);
        }
    }

    @Test
    public void sensorAndActorPathsParseBack() {
        final List<String> paths = serializedPaths();

        final PathInfo sensor = find(paths, "Box_Power", "switch", "sensor");
        assertEquals(new NeeoThingUID(THING_UID), sensor.getThingUid());
        assertEquals(ItemSubType.NONE, sensor.getSubType());
        assertEquals(1, sensor.getChannelNbr());
        assertNull(sensor.getActionValue());

        assertNotNull(find(paths, "Box_Power", "switch", "actor"));
        assertNotNull(find(paths, "Box_Title", "textlabel", "sensor"));
    }

    @Test
    public void buttonValuesRoundTrip() {
        final List<String> paths = serializedPaths();

        assertEquals(BUTTON_VALUE, find(paths, "Box_KeyCode", "button", "actor").getActionValue());
        assertEquals("KEY_1", find(paths, "Box_Enter", "button", "actor").getActionValue());
        assertEquals("on", find(paths, "Box_Info", "button", "actor").getActionValue());
        assertEquals("trigger", find(paths, "button-a", "button", "actor").getActionValue());
    }

    @Test
    public void simpleButtonValueIsKeptReadable() {
        assertTrue(serializedPaths().stream().anyMatch(p -> p.endsWith("/button/KEY_1")));
    }

    @Test
    public void encodePathValue() {
        assertEquals("KEY_1", NeeoUtil.encodePathValue("KEY_1"));
        for (String value : List.of(BUTTON_VALUE, "a/b", "100%", ".", "..", "b64-abc", "with space", "€")) {
            final String encoded = NeeoUtil.encodePathValue(value);
            assertTrue(encoded.matches("[A-Za-z0-9_~-]+"), value + " -> " + encoded);
            assertEquals(value, NeeoUtil.decodePathValue(encoded));
        }
        // not encoded by us: returned as is
        assertEquals("b64-!!", NeeoUtil.decodePathValue("b64-!!"));
        assertEquals("on", NeeoUtil.decodePathValue("on"));
    }
}
