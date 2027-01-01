/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeDevice;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.SmartHomeBaseDevice;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * The {@link GraphQlSmartHome} builds the requests for Amazon's GraphQL smart home API and translates its answers into
 * the format of {@code /api/phoenix/state}, which the interface handlers parse
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
final class GraphQlSmartHome {
    static final String PATH = "/nexus/v1/graphql";
    static final int ENDPOINTS_PER_REQUEST = 20;
    static final int DEVICE_QUERIES_PER_REQUEST = 50;

    private static final String FEATURES_QUERY = "query getEndpointFeatures($endpointIds: [String]!) {"
            + " listEndpoints(listEndpointsInput: {latencyTolerance: LOW, endpointIds: $endpointIds,"
            + " includeHouseholdDevices: true}) { endpoints { id features { name properties { __typename"
            + " ... on Power { powerStateValue timeOfSample }"
            + " ... on Brightness { brightnessStateValue timeOfSample }"
            + " ... on ColorTemperature { colorTemperatureInKelvinStateValue timeOfSample }"
            + " ... on Color { colorStateValue { hue saturation brightness } timeOfSample }"
            + " ... on Percentage { percentageValue timeOfSample }"
            + " ... on TemperatureSensor { value { value scale } timeOfSample }"
            + " ... on DetectionState { detectionStateValue timeOfSample }"
            + " ... on Reachability { reachabilityStatusValue timeOfSample } } } } } }";

    private static final String DEVICE_QUERY_MUTATION = "mutation queryDevicesOnce($endpointIds: [EndpointId!]!) {"
            + " requestEndpointQualityOfService(qualityOfServiceInput: {endpoints: $endpointIds,"
            + " configuration: {typeOfExperience: ONE_TIME_POLL}}) { errors { message } } }";

    private static final String CONTROL_MUTATION = "mutation setEndpointFeatures("
            + "$setEndpointFeaturesInput: SetEndpointFeaturesInput!) {"
            + " setEndpointFeatures(setEndpointFeaturesInput: $setEndpointFeaturesInput) {"
            + " featureControlResponses { code } errors { code message } } }";

    private static final String SUCCESS = "SUCCESS";

    private record PhoenixProperty(String namespace, String name, String valueField,
            UnaryOperator<JsonElement> toPhoenixValue) {
        PhoenixProperty(String namespace, String name, String valueField) {
            this(namespace, name, valueField, UnaryOperator.identity());
        }
    }

    private static final Map<String, PhoenixProperty> PROPERTY_BY_TYPE = Map.of( //
            "Power", new PhoenixProperty("Alexa.PowerController", "powerState", "powerStateValue"), //
            "Brightness", new PhoenixProperty("Alexa.BrightnessController", "brightness", "brightnessStateValue"), //
            "ColorTemperature",
            new PhoenixProperty("Alexa.ColorTemperatureController", "colorTemperatureInKelvin",
                    "colorTemperatureInKelvinStateValue"), //
            "Color", new PhoenixProperty("Alexa.ColorController", "color", "colorStateValue"), //
            "Percentage", new PhoenixProperty("Alexa.PercentageController", "percentage", "percentageValue"), //
            "TemperatureSensor", new PhoenixProperty("Alexa.TemperatureSensor", "temperature", "value"), //
            "Reachability", new PhoenixProperty("Alexa.EndpointHealth", "connectivity", "reachabilityStatusValue",
                    GraphQlSmartHome::inValueObject));

    private static final Map<String, PhoenixProperty> DETECTION_BY_FEATURE = Map.of( //
            "contactSensor", new PhoenixProperty("Alexa.ContactSensor", "detectionState", "detectionStateValue"), //
            "motionSensor", new PhoenixProperty("Alexa.MotionSensor", "detectionState", "detectionStateValue"));

    private static final Set<String> READABLE_INTERFACES = Stream
            .concat(PROPERTY_BY_TYPE.values().stream(), DETECTION_BY_FEATURE.values().stream())
            .map(PhoenixProperty::namespace).collect(Collectors.toUnmodifiableSet());

    private GraphQlSmartHome() {
    }

    static boolean canReadStateOf(SmartHomeBaseDevice device) {
        return device instanceof JsonSmartHomeDevice smartHomeDevice && smartHomeDevice.getCapabilities().stream()
                .anyMatch(capability -> capability.interfaceName instanceof String interfaceName
                        && READABLE_INTERFACES.contains(interfaceName));
    }

    static JsonObject featuresRequest(List<String> endpointIds) {
        return operation("getEndpointFeatures", FEATURES_QUERY, endpointIdsVariable(endpointIds));
    }

    static JsonObject deviceQueryRequest(List<String> endpointIds) {
        return operation("queryDevicesOnce", DEVICE_QUERY_MUTATION, endpointIdsVariable(endpointIds));
    }

    private static JsonObject endpointIdsVariable(List<String> endpointIds) {
        JsonArray ids = new JsonArray();
        endpointIds.forEach(ids::add);
        JsonObject variables = new JsonObject();
        variables.add("endpointIds", ids);
        return variables;
    }

    static boolean hasEndpoints(@Nullable JsonObject response) {
        return elementAt(response, "data", "listEndpoints", "endpoints") instanceof JsonArray;
    }

