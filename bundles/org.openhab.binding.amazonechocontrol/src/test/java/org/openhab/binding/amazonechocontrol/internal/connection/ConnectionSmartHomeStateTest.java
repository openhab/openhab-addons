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
import static org.hamcrest.Matchers.hasItem;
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
import java.time.Duration;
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
import org.hamcrest.Matcher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.amazonechocontrol.internal.ConnectionException;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeCapability;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeDevice;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.SmartHomeBaseDevice;
import org.openhab.binding.amazonechocontrol.internal.smarthome.HandlerAcousticEventSensor;
import org.openhab.binding.amazonechocontrol.internal.smarthome.HandlerPowerController;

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
    private static final String TOO_MANY_REQUESTS = "{\"message\":\"Too many requests. Try again in some time.\"}";
    private static final Matcher<String> PHOENIX_READ = containsString("stateRequests");
    private static final Matcher<String> GRAPHQL_READ = containsString("getEndpointFeatures");
    private static final Matcher<String> PHOENIX_COMMAND = containsString("controlRequests");
    private static final Matcher<String> GRAPHQL_COMMAND = containsString("setEndpointFeatures");
    private static final String ACKNOWLEDGED = "{\"data\":{\"setEndpointFeatures\":{\"featureControlResponses\":"
            + "[{\"code\":\"SUCCESS\"}],\"errors\":[]}}}";

    @SuppressWarnings("null")
    private final HttpClient httpClient = mock(HttpClient.class);
    @SuppressWarnings("null")
    private final Request request = mock(Request.class, RETURNS_SELF);
    private @NonNullByDefault({}) Connection connection;
    private String responseBody = "{\"deviceStates\":[]}";
    private @Nullable String amazonErrorType;
    private Duration now = Duration.ofDays(-1);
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
        connection = new Connection(null, new Gson(), httpClient, () -> now.toNanos());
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
            devices.add(device("appliance" + i, "entity" + i, HandlerPowerController.INTERFACE));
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
    public void testAThrottledPhoenixStateRequestIsAnsweredThroughGraphQl() throws Exception {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        throttleNextRequest();
        nextBodies.add(GRAPHQL_POWER_ON);

        Map<String, JsonArray> states = connection.getSmartHomeDeviceStatesJson(Set.of(device(null)));

        assertThat(states.keySet(), contains(APPLIANCE_ID));
        assertThat(sentContents(), contains(PHOENIX_READ, GRAPHQL_READ));
    }

    @Test
    public void testAThrottlingExceptionWithoutStatus429IsAnsweredThroughGraphQl() throws Exception {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        amazonErrorType = "ThrottlingException";
        nextStatuses.add(400);
        nextBodies.add("{}");
        responseBody = GRAPHQL_POWER_ON;

        connection.getSmartHomeDeviceStatesJson(Set.of(device(null)));
        connection.getSmartHomeDeviceStatesJson(Set.of(device(null)));

        assertThat(sentContents(), contains(PHOENIX_READ, GRAPHQL_READ, GRAPHQL_READ));
    }

    @Test
    public void testThrottledPhoenixIsAskedAgainOnlyAfterThePause() throws Exception {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        throttleNextRequest();
        responseBody = GRAPHQL_POWER_ON;
        connection.getSmartHomeDeviceStatesJson(Set.of(device(null)));

        now = now.plus(ThrottlePause.LENGTH).minusNanos(1);
        connection.getSmartHomeDeviceStatesJson(Set.of(device(null)));
        now = now.plusNanos(1);
        connection.getSmartHomeDeviceStatesJson(Set.of(device(null)));

        assertThat(sentContents(), contains(PHOENIX_READ, GRAPHQL_READ, GRAPHQL_READ, PHOENIX_READ));
    }

    @Test
    public void testNothingIsSentDuringThePauseWithoutAGraphQlEndpoint() {
        throttleNextRequest();

        assertThrows(ConnectionException.class, () -> connection.getSmartHomeDeviceStatesJson(Set.of(device(null))));
        assertThrows(ConnectionException.class, () -> connection.getSmartHomeDeviceStatesJson(Set.of(device(null))));

        assertThat(sentContents(), contains(PHOENIX_READ));
    }

    @Test
    public void testNothingIsSentDuringThePauseForGuardWhichGraphQlCannotRead() {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        Set<SmartHomeBaseDevice> guard = Set.of(device(APPLIANCE_ID, ENTITY_ID, HandlerAcousticEventSensor.INTERFACE));
        throttleNextRequest();

        for (int poll = 0; poll < 6; poll++) {
            assertThrows(ConnectionException.class, () -> connection.getSmartHomeDeviceStatesJson(guard));
            now = now.plusSeconds(9);
        }

        assertThat(sentContents(), contains(PHOENIX_READ));
    }

    @Test
    public void testNothingIsSentWhilePhoenixAndGraphQlAreBothThrottled() {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        throttleNextRequest();
        throttleNextRequest();

        assertThrows(ConnectionException.class, () -> connection.getSmartHomeDeviceStatesJson(Set.of(device(null))));
        assertThrows(ConnectionException.class, () -> connection.getSmartHomeDeviceStatesJson(Set.of(device(null))));

        assertThat(sentContents(), contains(PHOENIX_READ, GRAPHQL_READ));
    }

    @Test
    public void testAThrottledCommandIsSentThroughGraphQl() throws Exception {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        throttleNextRequest();
        nextBodies.add(ACKNOWLEDGED);

        connection.smartHomeCommand(ENTITY_ID, "turnOn", Map.of());

        assertThat(sentContents(), contains(PHOENIX_COMMAND, GRAPHQL_COMMAND));
    }

    @Test
    public void testAThrottledCommandWithoutAGraphQlCounterpartIsNotRepeated() throws Exception {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        throttleNextRequest();

        connection.smartHomeCommand(ENTITY_ID, "lockAction", Map.of("targetLockState.value", "LOCKED"));

        assertThat(sentContents(), contains(PHOENIX_COMMAND));
    }

    @Test
    public void testACommandThatBothApisThrottleIsSentOnceToEach() throws Exception {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        throttleNextRequest();
        throttleNextRequest();

        connection.smartHomeCommand(ENTITY_ID, "turnOn", Map.of());

        assertThat(sentContents(), contains(PHOENIX_COMMAND, GRAPHQL_COMMAND));
    }

    @Test
    public void testACommandIsSentAlthoughTheStateRequestsOfBothApisArePaused() throws Exception {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        throttleNextRequest();
        throttleNextRequest();
        assertThrows(ConnectionException.class, () -> connection.getSmartHomeDeviceStatesJson(Set.of(device(null))));
        throttleNextRequest();
        nextBodies.add(ACKNOWLEDGED);

        connection.smartHomeCommand(ENTITY_ID, "turnOn", Map.of());

        assertThat(sentContents(), contains(PHOENIX_READ, GRAPHQL_READ, PHOENIX_COMMAND, GRAPHQL_COMMAND));
    }

    @Test
    public void testBothApisAreAskedAgainAfterThePause() throws Exception {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        for (int read = 0; read < 2; read++) {
            throttleNextRequest();
            throttleNextRequest();
            assertThrows(ConnectionException.class,
                    () -> connection.getSmartHomeDeviceStatesJson(Set.of(device(null))));
            now = now.plus(ThrottlePause.LENGTH);
        }

        assertThat(sentContents(), contains(PHOENIX_READ, GRAPHQL_READ, PHOENIX_READ, GRAPHQL_READ));
    }

    @Test
    public void testABlockedPhoenixDoesNotEndThePauseOfGraphQl() {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        nextStatuses.addAll(List.of(403, 429, 403));
        nextBodies.addAll(List.of(BLOCKED_PAGE, TOO_MANY_REQUESTS, BLOCKED_PAGE));

        assertThrows(ConnectionException.class, () -> connection.getSmartHomeDeviceStatesJson(Set.of(device(null))));
        assertThrows(ConnectionException.class, () -> connection.getSmartHomeDeviceStatesJson(Set.of(device(null))));

        assertThat(sentContents(), contains(PHOENIX_READ, GRAPHQL_READ, PHOENIX_READ));
    }

    @Test
    public void testOnlyDevicesGraphQlCanReadAreAskedForWhileThrottled() throws Exception {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID, "guardEntity", "guardEndpoint"));
        throttleNextRequest();
        nextBodies.add(GRAPHQL_POWER_ON);

        connection.getSmartHomeDeviceStatesJson(
                Set.of(device(null), device("guardAppliance", "guardEntity", HandlerAcousticEventSensor.INTERFACE)));

        assertThat(sentContents().get(1), allOf(containsString(ENDPOINT_ID), not(containsString("guardEndpoint"))));
    }

    @Test
    public void testABlockedRequestForGuardIsStillSentThroughGraphQl() throws Exception {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        nextStatuses.add(403);
        nextBodies.add(BLOCKED_PAGE);
        nextBodies.add(GRAPHQL_POWER_ON);

        connection.getSmartHomeDeviceStatesJson(
                Set.of(device(APPLIANCE_ID, ENTITY_ID, HandlerAcousticEventSensor.INTERFACE)));

        assertThat(sentContents(), contains(PHOENIX_READ, GRAPHQL_READ));
    }

    @Test
    public void testABlockedPhoenixIsAskedAgainAtTheNextPoll() throws Exception {
        connection.setSmartHomeEndpointIds(Map.of(ENTITY_ID, ENDPOINT_ID));
        for (int poll = 0; poll < 2; poll++) {
            nextStatuses.add(403);
            nextBodies.add(BLOCKED_PAGE);
            nextStatuses.add(200);
            nextBodies.add(GRAPHQL_POWER_ON);
            connection.getSmartHomeDeviceStatesJson(Set.of(device(null)));
        }

        assertThat(sentContents(), contains(PHOENIX_READ, GRAPHQL_READ, PHOENIX_READ, GRAPHQL_READ));
    }

    @Test
    public void testAReadThatIsHeldBackDoesNotLookLikeAnAnswerFromAmazon() {
        throttleNextRequest();
        assertThrows(ConnectionException.class, () -> connection.getSmartHomeDeviceStatesJson(Set.of(device(null))));

        ConnectionException heldBack = assertThrows(ConnectionException.class,
                () -> connection.getSmartHomeDeviceStatesJson(Set.of(device(null))));

        assertThat(heldBack.getHttpStatus(), is(0));
    }

    @Test
    public void testAReadThatIsHeldBackDoesNotExtendThePause() throws Exception {
        throttleNextRequest();
        assertThrows(ConnectionException.class, () -> connection.getSmartHomeDeviceStatesJson(Set.of(device(null))));
        now = now.plus(ThrottlePause.LENGTH).minusNanos(1);
        assertThrows(ConnectionException.class, () -> connection.getSmartHomeDeviceStatesJson(Set.of(device(null))));
        now = now.plusNanos(1);

        connection.getSmartHomeDeviceStatesJson(Set.of(device(null)));

        assertThat(sentContents(), contains(PHOENIX_READ, PHOENIX_READ));
    }

    @Test
    public void testEveryEndpointIsReachedAlthoughTheSecondBatchIsAlwaysThrottled() throws Exception {
        Set<SmartHomeBaseDevice> devices = devicesForTwoGraphQlBatches();
        throttleNextRequest();
        for (int read = 0; read < 50; read++) {
            nextStatuses.add(200);
            nextBodies.add(GRAPHQL_POWER_ON);
            throttleNextRequest();
            connection.getSmartHomeDeviceStatesJson(devices);
        }

        List<String> requests = sentContents();
        assertThat(requests, hasSize(101));
        Set<String> answeredBatches = new HashSet<>();
        for (int read = 0; read < 50; read++) {
            answeredBatches.add(requests.get(2 * read + 1));
        }
        for (int i = 0; i < GraphQlSmartHome.ENDPOINTS_PER_REQUEST; i++) {
            assertThat(answeredBatches, hasItem(containsString("\"amzn1.alexa.endpoint.entity" + i + "\"")));
        }
        assertThat(answeredBatches, hasItem(containsString(ENDPOINT_ID)));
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

    private void throttleNextRequest() {
        nextStatuses.add(429);
        nextBodies.add(TOO_MANY_REQUESTS);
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
        JsonSmartHomeDevice device = device(APPLIANCE_ID, ENTITY_ID, HandlerPowerController.INTERFACE);
        device.mergedApplianceIds = mergedIds;
        return device;
    }

    private static JsonSmartHomeDevice device(String applianceId, String entityId, String interfaceName) {
        JsonSmartHomeCapability capability = new JsonSmartHomeCapability();
        capability.interfaceName = interfaceName;
        JsonSmartHomeDevice device = new JsonSmartHomeDevice();
        device.applianceId = applianceId;
        device.entityId = entityId;
        device.capabilities = List.of(capability);
        return device;
    }

    @SuppressWarnings("null")
    private Response jsonResponse(int status) {
        HttpFields.Mutable headers = HttpFields.build().add("Content-Type", "application/json");
        if (status != 200 && amazonErrorType instanceof String errorType) {
            headers.add("x-amzn-ErrorType", errorType);
        }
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
