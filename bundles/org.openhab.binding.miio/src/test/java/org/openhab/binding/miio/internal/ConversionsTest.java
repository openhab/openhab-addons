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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.miio.internal.basic.Conversions;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * Test case for {@link ConversionsTest}
 *
 * @author Marcel Verpaalen - Initial contribution
 *
 */
@NonNullByDefault
public class ConversionsTest {

    @Test
    public void getDidElementTest() {
        Map<String, Object> deviceVariables = new HashMap<>();
        String transformation = "getDidElement";
        JsonElement validInput = new JsonPrimitive(
                "{\"361185596\":\"{\\\"C812105B04000400\\\":\\\"-92\\\",\\\"blt.3.17q3si5345k00\\\":\\\"-54\\\",\\\"blt.4.10heul64og400\\\":\\\"-73\\\"}\"}");

        // test no did in deviceVariables
        JsonElement value = validInput;
        JsonElement transformedResponse = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(transformedResponse);
        assertEquals(value, transformedResponse);

        // test valid input & response
        deviceVariables.put("deviceId", "361185596");
        value = validInput;
        transformedResponse = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(transformedResponse);
        assertEquals(new JsonPrimitive(
                "{\"C812105B04000400\":\"-92\",\"blt.3.17q3si5345k00\":\"-54\",\"blt.4.10heul64og400\":\"-73\"}"),
                transformedResponse);

        // test non json
        value = new JsonPrimitive("some non json value");
        transformedResponse = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(transformedResponse);
        assertEquals(value, transformedResponse);

        // test different did in deviceVariables
        deviceVariables.put("deviceId", "ABC185596");
        value = validInput;
        transformedResponse = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(transformedResponse);
        assertEquals(value, transformedResponse);

        // test empty input
        value = new JsonPrimitive("");
        transformedResponse = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(transformedResponse);
        assertEquals(value, transformedResponse);
    }

    @Test
    public void decodeUnicodeTest() {
        Map<String, Object> deviceVariables = Collections.emptyMap();
        assertEquals(new JsonPrimitive("demo"),
                Conversions.execute("decodeUnicode", new JsonPrimitive("u0064u0065u006du006f"), deviceVariables));
        assertEquals(new JsonPrimitive("薯条 1"),
                Conversions.execute("decodeUnicode", new JsonPrimitive("u85afu6761u0020U0031"), deviceVariables));
        assertEquals(new JsonPrimitive("$1 \\x"),
                Conversions.execute("decodeUnicode", new JsonPrimitive("u0024u0031 \\x"), deviceVariables));
        assertEquals(new JsonPrimitive(""),
                Conversions.execute("decodeUnicode", new JsonPrimitive(""), deviceVariables));
        assertEquals(new JsonPrimitive(12),
                Conversions.execute("decodeUnicode", new JsonPrimitive(12), deviceVariables));
    }