    static Map<String, JsonArray> phoenixStatesByEndpointId(@Nullable JsonObject response) {
        Map<String, JsonArray> statesByEndpointId = new HashMap<>();
        for (JsonElement endpoint : arrayAt(response, "data", "listEndpoints", "endpoints")) {
            if (!(endpoint instanceof JsonObject endpointObject)
                    || !(endpointObject.get("id") instanceof JsonPrimitive endpointId)) {
                continue;
            }
            JsonArray states = new JsonArray();
            for (JsonElement feature : arrayAt(endpointObject, "features")) {
                for (JsonElement property : arrayAt(feature, "properties")) {
                    JsonObject state = phoenixState(feature, property);
                    if (state != null) {
                        states.add(state.toString());
                    }
                }
            }
            if (!states.isEmpty()) {
                statesByEndpointId.put(endpointId.getAsString(), states);
            }
        }
        return statesByEndpointId;
    }

    static @Nullable JsonObject controlRequest(String endpointId, String action, Map<String, Object> values) {
        @Nullable
        JsonObject featureRequest = switch (action) {
            case "turnOn", "turnOff" -> featureRequest(endpointId, "power", action);
            case "setBrightness" -> values.get("brightness") instanceof Number brightness
                    ? withPayload(featureRequest(endpointId, "brightness", action), "brightness", percent(brightness))
                    : null;
            case "setColorTemperature" ->
                values.get("colorTemperatureInKelvin") instanceof Number kelvin
                        ? withPayload(featureRequest(endpointId, "colorTemperature", action),
                                "colorTemperatureInKelvin", kelvin.intValue())
                        : null;
            default -> null;
        };
        if (featureRequest == null) {
            return null;
        }
        JsonArray featureControlRequests = new JsonArray();
        featureControlRequests.add(featureRequest);
        JsonObject input = new JsonObject();
        input.add("featureControlRequests", featureControlRequests);
        JsonObject variables = new JsonObject();
        variables.add("setEndpointFeaturesInput", input);
        return operation("setEndpointFeatures", CONTROL_MUTATION, variables);
    }

    static boolean isAcknowledged(@Nullable JsonObject response) {
        if (response == null || !arrayAt(response, "errors").isEmpty()
                || !arrayAt(response, "data", "setEndpointFeatures", "errors").isEmpty()) {
            return false;
        }
        JsonArray responses = arrayAt(response, "data", "setEndpointFeatures", "featureControlResponses");
        if (responses.isEmpty()) {
            return false;
        }
        for (JsonElement featureResponse : responses) {
            if (!(featureResponse instanceof JsonObject featureResponseObject)
                    || !(featureResponseObject.get("code") instanceof JsonPrimitive code)
                    || !SUCCESS.equals(code.getAsString())) {
                return false;
            }
        }
        return true;
    }

    static boolean isDeviceQueryAccepted(JsonObject response) {
        return arrayAt(response, "errors").isEmpty()
                && arrayAt(response, "data", "requestEndpointQualityOfService", "errors").isEmpty();
    }

    private static @Nullable JsonObject phoenixState(JsonElement feature, JsonElement property) {
        if (!(feature instanceof JsonObject featureObject) || !(property instanceof JsonObject propertyObject)
                || !(propertyObject.get("__typename") instanceof JsonPrimitive type)) {
            return null;
        }
        PhoenixProperty phoenixProperty = "DetectionState".equals(type.getAsString())
                && featureObject.get("name") instanceof JsonPrimitive featureName
                        ? DETECTION_BY_FEATURE.get(featureName.getAsString())
                        : PROPERTY_BY_TYPE.get(type.getAsString());
        if (phoenixProperty == null) {
            return null;
        }
        JsonElement value = propertyObject.get(phoenixProperty.valueField());
        if (value == null || value.isJsonNull()) {
            return null;
        }
        JsonObject state = new JsonObject();
        state.addProperty("namespace", phoenixProperty.namespace());
        state.addProperty("name", phoenixProperty.name());
        state.add("value", phoenixProperty.toPhoenixValue().apply(value));
        if (propertyObject.get("timeOfSample") instanceof JsonPrimitive timeOfSample) {
            state.add("timeOfSample", timeOfSample);
        }
        return state;
    }

    private static JsonElement inValueObject(JsonElement value) {
        JsonObject valueObject = new JsonObject();
        valueObject.add("value", value);
        return valueObject;
    }

    private static int percent(Number brightness) {
        return brightness instanceof Float || brightness instanceof Double ? Math.round(brightness.floatValue() * 100)
                : brightness.intValue();
    }

    private static JsonObject featureRequest(String endpointId, String featureName, String operationName) {
        JsonObject request = new JsonObject();
        request.addProperty("endpointId", endpointId);
        request.addProperty("featureName", featureName);
        request.addProperty("featureOperationName", operationName);
        return request;
    }

    private static JsonObject withPayload(JsonObject featureRequest, String name, int value) {
        JsonObject payload = new JsonObject();
        payload.addProperty(name, value);
        featureRequest.add("payload", payload);
        return featureRequest;
    }

    private static JsonObject operation(String operationName, String query, JsonObject variables) {
        JsonObject request = new JsonObject();
        request.addProperty("operationName", operationName);
        request.addProperty("query", query);
        request.add("variables", variables);
        return request;
    }

    private static JsonArray arrayAt(@Nullable JsonElement element, String... path) {
        return elementAt(element, path) instanceof JsonArray array ? array : new JsonArray();
    }

    private static @Nullable JsonElement elementAt(@Nullable JsonElement element, String... path) {
        JsonElement current = element;
        for (String name : path) {
            current = current instanceof JsonObject object ? object.get(name) : null;
        }
        return current;
    }
}
