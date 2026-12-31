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
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.anEmptyMap;
import static org.hamcrest.Matchers.arrayWithSize;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Answers.RETURNS_SELF;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.BufferingResponseListener;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.client.Result;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.io.Content;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.amazonechocontrol.internal.ConnectionException;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeDevice;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.SmartHomeBaseDevice;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * The {@link ConnectionSmartHomeStateTest} contains tests for the smart home state request and the answer to it
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
@Timeout(10)
public class ConnectionSmartHomeStateTest {
    private static final String APPLIANCE_ID = "applianceOfTheDevice";
    private static final String MERGED_ID = "mergedApplianceOfTheDevice";
    private static final URI STATE_URI = URI.create("https://alexa.amazon.com/api/phoenix/state");
    private static final String ENTITY_ID = "entityOfTheDevice";
    private static final String ENDPOINT_ID = "amzn1.alexa.endpoint.entityOfTheDevice";
    private static final String BLOCKED_PAGE = "<html><title>Website Temporarily Unavailable</title></html>";
    private static final String GRAPHQL_POWER_ON = "{\"data\":{\"listEndpoints\":{\"endpoints\":[{\"id\":\""
            + ENDPOINT_ID + "\",\"features\":[{\"name\":\"power\",\"properties\":[{\"__typename\":\"Power\","
            + "\"powerStateValue\":\"ON\"}]}]}]}}}";
    private static final String ACKNOWLEDGED = "{\"data\":{\"setEndpointFeatures\":{\"featureControlResponses\":"
            + "[{\"code\":\"SUCCESS\"}],\"errors\":[]}}}";

    @SuppressWarnings("null")
    private final HttpClient httpClient = mock(HttpClient.class);
    @SuppressWarnings("null")
    private final Request request = mock(Request.class, RETURNS_SELF);
    private @NonNullByDefault({}) Connection connection;
    private String responseBody = "{\"deviceStates\":[]}";
    private final Deque<Integer> nextStatuses = new ArrayDeque<>();
    private final Deque<String> nextBodies = new ArrayDeque<>();

    @BeforeEach
    @SuppressWarnings("null")
    public void setUp() {
        when(request.getURI()).thenReturn(STATE_URI);
        doAnswer(invocation -> {
            BufferingResponseListener listener = invocation.getArgument(0);
            int status = nextStatuses.isEmpty() ? 200 : nextStatuses.poll();
            String body = nextBodies.isEmpty() ? responseBody : nextBodies.poll();
            Response response = jsonResponse(status);
            listener.onHeaders(response);
            // Since Jetty 12 only the Content.Chunk overload buffers content; the ByteBuffer one merely
            // records that the application wants accumulation to happen.
            listener.onContent(response,
                    Content.Chunk.from(ByteBuffer.wrap(body.getBytes(StandardCharsets.UTF_8)), true), () -> {
                    });
            // Without this an unbuffered body is indistinguishable from a response carrying no device
            // states, which would let those tests pass while nothing reaches the parser.
            assertThat(listener.getContentAsString(), is(body));
            listener.onComplete(resultOf(response));
            return null;
        }).when(request).send(any(Response.CompleteListener.class));
        when(httpClient.newRequest(any(URI.class))).thenReturn(request);
        connection = new Connection(null, new Gson(), httpClient);
    }

    @AfterEach
    public void tearDown() {
        connection.logout(false);
    }

    @Test
    public void testADeviceWithAnEmptyMergeListIsAskedForItsOwnState() throws Exception {
        connection.getSmartHomeDeviceStatesJson(Set.of(device(List.of())));

        assertThat(sentContent(), containsString(APPLIANCE_ID));
    }

    @Test
    public void testADeviceWithoutAMergeListIsAskedForItsOwnState() throws Exception {
        connection.getSmartHomeDeviceStatesJson(Set.of(device(null)));

        assertThat(sentContent(), containsString(APPLIANCE_ID));
    }