    @Test
    @SuppressWarnings("PMD.SetDefaultLocale")
    public void transformationNameIgnoresDefaultLocale() {
        Locale defaultLocale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr"));
            assertEquals(new JsonPrimitive("demo"), Conversions.execute("decodeUnicode",
                    new JsonPrimitive("u0064u0065u006du006f"), Collections.emptyMap()));
            assertEquals(new JsonPrimitive("Fries"), Conversions.execute("getJsonElement-recipeName",
                    JsonParser.parseString("{\"recipeName\":\"Fries\"}"), Collections.emptyMap()));
        } finally {
            Locale.setDefault(defaultLocale);
        }
    }

    @Test
    public void getJsonElementTest() {
        Map<String, Object> deviceVariables = Collections.emptyMap();

        // test invalid missing element
        String transformation = "getJsonElement";
        JsonElement value = new JsonPrimitive("");
        JsonElement resp = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(resp);
        assertEquals(value, resp);

        // test invalid missing element
        value = new JsonPrimitive("{\"test\": \"testresponse\"}");
        resp = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(resp);
        assertEquals(value, resp);

        transformation = "getJsonElement-test";

        // test non json
        value = new JsonPrimitive("some non json value");
        resp = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(resp);
        assertEquals(value, resp);

        // test non json empty string
        value = new JsonPrimitive("");
        resp = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(resp);
        assertEquals(value, resp);

        // test input as jsonString
        value = new JsonPrimitive("{\"test\": \"testresponse\"}");
        resp = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(resp);
        assertEquals(new JsonPrimitive("testresponse"), resp);

        // test input as jsonObject
        value = JsonParser.parseString("{\"test\": \"testresponse\"}");
        resp = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(resp);
        assertEquals(new JsonPrimitive("testresponse"), resp);

        // test input as jsonString for a number
        value = new JsonPrimitive("{\"test\": 3}");
        resp = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(resp);
        assertEquals(new JsonPrimitive(3), resp);

        // test input as jsonString for an array
        value = new JsonPrimitive("{\"test\": []}");
        resp = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(resp);
        assertEquals(new JsonArray(), resp);

        // test input as jsonString for a boolean
        value = new JsonPrimitive("{\"test\": false}");
        resp = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(resp);
        assertEquals(new JsonPrimitive(false), resp);

        // test input as jsonObject for a number
        value = JsonParser.parseString("{\"test\": 3}");
        resp = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(resp);
        assertEquals(new JsonPrimitive(3), resp);

        // test input as jsonString for non-existing element
        value = new JsonPrimitive("{\"nottest\": \"testresponse\"}");
        resp = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(resp);
        assertEquals(value, resp);

        // test input as jsonString for non-existing element
        value = JsonParser.parseString("{\"nottest\": \"testresponse\"}");
        resp = Conversions.execute(transformation, value, deviceVariables);
        assertNotNull(resp);
        assertEquals(value, resp);
    }

    private static final String RECIPES = "{\"recipes\":[{\"recipeID\":1,\"recipeName\":\"Fries\",\"tips\":\"long text\","
            + "\"cookCommand\":{\"time\":11,\"temperature\":180}},{\"recipeID\":2,\"recipeName\":\"Pizza\",\"tips\":\"more\","
            + "\"cookCommand\":{\"time\":15,\"temperature\":200}},{\"recipeName\":\"No id\"}],\"hasMore\":false}";

    private JsonElement getJsonElement(String path, JsonElement value) {
        return Conversions.execute("getJsonElement-" + path, value, Collections.emptyMap());
    }

    @Test
    public void getJsonElementPathTest() {
        // the response of a custom refresh command arrives as a string containing json
        JsonElement asString = new JsonPrimitive(RECIPES);
        JsonElement asObject = JsonParser.parseString(RECIPES);
        for (JsonElement value : new JsonElement[] { asString, asObject }) {
            assertEquals(JsonParser.parseString("false"), getJsonElement("hasMore", value));
            assertEquals(JsonParser.parseString("[1,2]"), getJsonElement("recipes[*].recipeID", value));
            assertEquals(JsonParser.parseString("[11,15]"), getJsonElement("recipes[*].cookCommand.time", value));
            assertEquals(JsonParser.parseString("[\"Fries\",\"Pizza\",\"No id\"]"),
                    getJsonElement("recipes[*].recipeName", value));
            assertEquals(JsonParser.parseString("\"Pizza\""), getJsonElement("recipes[1].recipeName", value));
            assertEquals(JsonParser.parseString("{\"time\":11,\"temperature\":180}"),
                    getJsonElement("recipes[0].cookCommand", value));
            assertEquals(JsonParser.parseString(
                    "[{\"recipeID\":1,\"recipeName\":\"Fries\"},{\"recipeID\":2,\"recipeName\":\"Pizza\"},{\"recipeName\":\"No id\"}]"),
                    getJsonElement("recipes[*].{recipeID,recipeName}", value));
            // projection directly on the array
            assertEquals(JsonParser.parseString("[{\"recipeID\":1},{\"recipeID\":2}]"),
                    getJsonElement("recipes.{recipeID}", value));
            assertEquals(JsonParser.parseString("{\"time\":11}"),
                    getJsonElement("recipes[0].cookCommand.{time,notThere}", value));
        }
    }

    @Test
    public void getJsonElementPathOnArrayTest() {
        JsonElement value = JsonParser.parseString("[{\"id\":1,\"name\":\"a\"},{\"id\":2,\"name\":\"b\"}]");
        assertEquals(JsonParser.parseString("[\"a\",\"b\"]"), getJsonElement("[*].name", value));
        assertEquals(JsonParser.parseString("2"), getJsonElement("[1].id", value));
    }

    @Test
    public void getJsonElementBlankMembersIgnoredTest() {
        JsonElement value = JsonParser.parseString(RECIPES);
        assertEquals(JsonParser.parseString("{\"time\":11}"), getJsonElement("recipes[0].cookCommand.{time,}", value));
        assertEquals(JsonParser.parseString("{\"time\":11}"),
                getJsonElement("recipes[0].cookCommand.{time,,notThere}", value));
        assertEquals(JsonParser.parseString("{\"time\":11,\"temperature\":180}"),
                getJsonElement("recipes[0].cookCommand.{time, ,temperature}", value));
    }

    @Test
    public void getJsonElementExactMemberHasPrecedenceTest() {
        // existing behavior: a member name is used as is, even if it looks like a path
        JsonElement value = JsonParser.parseString("{\"blt.3.17q3si5345k00\":\"-54\",\"blt\":{\"3\":1}}");
        assertEquals(new JsonPrimitive("-54"), getJsonElement("blt.3.17q3si5345k00", value));
    }

    @Test
    public void getJsonElementDatabaseUsagesUnchangedTest() {
        // getJsonElement-current_program etc. (lumi.gateway): custom refresh response passed as string or object
        String fm = "{\"current_program\":527782008,\"current_progress\":1,\"current_volume\":20,\"current_status\":\"pause\"}";
        for (JsonElement value : new JsonElement[] { new JsonPrimitive(fm), JsonParser.parseString(fm) }) {
            assertEquals(new JsonPrimitive(527782008), getJsonElement("current_program", value));
            assertEquals(new JsonPrimitive("pause"), getJsonElement("current_status", value));
            assertEquals(value, getJsonElement("gateway_status", value));
        }
        // a member name on an array response returns the input, as before
        JsonElement array = JsonParser.parseString("[{\"gateway_status\":\"enable\"}]");
        assertEquals(array, getJsonElement("gateway_status", array));
        JsonElement text = new JsonPrimitive("ok");
        assertEquals(text, getJsonElement("gateway_status", text));

        // getDidElement (chuangmi.plug.212a01): result is keyed by the device id
        Map<String, Object> deviceVariables = new HashMap<>();
        deviceVariables.put("deviceId", "123456789");
        JsonElement bleDevices = new JsonPrimitive("{\"123456789\":[{\"did\":\"blt.3.abc\",\"name\":\"Sensor\"}]}");
        assertEquals(JsonParser.parseString("[{\"did\":\"blt.3.abc\",\"name\":\"Sensor\"}]"),
                Conversions.execute("getDidElement", bleDevices, deviceVariables));
        deviceVariables.put("deviceId", "987654321");
        assertEquals(bleDevices, Conversions.execute("getDidElement", bleDevices, deviceVariables));
    }

    @Test
    public void getJsonElementPathNotFoundTest() {
        JsonElement asString = new JsonPrimitive(RECIPES);
        JsonElement asObject = JsonParser.parseString(RECIPES);
        for (JsonElement value : new JsonElement[] { asString, asObject }) {
            // the array exists, but no element has the member
            assertEquals(JsonParser.parseString("[]"), getJsonElement("recipes[*].nothing", value));
            assertEquals(value, getJsonElement("nothing[*].recipeID", value));
            assertEquals(value, getJsonElement("recipes[5].recipeID", value));
            assertEquals(value, getJsonElement("hasMore[*]", value));
            assertEquals(value, getJsonElement("recipes.{recipeID}.x", value));
            assertEquals(value, getJsonElement("recipes[x]", value));
            assertEquals(value, getJsonElement("recipes[99999999999]", value));
            assertEquals(value, getJsonElement("recipes[*", value));
            // empty segments are invalid
            assertEquals(value, getJsonElement("recipes..recipeID", value));
            assertEquals(value, getJsonElement("hasMore.", value));
            assertEquals(value, getJsonElement(".hasMore", value));
            assertEquals(value, getJsonElement(".", value));
            // no members listed
            assertEquals(value, getJsonElement("recipes[0].{}", value));
            assertEquals(value, getJsonElement("recipes[0].{ , }", value));
        }
        JsonElement notJson = new JsonPrimitive("some non json value");
        assertEquals(notJson, getJsonElement("recipes[*].recipeID", notJson));
    }

    // as returned by the Mi Home cloud: the cooking data is a Json string within the recipe
    private static final String CLOUD_RECIPES = "{\"recipes\":[{\"recipeID\":1,\"recipeName\":\"Fries\",\"recipeCommand\":"
            + "\"{\\\"cookCommand\\\":{\\\"time\\\":11,\\\"temperature\\\":180,\\\"preHeat\\\":1},\\\"tips\\\":\\\"long text\\\"}\"},"
            + "{\"recipeID\":2,\"recipeName\":\"Pizza\",\"recipeCommand\":"
            + "\"{\\\"cookCommand\\\":{\\\"time\\\":15,\\\"temperature\\\":200,\\\"preHeat\\\":1},\\\"tips\\\":\\\"more\\\"}\"},"
            + "{\"recipeID\":3,\"recipeName\":\"Broken\",\"recipeCommand\":\"{not json\"}],\"hasMore\":false}";

    @Test
    public void getJsonElementPathThroughJsonStringTest() {
        JsonElement asString = new JsonPrimitive(CLOUD_RECIPES);
        JsonElement asObject = JsonParser.parseString(CLOUD_RECIPES);
        for (JsonElement value : new JsonElement[] { asString, asObject }) {
            assertEquals(JsonParser.parseString("[11,15]"),
                    getJsonElement("recipes[*].recipeCommand.cookCommand.time", value));
            assertEquals(JsonParser.parseString("{\"time\":15,\"temperature\":200,\"preHeat\":1}"),
                    getJsonElement("recipes[1].recipeCommand.cookCommand", value));
            assertEquals(JsonParser.parseString("180"),
                    getJsonElement("recipes[0].recipeCommand.cookCommand.temperature", value));
            // a string at the end of the path is not parsed
            assertEquals(JsonParser.parseString("\"{not json\""), getJsonElement("recipes[2].recipeCommand", value));
            // a string that is not Json can not be followed
            assertEquals(value, getJsonElement("recipes[2].recipeCommand.cookCommand", value));
            assertEquals(value, getJsonElement("recipes[0].recipeName.x", value));
        }
    }

    @Test
    public void getJsonElementIndexedPathThroughJsonStringTest() {
        // the array itself is a Json string within the response
        String response = "{\"recipes\":\"[{\\\"id\\\":1,\\\"name\\\":\\\"Fries\\\"},{\\\"id\\\":2,\\\"name\\\":\\\"Pizza\\\"}]\","
                + "\"text\":\"[not json\"}";
        for (JsonElement value : new JsonElement[] { new JsonPrimitive(response), JsonParser.parseString(response) }) {
            assertEquals(JsonParser.parseString("[1,2]"), getJsonElement("recipes[*].id", value));
            assertEquals(JsonParser.parseString("\"Pizza\""), getJsonElement("recipes[1].name", value));
            assertEquals(JsonParser.parseString("[{\"id\":1},{\"id\":2}]"), getJsonElement("recipes[*].{id}", value));
            assertEquals(value, getJsonElement("recipes[2].id", value));
            // a string that is not a Json array can not be indexed
            assertEquals(value, getJsonElement("text[0]", value));
        }
    }

    @Test
    public void getJsonElementMembersWithPathTest() {
        JsonElement asString = new JsonPrimitive(CLOUD_RECIPES);
        JsonElement asObject = JsonParser.parseString(CLOUD_RECIPES);
        for (JsonElement value : new JsonElement[] { asString, asObject }) {
            // members of a path are named after the last segment; unresolved members are left out
            assertEquals(JsonParser.parseString(
                    "[{\"recipeID\":1,\"recipeName\":\"Fries\",\"time\":11,\"temperature\":180,\"preHeat\":1},"
                            + "{\"recipeID\":2,\"recipeName\":\"Pizza\",\"time\":15,\"temperature\":200,\"preHeat\":1},"
                            + "{\"recipeID\":3,\"recipeName\":\"Broken\"}]"),
                    getJsonElement(
                            "recipes[*].{recipeID,recipeName,recipeCommand.cookCommand.time,recipeCommand.cookCommand.temperature,recipeCommand.cookCommand.preHeat}",
                            value));
            // projection on the Json string itself
            assertEquals(
                    JsonParser.parseString("[{\"cookCommand\":{\"time\":11,\"temperature\":180,\"preHeat\":1}},"
                            + "{\"cookCommand\":{\"time\":15,\"temperature\":200,\"preHeat\":1}}]"),
                    getJsonElement("recipes[*].recipeCommand.{cookCommand}", value));
        }
        // nested projections in a member are not supported
        JsonElement value = JsonParser.parseString(CLOUD_RECIPES);
        assertEquals(JsonParser.parseString("[{\"recipeID\":1},{\"recipeID\":2},{\"recipeID\":3}]"),
                getJsonElement("recipes[*].{recipeID,recipeCommand.{cookCommand}}", value));
    }

    @Test
    public void unsupportedValueIsReturnedUnchangedTest() {
        Map<String, Object> deviceVariables = Collections.emptyMap();
        for (String transformation : List.of("/10", "/100", "SecondsToHours", "TankLevel", "YeelightSceneId")) {
            for (JsonElement value : List.of(new JsonPrimitive("abc"), JsonNull.INSTANCE, new JsonObject())) {
                assertEquals(value, Conversions.execute(transformation, value, deviceVariables),
                        transformation + " with " + value);
            }
        }
        JsonElement noJson = new JsonPrimitive("{broken");
        assertEquals(noJson, Conversions.execute("DeviceDataTab", noJson, deviceVariables));
    }

    private static String addBright(String transformation, JsonElement value, Map<String, Object> deviceVariables) {
        return Conversions.execute(transformation, value, deviceVariables).getAsString();
    }

    @Test
    public void addBrightToHsvUsesDefaultPropertiesTest() {
        Map<String, Object> deviceVariables = Map.of("bright", new JsonPrimitive(50), "power", new JsonPrimitive("off"),
                "brightness", new JsonPrimitive(20), "on", new JsonPrimitive(true));
        JsonElement blue = new JsonPrimitive(255);

        assertEquals("240.000,100,50", addBright("addBrightToHSV", blue, deviceVariables));
        assertEquals("240.000,100,0", addBright("addBrightToHSVPower", blue, deviceVariables));
        assertEquals("240.000,100,50", addBright("addBrightToHSV", new JsonPrimitive("255"), deviceVariables));
    }

    @Test
    public void addBrightToHsvUsesNamedPropertiesTest() {
        Map<String, Object> deviceVariables = Map.of("bright", new JsonPrimitive(50), "power", new JsonPrimitive("off"),
                "init-brightness", new JsonPrimitive(20), "on1", new JsonPrimitive(true));
        JsonElement blue = new JsonPrimitive(255);

        assertEquals("240.000,100,20", addBright("addBrightToHSV-init-brightness", blue, deviceVariables));
        assertEquals("240.000,100,20", addBright("addBrightToHSVPower-init-brightness,on1", blue, deviceVariables));
        assertEquals("240.000,100,20", addBright("ADDBRIGHTTOHSVPOWER-init-brightness, on1", blue, deviceVariables));
        // an omitted name keeps its default
        assertEquals("240.000,100,0", addBright("addBrightToHSVPower-init-brightness", blue, deviceVariables));
        assertEquals("240.000,100,50", addBright("addBrightToHSVPower-,on1", blue, deviceVariables));
    }

    @Test
    public void addBrightToHsvPowerValuesTest() {
        JsonElement blue = new JsonPrimitive(255);
        for (JsonElement off : List.of(new JsonPrimitive(false), new JsonPrimitive("off"), new JsonPrimitive("OFF"),
                new JsonPrimitive("false"))) {
            assertEquals("240.000,100,0", addBright("addBrightToHSVPower-brightness,on", blue, Map.of("on", off)),
                    off.toString());
        }
        for (JsonElement on : List.of(new JsonPrimitive(true), new JsonPrimitive("on"))) {
            assertEquals("240.000,100,100", addBright("addBrightToHSVPower-brightness,on", blue, Map.of("on", on)),
                    on.toString());
        }
    }

    @Test
    public void addBrightToHsvMissingVariablesTest() {
        JsonElement blue = new JsonPrimitive(255);

        assertEquals("240.000,100,100", addBright("addBrightToHSV", blue, Map.of()));
        assertEquals("240.000,100,100", addBright("addBrightToHSVPower-brightness,on", blue, Map.of()));
    }

    @Test
    public void addBrightToHsvLimitsBrightnessTest() {
        JsonElement blue = new JsonPrimitive(255);

        assertEquals("240.000,100,100", addBright("addBrightToHSV", blue, Map.of("bright", new JsonPrimitive(2700))));
        assertEquals("240.000,100,0", addBright("addBrightToHSV", blue, Map.of("bright", new JsonPrimitive(-1))));
    }

    @Test
    public void addBrightToHsvUnsupportedValueTest() {
        JsonElement blue = new JsonPrimitive(255);
        JsonElement noColor = new JsonPrimitive("abc");

        assertEquals(noColor, Conversions.execute("addBrightToHSV", noColor, Map.of()));
        assertEquals(blue, Conversions.execute("addBrightToHSV", blue, Map.of("bright", new JsonPrimitive("abc"))));
        assertEquals(blue, Conversions.execute("addBrightToHSV", blue, Map.of("bright", new JsonObject())));
    }

    @Test
    public void hueToHsbTest() {
        Map<String, Object> deviceVariables = Map.of("bright", new JsonPrimitive(50), "power", new JsonPrimitive("on"));

        assertEquals("240,100,50", hueToHsb("hueToHSB", new JsonPrimitive(240), deviceVariables));
        assertEquals("240,100,50", hueToHsb("HUETOHSB", new JsonPrimitive("240"), deviceVariables));
        assertEquals("0,100,50", hueToHsb("hueToHSB", new JsonPrimitive(0), deviceVariables));
        assertEquals("359,100,50", hueToHsb("hueToHSB", new JsonPrimitive(359), deviceVariables));
    }

    @Test
    public void hueToHsbUsesNamedPropertiesTest() {
        Map<String, Object> deviceVariables = Map.of("bright", new JsonPrimitive(50), "power", new JsonPrimitive("off"),
                "brightness", new JsonPrimitive(20), "on", new JsonPrimitive(true));
        JsonElement hue = new JsonPrimitive(240);

        assertEquals("240,100,20", hueToHsb("hueToHSB-brightness,on", hue, deviceVariables));
        assertEquals("240,100,0", hueToHsb("hueToHSB-brightness", hue, deviceVariables));
        assertEquals(List.of("bright", "power"), Conversions.getSourceProperties("hueToHSB"));
        assertEquals(List.of("brightness", "on"), Conversions.getSourceProperties("hueToHSB-brightness,on"));
    }

    @Test
    public void hueToHsbLightOffTest() {
        JsonElement hue = new JsonPrimitive(240);
        for (JsonElement off : List.of(new JsonPrimitive("off"), new JsonPrimitive(false))) {
            assertEquals("240,100,0", hueToHsb("hueToHSB", hue, Map.of("bright", new JsonPrimitive(50), "power", off)));
        }
    }

    @Test
    public void hueToHsbMissingVariablesTest() {
        JsonElement hue = new JsonPrimitive(240);

        assertEquals("240,100,100", hueToHsb("hueToHSB", hue, Map.of()));
        assertEquals("240,100,30", hueToHsb("hueToHSB", hue, Map.of("bright", new JsonPrimitive(30))));
        assertEquals("240,100,0", hueToHsb("hueToHSB", hue, Map.of("power", new JsonPrimitive("off"))));
        assertEquals("240,100,100", hueToHsb("hueToHSB", hue, Map.of("bright", new JsonPrimitive(2700))));
    }

    @Test
    public void hueToHsbUnsupportedValueTest() {
        for (JsonElement hue : List.of(new JsonPrimitive(360), new JsonPrimitive(-1), new JsonPrimitive(1000),
                new JsonPrimitive("abc"), new JsonPrimitive(""), new JsonPrimitive(true), JsonNull.INSTANCE,
                new JsonObject())) {
            assertEquals(JsonNull.INSTANCE, Conversions.execute("hueToHSB", hue, Map.of()), hue.toString());
        }
        JsonElement hue = new JsonPrimitive(240);
        for (JsonElement bright : List.of(new JsonPrimitive("abc"), JsonNull.INSTANCE, new JsonObject())) {
            assertEquals(JsonNull.INSTANCE, Conversions.execute("hueToHSB", hue, Map.of("bright", bright)),
                    bright.toString());
        }
    }

    private static String hueToHsb(String transformation, JsonElement value, Map<String, Object> deviceVariables) {
        return Conversions.execute(transformation, value, deviceVariables).getAsString();
    }
}
