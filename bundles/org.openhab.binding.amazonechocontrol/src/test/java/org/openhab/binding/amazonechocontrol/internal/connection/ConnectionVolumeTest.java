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

import static java.lang.Thread.State.BLOCKED;
import static java.lang.Thread.State.TERMINATED;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.oneOf;
import static org.mockito.Answers.RETURNS_SELF;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.io.Content;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.Answer;
import org.openhab.binding.amazonechocontrol.internal.dto.DeviceTO;
import org.openhab.binding.amazonechocontrol.internal.dto.request.StartRoutineTO;
import org.openhab.core.test.java.JavaTest;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * The {@link ConnectionVolumeTest} checks which requests volume commands sent at the same time end up in
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
@Timeout(10)
public class ConnectionVolumeTest extends JavaTest {
    private static final int REQUEST_TIMEOUT_MS = 5000;

    private final Gson gson = new Gson();
    @SuppressWarnings("null")
    private final HttpClient httpClient = mock(HttpClient.class);
    @SuppressWarnings("null")
    private final Request request = mock(Request.class, RETURNS_SELF);
    private final Connection connection = new Connection(null, gson, httpClient);

    @BeforeEach
    public void setUp() {
        when(httpClient.newRequest(any(URI.class))).thenReturn(request);
    }

    @AfterEach
    public void tearDown() {
        connection.logout(false);
    }

    @Test
    public void differentVolumesForSeveralDevicesGoOutInOneRequest() throws Exception {
        connection.setVolume(device("KITCHEN"), 20);
        connection.setVolume(device("OFFICE"), 35);

        assertThat(volumeRequests(1), contains(List.of("KITCHEN=20", "OFFICE=35")));
        waitForAssert(() -> assertThat(connection.queuedSequenceNodeCount(), is(2)));
    }

    @Test
    public void aBusyDeviceDoesNotShareARequestWithIdleOnes() throws Exception {
        connection.executeSequenceCommand(device("KITCHEN"), "Alexa.Speak", Map.of("textToSpeak", "Hello"));

        connection.setVolume(device("KITCHEN"), 20);
        connection.setVolume(device("OFFICE"), 35);
        connection.setVolume(device("BATHROOM"), 40);

        assertThat(volumeRequests(2), contains(List.of("OFFICE=35", "BATHROOM=40")));
        waitForAssert(() -> assertThat(connection.queuedSequenceNodeCount(), is(4)));
    }

    @Test
    public void devicesThatWaitForTheSameCommandShareARequest() throws Exception {
        CountDownLatch commandDone = new CountDownLatch(1);
        when(httpClient.newRequest(any(URI.class))).thenAnswer(invocation -> {
            commandDone.await();
            throw new IllegalStateException("command done");
        }).thenReturn(request);
        connection.executeSequenceNode(List.of("KITCHEN", "OFFICE"), new JsonObject(),
                connection.currentLoginGeneration());

        connection.setVolume(device("KITCHEN"), 20);
        connection.setVolume(device("OFFICE"), 35);
        waitForAssert(() -> assertThat(connection.queuedSequenceNodeCount(), is(4)));
        commandDone.countDown();

        assertThat(volumeRequests(1), contains(List.of("KITCHEN=20", "OFFICE=35")));
    }

    @Test
    public void devicesThatWaitForDifferentCommandsDoNotShareARequest() throws Exception {
        CountDownLatch commandsDone = new CountDownLatch(1);
        Answer<Request> finishCommand = invocation -> {
            commandsDone.await();
            throw new IllegalStateException("command done");
        };
        when(httpClient.newRequest(any(URI.class))).thenAnswer(finishCommand).thenAnswer(finishCommand)
                .thenReturn(request);
        connection.executeSequenceNode(List.of("KITCHEN"), new JsonObject(), connection.currentLoginGeneration());
        connection.executeSequenceNode(List.of("OFFICE"), new JsonObject(), connection.currentLoginGeneration());

        connection.setVolume(device("KITCHEN"), 20);
        connection.setVolume(device("OFFICE"), 35);
        waitForAssert(() -> assertThat(connection.queuedSequenceNodeCount(), is(4)));
        commandsDone.countDown();

        assertThat(volumeRequests(2), containsInAnyOrder(List.of("KITCHEN=20"), List.of("OFFICE=35")));
    }