    @Test
    public void testAMergedDeviceIsAskedForTheMergedIdsInstead() throws Exception {
        connection.getSmartHomeDeviceStatesJson(Set.of(device(List.of(MERGED_ID))));

        String content = sentContent();
        assertThat(content, containsString(MERGED_ID));
        assertThat(content, not(containsString("\"" + APPLIANCE_ID + "\"")));
    }

    @Test
    public void testAMergedStateIsReturnedUnderTheApplianceIdOfItsDevice() throws ConnectionException {
        responseBody = "{\"deviceStates\":[{\"entity\":{\"entityId\":\"" + MERGED_ID
                + "\"},\"capabilityStates\":[\"{\\\"name\\\":\\\"powerState\\\"}\"]}]}";

        Map<String, JsonArray> states = connection.getSmartHomeDeviceStatesJson(Set.of(device(List.of(MERGED_ID))));

        assertThat(states.keySet(), contains(APPLIANCE_ID));
    }

    @Test
    public void testAnAnswerWithoutDeviceStatesIsEmptyInsteadOfAFailure() throws ConnectionException {
        responseBody = "{\"errors\":[{\"code\":\"ENDPOINT_UNREACHABLE\"}]}";

        assertThat(connection.getSmartHomeDeviceStatesJson(Set.of(device(null))), is(anEmptyMap()));
    }

    @Test
    public void testABlockedPhoenixStateRequestIsAnsweredThroughGraphQl() throws Exception {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        nextStatuses.add(403);
        nextBodies.add(BLOCKED_PAGE);
        nextBodies.add(GRAPHQL_POWER_ON);

        Map<String, JsonArray> states = connection.getSmartHomeDeviceStatesJson(Set.of(device(null)));

        assertThat(states.keySet(), contains(APPLIANCE_ID));
        assertThat(Objects.requireNonNull(states.get(APPLIANCE_ID)).get(0).getAsString(),
                containsString("\"powerState\""));
        assertThat(sentContents().get(1), allOf(containsString("getEndpointFeatures"), containsString(ENDPOINT_ID)));
    }

    @Test
    public void testARejectedPhoenixStateRequestIsRetriedWithoutAKnownGraphQlEndpoint() throws Exception {
        nextStatuses.add(403);
        nextBodies.add(BLOCKED_PAGE);

        connection.getSmartHomeDeviceStatesJson(Set.of(device(null)));

        assertThat(sentContents(), contains(containsString("stateRequests"), containsString("stateRequests")));
    }

    @Test
    public void testATemporaryPhoenixFailureIsRetriedAlthoughGraphQlCouldTakeOver() throws Exception {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        nextStatuses.add(503);
        nextBodies.add(BLOCKED_PAGE);

        connection.getSmartHomeDeviceStatesJson(Set.of(device(null)));

        assertThat(sentContents(), contains(containsString("stateRequests"), containsString("stateRequests")));
    }

    @Test
    public void testAFailedGraphQlBatchKeepsTheStatesOfTheOtherBatches() throws Exception {
        Set<SmartHomeBaseDevice> devices = devicesForTwoGraphQlBatches();
        nextStatuses.add(403);
        nextBodies.add(BLOCKED_PAGE);
        nextStatuses.add(200);
        nextBodies.add(GRAPHQL_POWER_ON);
        nextStatuses.add(503);
        nextBodies.add(BLOCKED_PAGE);

        Map<String, JsonArray> states = connection.getSmartHomeDeviceStatesJson(devices);

        assertThat(states.keySet(), contains(APPLIANCE_ID));
        assertThat(sentContents(), hasSize(3));
    }

    @Test
    public void testAThrottledGraphQlBatchStopsTheRemainingBatches() {
        Set<SmartHomeBaseDevice> devices = devicesForTwoGraphQlBatches();
        nextStatuses.add(403);
        nextBodies.add(BLOCKED_PAGE);
        nextStatuses.add(429);
        nextBodies.add(BLOCKED_PAGE);

        assertThrows(ConnectionException.class, () -> connection.getSmartHomeDeviceStatesJson(devices));
        assertThat(sentContents(), hasSize(2));
    }

