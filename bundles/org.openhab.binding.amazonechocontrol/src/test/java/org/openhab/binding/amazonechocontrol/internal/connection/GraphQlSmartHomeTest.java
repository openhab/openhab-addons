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
package org.openhab.binding.amazonechocontrol.internal.connection;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.anEmptyMap;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.amazonechocontrol.internal.dto.response.SmartHomeTO;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeCapability;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeDevice;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeGroups;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * The {@link GraphQlSmartHomeTest} contains tests for the translation between Amazon's GraphQL smart home API and the
 * Phoenix state format
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class GraphQlSmartHomeTest {
    private static final String LAMP = "amzn1.alexa.endpoint.lamp";
    private static final String DOOR = "amzn1.alexa.endpoint.door";
    private static final Gson GSON = new Gson();

    @Test
    public void testADeviceIsReadableWithOneInterfaceGraphQlKnows() {
        assertThat(GraphQlSmartHome.canReadStateOf(device("Alexa.LockController", "Alexa.EndpointHealth")), is(true));
        assertThat(GraphQlSmartHome.canReadStateOf(device("Alexa.LockController", null)), is(false));
    }

    @Test
    public void testAGroupIsNotReadableThroughGraphQl() {
        assertThat(GraphQlSmartHome.canReadStateOf(new JsonSmartHomeGroups.SmartHomeGroup()), is(false));
    }

    @Test
    public void testLampPropertiesBecomeThePhoenixStatesTheHandlersRead() {
        Map<String, JsonArray> states = GraphQlSmartHome.phoenixStatesByEndpointId(response("""
                {"id":"%s","features":[
                  {"name":"power","properties":[{"__typename":"Power","powerStateValue":"ON",
                    "timeOfSample":"2026-11-28T14:14:44.000Z"}]},
                  {"name":"brightness","properties":[{"__typename":"Brightness","brightnessStateValue":50}]},
                  {"name":"colorTemperature","properties":[{"__typename":"ColorTemperature",
                    "colorTemperatureInKelvinStateValue":2203}]},
                  {"name":"color","properties":[{"__typename":"Color",
                    "colorStateValue":{"hue":34.18,"saturation":0.72,"brightness":1.0}}]}]}
                """.formatted(LAMP)));

        assertThat(states.keySet(), contains(LAMP));
        assertThat(phoenixStates(states.get(LAMP)),
                contains(state("Alexa.PowerController", "powerState", "\"ON\"", "2026-11-28T14:14:44.000Z"),
                        state("Alexa.BrightnessController", "brightness", "50", null),
                        state("Alexa.ColorTemperatureController", "colorTemperatureInKelvin", "2203", null),
                        state("Alexa.ColorController", "color",
                                "{\"hue\":34.18,\"saturation\":0.72,\"brightness\":1.0}", null)));
    }

    @Test
    public void testReachabilityBecomesAConnectivityObjectLikePhoenixSendsIt() {
        Map<String, JsonArray> states = GraphQlSmartHome.phoenixStatesByEndpointId(response("""
                {"id":"%s","features":[{"name":"connectivity","properties":[{"__typename":"Reachability",
                  "reachabilityStatusValue":"UNREACHABLE"}]}]}
                """.formatted(LAMP)));

        assertThat(phoenixStates(states.get(LAMP)),
                contains(state("Alexa.EndpointHealth", "connectivity", "{\"value\":\"UNREACHABLE\"}", null)));
    }

    @Test
    public void testSensorAndPercentagePropertiesBecomePhoenixStates() {
        Map<String, JsonArray> states = GraphQlSmartHome.phoenixStatesByEndpointId(response("""
                {"id":"%s","features":[
                  {"name":"contactSensor","properties":[{"__typename":"DetectionState",
                    "detectionStateValue":"DETECTED"}]},
                  {"name":"motionSensor","properties":[{"__typename":"DetectionState",
                    "detectionStateValue":"NOT_DETECTED"}]},
                  {"name":"temperatureSensor","properties":[{"__typename":"TemperatureSensor",
                    "value":{"value":20.9,"scale":"CELSIUS"}}]},
                  {"name":"percentage","properties":[{"__typename":"Percentage","percentageValue":60}]}]}
                """.formatted(DOOR)));

        assertThat(phoenixStates(states.get(DOOR)),
                contains(state("Alexa.ContactSensor", "detectionState", "\"DETECTED\"", null),
                        state("Alexa.MotionSensor", "detectionState", "\"NOT_DETECTED\"", null),
                        state("Alexa.TemperatureSensor", "temperature", "{\"value\":20.9,\"scale\":\"CELSIUS\"}", null),
                        state("Alexa.PercentageController", "percentage", "60", null)));
    }

    @Test
    public void testPropertiesWithoutAValueOrWithAnUnknownTypeAreLeftOut() {
        Map<String, JsonArray> states = GraphQlSmartHome.phoenixStatesByEndpointId(response("""
                {"id":"%s","features":[
                  {"name":"power","properties":[{"__typename":"Power","powerStateValue":null,
                    "error":{"type":"NOT_FOUND","message":"NOT_FOUND"}}]},
                  {"name":"mode","properties":[{"__typename":"Mode"}]},
                  {"name":"endpointHealth","properties":[{"__typename":"UnknownFeatureProperty"}]}]},
                {"id":"%s","features":[{"name":"power","properties":[{"__typename":"Power","powerStateValue":"OFF"}]}]}
                """.formatted(LAMP, DOOR)));

        assertThat(states.keySet(), contains(DOOR));
    }

    @Test
    public void testOnlyAnAnswerWithAnEndpointListCountsAsAnAnswer() {
        assertThat(GraphQlSmartHome.hasEndpoints(response("")), is(true));
        assertThat(GraphQlSmartHome.hasEndpoints(json("{\"errors\":[],\"data\":null}")), is(false));
        assertThat(GraphQlSmartHome.hasEndpoints(null), is(false));
    }

    @Test
    public void testAnAnswerWithoutEndpointsHasNoStates() {
        assertThat(GraphQlSmartHome.phoenixStatesByEndpointId(json("{\"data\":null}")), is(anEmptyMap()));
        assertThat(GraphQlSmartHome.phoenixStatesByEndpointId(null), is(anEmptyMap()));
    }

    @Test
    public void testAFractionalBrightnessIsSentAsAPercentageLikePhoenixReadsIt() {
        assertThat(payloadOf(GraphQlSmartHome.controlRequest(LAMP, "setBrightness", Map.of("brightness", 0.5f))),
                is("{\"brightness\":50}"));
        assertThat(payloadOf(GraphQlSmartHome.controlRequest(LAMP, "setBrightness", Map.of("brightness", 93))),
                is("{\"brightness\":93}"));
    }

    @Test
    public void testPowerAndColorTemperatureCommandsNameTheirFeature() {
        JsonObject turnOn = featureRequestOf(GraphQlSmartHome.controlRequest(LAMP, "turnOn", Map.of()));
        JsonObject kelvin = featureRequestOf(
                GraphQlSmartHome.controlRequest(LAMP, "setColorTemperature", Map.of("colorTemperatureInKelvin", 2700)));

        assertThat(turnOn.toString(),
                is("{\"endpointId\":\"" + LAMP + "\",\"featureName\":\"power\",\"featureOperationName\":\"turnOn\"}"));
        assertThat(kelvin.get("featureName").getAsString(), is("colorTemperature"));
        assertThat(kelvin.get("payload").toString(), is("{\"colorTemperatureInKelvin\":2700}"));
    }

    @Test
    public void testCommandsWithoutAGraphQlCounterpartAreLeftToPhoenix() {
        assertThat(GraphQlSmartHome.controlRequest(LAMP, "setColorTemperature",
                Map.of("colorTemperatureName", "warm_white")), is(nullValue()));
        assertThat(GraphQlSmartHome.controlRequest(LAMP, "setColor", Map.of("colorName", "red")), is(nullValue()));
        assertThat(GraphQlSmartHome.controlRequest(LAMP, "lockAction", Map.of("targetLockState.value", "LOCKED")),
                is(nullValue()));
    }

    @Test
    public void testOnlyAnAnswerWithASuccessCodeForEveryFeatureIsAcknowledged() {
        assertThat(GraphQlSmartHome.isAcknowledged(mutationAnswer("[{\"code\":\"SUCCESS\"}]", "[]")), is(true));
        assertThat(GraphQlSmartHome
                .isAcknowledged(mutationAnswer("[{\"code\":\"SUCCESS\"},{\"code\":\"FAILURE\"}]", "[]")), is(false));
        assertThat(GraphQlSmartHome.isAcknowledged(mutationAnswer("[]", "[]")), is(false));
        assertThat(
                GraphQlSmartHome.isAcknowledged(
                        mutationAnswer("[{\"code\":\"SUCCESS\"}]", "[{\"code\":\"ENDPOINT_UNREACHABLE\"}]")),
                is(false));
        assertThat(GraphQlSmartHome.isAcknowledged(null), is(false));
    }

    @Test
    public void testTheDeviceListMapsEachEntityToItsEndpoint() {
        SmartHomeTO deviceList = Objects.requireNonNull(GSON.fromJson("""
                {"data":{"endpoints":{"items":[
                  {"id":"%s","legacyAppliance":{"applianceId":"SKILL_lamp","entityId":"lamp"}},
                  {"id":"amzn1.alexa.endpoint.echo"}]}}}
                """.formatted(LAMP), SmartHomeTO.class));

        assertThat(deviceList.getEndpointIdsByEntityId(), is(Map.of("lamp", LAMP)));
    }

    private static JsonObject response(String endpoints) {
        return json("{\"data\":{\"listEndpoints\":{\"endpoints\":[" + endpoints + "]}}}");
    }

    private static JsonObject json(String json) {
        return Objects.requireNonNull(GSON.fromJson(json, JsonObject.class));
    }

    private static List<String> phoenixStates(@Nullable JsonArray states) {
        return states == null ? List.of() : states.asList().stream().map(JsonElement::getAsString).toList();
    }

    private static String state(String namespace, String name, String value, @Nullable String timeOfSample) {
        return "{\"namespace\":\"" + namespace + "\",\"name\":\"" + name + "\",\"value\":" + value
                + (timeOfSample == null ? "" : ",\"timeOfSample\":\"" + timeOfSample + "\"") + "}";
    }

    private static JsonObject featureRequestOf(@Nullable JsonObject controlRequest) {
        return Objects.requireNonNull(controlRequest).getAsJsonObject("variables")
                .getAsJsonObject("setEndpointFeaturesInput").getAsJsonArray("featureControlRequests").get(0)
                .getAsJsonObject();
    }

    private static String payloadOf(@Nullable JsonObject controlRequest) {
        return featureRequestOf(controlRequest).get("payload").toString();
    }

    private static JsonObject mutationAnswer(String featureControlResponses, String errors) {
        return json("{\"data\":{\"setEndpointFeatures\":{\"featureControlResponses\":" + featureControlResponses
                + ",\"errors\":" + errors + "}}}");
    }

    private static JsonSmartHomeDevice device(@Nullable String... interfaceNames) {
        JsonSmartHomeDevice device = new JsonSmartHomeDevice();
        device.capabilities = Arrays.stream(interfaceNames).map(interfaceName -> {
            JsonSmartHomeCapability capability = new JsonSmartHomeCapability();
            capability.interfaceName = interfaceName;
            return capability;
        }).toList();
        return device;
    }
}