    @Test
    public void onlyTheLastVolumeForADeviceIsSent() throws Exception {
        connection.setVolume(device("KITCHEN"), 10);
        connection.setVolume(device("KITCHEN"), 20);
        connection.setVolume(device("KITCHEN"), 30);
        connection.setVolume(device("KITCHEN"), 20);

        assertThat(volumeRequests(1), contains(List.of("KITCHEN=20")));
        assertThat(connection.queuedSequenceNodeCount(), is(1));
    }

    @Test
    public void aFailureKeepsTheOtherRequests() {
        CountDownLatch commandDone = new CountDownLatch(1);
        when(httpClient.newRequest(any(URI.class))).thenAnswer(invocation -> {
            commandDone.await();
            return request;
        });
        Connection failingConnection = new Connection(null, gson, httpClient) {
            private boolean failed;

            @Override
            void executeSequenceNode(List<String> serialNumbers, JsonObject nodeToExecute, long generation) {
                if (!failed && queuedSequenceNodeCount() > 0) {
                    failed = true;
                    throw new IllegalStateException("first request fails");
                }
                super.executeSequenceNode(serialNumbers, nodeToExecute, generation);
            }
        };
        failingConnection.executeSequenceNode(List.of("KITCHEN"), new JsonObject(),
                failingConnection.currentLoginGeneration());

        failingConnection.setVolume(device("KITCHEN"), 20);
        failingConnection.setVolume(device("OFFICE"), 35);

        waitForAssert(() -> assertThat(failingConnection.queuedSequenceNodeCount(), is(2)));
        commandDone.countDown();
        failingConnection.logout(false);
    }

    @Test
    public void aCommandCannotSlipInWhileVolumesAreQueued() throws Exception {
        List<String> queued = Collections.synchronizedList(new ArrayList<>());
        Connection interruptedConnection = new Connection(null, gson, httpClient) {
            @Override
            void executeSequenceNode(List<String> serialNumbers, JsonObject nodeToExecute, long generation) {
                if (serialNumbers.size() > 1) {
                    Thread command = new Thread(() -> {
                        super.executeSequenceNode(List.of("KITCHEN"), new JsonObject(), generation);
                        queued.add("command");
                    });
                    command.start();
                    waitForAssert(() -> assertThat(command.getState(), is(oneOf(BLOCKED, TERMINATED))));
                }
                super.executeSequenceNode(serialNumbers, nodeToExecute, generation);
                queued.add("volumes");
            }
        };

        interruptedConnection.setVolume(device("KITCHEN"), 20);
        interruptedConnection.setVolume(device("OFFICE"), 35);

        waitForAssert(() -> assertThat(queued, hasSize(2)));
        assertThat(queued, contains("volumes", "command"));
        interruptedConnection.logout(false);
    }

    private static DeviceTO device(String serialNumber) {
        DeviceTO device = new DeviceTO();
        device.serialNumber = serialNumber;
        device.deviceType = "TYPE";
        return device;
    }

    @SuppressWarnings("null")
    private List<List<String>> volumeRequests(int requests) throws Exception {
        ArgumentCaptor<Request.Content> captor = ArgumentCaptor.forClass(Request.Content.class);
        verify(request, timeout(REQUEST_TIMEOUT_MS).times(requests)).body(captor.capture());
        List<List<String>> volumeRequests = new ArrayList<>();
        for (Request.Content body : captor.getAllValues()) {
            StartRoutineTO routine = Objects.requireNonNull(
                    gson.fromJson(Content.Source.asString(body, StandardCharsets.UTF_8), StartRoutineTO.class));
            List<String> volumes = volumes(JsonParser.parseString(routine.sequenceJson).getAsJsonObject());
            if (!volumes.isEmpty()) {
                volumeRequests.add(volumes);
            }
        }
        return volumeRequests;
    }

    private static List<String> volumes(JsonElement element) {
        if (element.isJsonArray()) {
            return element.getAsJsonArray().asList().stream().flatMap(child -> volumes(child).stream()).toList();
        }
        if (!element.isJsonObject()) {
            return List.of();
        }
        JsonObject node = element.getAsJsonObject();
        if (node.has("value")) {
            return List.of(node.get("deviceSerialNumber").getAsString() + "=" + node.get("value").getAsInt());
        }
        return node.asMap().values().stream().flatMap(child -> volumes(child).stream()).toList();
    }
}