    @Test
    public void testADeviceQueryNamesTheEndpointAndPollsItOnce() throws Exception {
        connection.requestDeviceQuery(Set.of(deviceWithKnownEndpoint()));

        assertThat(sentContent(), allOf(containsString("requestEndpointQualityOfService"),
                containsString("ONE_TIME_POLL"), containsString(ENDPOINT_ID)));
    }

    @Test
    public void testADeviceQueryStaysWithinTheEndpointsAmazonAcceptsPerRequest() {
        connection.requestDeviceQuery(devicesWithKnownEndpoints(51));

        List<Integer> endpointsPerRequest = sentContents().stream()
                .map(content -> content.split("amzn1.alexa.endpoint.").length - 1).toList();
        assertThat(endpointsPerRequest, contains(50, 1));
    }

    @Test
    @SuppressWarnings("null")
    public void testADeviceQueryDoesNotWaitForTheAnswer() {
        doNothing().when(request).send(any(Response.CompleteListener.class));

        connection.requestDeviceQuery(devicesWithKnownEndpoints(51));

        verify(request, times(2)).send(any(Response.CompleteListener.class));
    }

    @Test
    public void testAFailedDeviceQueryDoesNotThrow() {
        nextStatuses.add(429);
        nextBodies.add(BLOCKED_PAGE);

        assertDoesNotThrow(() -> connection.requestDeviceQuery(Set.of(deviceWithKnownEndpoint())));
    }

    @Test
    public void testADeviceQueryWithErrorsInTheAnswerIsNotAccepted() {
        assertThat(GraphQlSmartHome.isDeviceQueryAccepted(
                json("{\"data\":{\"requestEndpointQualityOfService\":{\"errors\":null}}}")), is(true));
        assertThat(
                GraphQlSmartHome.isDeviceQueryAccepted(json(
                        "{\"data\":{\"requestEndpointQualityOfService\":{\"errors\":[{\"message\":\"refused\"}]}}}")),
                is(false));
        assertThat(GraphQlSmartHome.isDeviceQueryAccepted(json("{\"errors\":[{\"message\":\"refused\"}]}")), is(false));
    }

    @Test
    @SuppressWarnings("null")
    public void testADeviceWithoutAKnownEndpointIsNotQueried() {
        connection.requestDeviceQuery(Set.of(device(null)));

        verify(request, never()).send(any(Response.CompleteListener.class));
    }

    private Set<SmartHomeBaseDevice> devicesForTwoGraphQlBatches() {
        return devicesWithKnownEndpoints(GraphQlSmartHome.ENDPOINTS_PER_REQUEST + 1);
    }

    private static JsonObject json(String content) {
        return JsonParser.parseString(content).getAsJsonObject();
    }

    private SmartHomeBaseDevice deviceWithKnownEndpoint() {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        return device(null);
    }

    private Set<SmartHomeBaseDevice> devicesWithKnownEndpoints(int count) {
        Map<String, String> endpointIdByEntityId = new HashMap<>(Map.of(ENTITY_ID, ENDPOINT_ID));
        Set<SmartHomeBaseDevice> devices = new HashSet<>(Set.of(device(null)));
        for (int i = 0; i < count - 1; i++) {
            endpointIdByEntityId.put("entity" + i, "amzn1.alexa.endpoint.entity" + i);
            devices.add(device("appliance" + i, "entity" + i));
        }
        connection.setSmartHomeEndpointIds(endpointIdByEntityId);
        return devices;
    }

    @Test
    public void testAGraphQlFailureAfterAPhoenixRejectionRaisesThePhoenixFailure() {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        nextStatuses.add(403);
        nextBodies.add(BLOCKED_PAGE);
        nextStatuses.add(503);
        nextBodies.add(BLOCKED_PAGE);

        ConnectionException failure = assertThrows(ConnectionException.class,
                () -> connection.getSmartHomeDeviceStatesJson(Set.of(device(null))));

        assertThat(failure.getHttpStatus(), is(403));
        assertThat(failure.getSuppressed(), arrayWithSize(1));
    }

    @Test
    public void testAGraphQlAnswerWithoutEndpointsIsAFailureAndNotAnEmptyResult() {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        nextStatuses.add(403);
        nextBodies.add(BLOCKED_PAGE);
        nextBodies.add("{\"errors\":[{\"message\":\"Validation error\"}],\"data\":null}");

        assertThrows(ConnectionException.class, () -> connection.getSmartHomeDeviceStatesJson(Set.of(device(null))));
    }

    @Test
    public void testAThrottledPhoenixStateRequestIsNotRepeatedThroughGraphQl() {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        nextStatuses.add(429);
        nextBodies.add(BLOCKED_PAGE);

        assertThrows(ConnectionException.class, () -> connection.getSmartHomeDeviceStatesJson(Set.of(device(null))));
        assertThat(sentContents(), contains(containsString("stateRequests")));
    }

    @Test
    public void testACommandWithoutAGraphQlCounterpartIsRetriedThroughPhoenix() throws Exception {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        nextStatuses.add(503);
        nextBodies.add(BLOCKED_PAGE);
        nextBodies.add("{}");

        connection.smartHomeCommand(ENTITY_ID, "lockAction", Map.of("targetLockState.value", "LOCKED"));

        assertThat(sentContents(), contains(containsString("lockAction"), containsString("lockAction")));
    }

    @Test
    public void testACommandThatPhoenixRejectsIsSentThroughGraphQl() throws Exception {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        nextStatuses.add(403);
        nextBodies.add(BLOCKED_PAGE);
        nextBodies.add(ACKNOWLEDGED);

        connection.smartHomeCommand(ENTITY_ID, "turnOn", Map.of());

        assertThat(sentContents().get(1),
                allOf(containsString("setEndpointFeatures"), containsString(ENDPOINT_ID), containsString("turnOn")));
    }

    @SuppressWarnings("null")
    private List<String> sentContents() {
        ArgumentCaptor<Request.Content> content = ArgumentCaptor.captor();
        verify(request, atLeastOnce()).body(content.capture());
        return content.getAllValues().stream().map(ConnectionSmartHomeStateTest::asString).toList();
    }

    private static String asString(Request.Content content) {
        try {
            return Content.Source.asString(content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String sentContent() throws IOException {
        ArgumentCaptor<Request.Content> content = ArgumentCaptor.captor();
        verify(request).body(content.capture());
        return Content.Source.asString(content.getValue(), StandardCharsets.UTF_8);
    }

    private static SmartHomeBaseDevice device(@Nullable List<String> mergedIds) {
        JsonSmartHomeDevice device = new JsonSmartHomeDevice();
        device.applianceId = APPLIANCE_ID;
        device.entityId = ENTITY_ID;
        device.mergedApplianceIds = mergedIds;
        return device;
    }

    private static SmartHomeBaseDevice device(String applianceId, String entityId) {
        JsonSmartHomeDevice device = new JsonSmartHomeDevice();
        device.applianceId = applianceId;
        device.entityId = entityId;
        return device;
    }

    @SuppressWarnings("null")
    private Response jsonResponse(int status) {
        HttpFields headers = HttpFields.build().add("Content-Type", "application/json");
        Response response = mock(Response.class);
        when(response.getRequest()).thenReturn(request);
        when(response.getStatus()).thenReturn(status);
        when(response.getHeaders()).thenReturn(headers);
        when(response.getReason()).thenReturn("OK");
        return response;
    }

    @SuppressWarnings("null")
    private Result resultOf(Response response) {
        Result result = mock(Result.class);
        when(result.getResponse()).thenReturn(response);
        return result;
    }
}
