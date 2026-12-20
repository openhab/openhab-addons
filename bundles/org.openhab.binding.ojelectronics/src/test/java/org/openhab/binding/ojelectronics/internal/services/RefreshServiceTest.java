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
package org.openhab.binding.ojelectronics.internal.services;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.BufferingResponseListener;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.client.Result;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.io.Content;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.ojelectronics.internal.config.OJElectronicsBridgeConfiguration;
import org.openhab.binding.ojelectronics.internal.models.SignalRResultModel;
import org.openhab.binding.ojelectronics.internal.models.groups.GroupContentResponseModel;

import com.github.signalr4j.client.Connection;
import com.github.signalr4j.client.ConnectionState;
import com.github.signalr4j.client.StateChangedCallback;

/**
 * Tests how {@link RefreshService} reports lost SignalR connections.
 *
 * @author Arne Seime - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class RefreshServiceTest {

    private @Mock @NonNullByDefault({}) HttpClient httpClient;
    private @Mock @NonNullByDefault({}) Request request;
    private @Mock @NonNullByDefault({}) BiConsumer<@Nullable GroupContentResponseModel, @Nullable String> initializationDone;
    private @Mock @NonNullByDefault({}) BiConsumer<@Nullable SignalRResultModel, @Nullable String> refreshDone;
    private @Mock @NonNullByDefault({}) Consumer<@Nullable String> connectionLost;
    private @Mock @NonNullByDefault({}) Runnable connectionInterrupted;
    private @Mock @NonNullByDefault({}) Runnable unauthorized;

    private final List<Connection> connections = new ArrayList<>();
    private final List<Response.CompleteListener> groupContentRequests = new ArrayList<>();
    private @NonNullByDefault({}) RefreshService refreshService;

    @BeforeEach
    public void setUp() {
        when(httpClient.newRequest(anyString())).thenReturn(request);
        when(request.param(anyString(), any())).thenReturn(request);
        when(request.method(any(HttpMethod.class))).thenReturn(request);
        doAnswer(invocation -> groupContentRequests.add(invocation.getArgument(0))).when(request)
                .send(any(Response.CompleteListener.class));

        refreshService = new RefreshService(new OJElectronicsBridgeConfiguration(), httpClient, url -> {
            Connection connection = mock(Connection.class);
            connections.add(connection);
            return connection;
        });
    }

    private void start() {
        refreshService.start("session", initializationDone, refreshDone, connectionLost, connectionInterrupted,
                unauthorized);
    }

    private StateChangedCallback stateChangedCallbackOf(Connection connection) {
        ArgumentCaptor<StateChangedCallback> captor = ArgumentCaptor.forClass(StateChangedCallback.class);
        verify(connection).stateChanged(captor.capture());
        return captor.getValue();
    }

    private Runnable reconnectedCallbackOf(Connection connection) {
        ArgumentCaptor<Runnable> captor = ArgumentCaptor.forClass(Runnable.class);
        verify(connection).reconnected(captor.capture());
        return captor.getValue();
    }

    private Runnable connectedCallbackOf(Connection connection) {
        ArgumentCaptor<Runnable> captor = ArgumentCaptor.forClass(Runnable.class);
        verify(connection).connected(captor.capture());
        return captor.getValue();
    }

    private void completeGroupContentsRequest(int index) throws Exception {
        BufferingResponseListener listener = (BufferingResponseListener) groupContentRequests.get(index);
        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(200);
        listener.onContent(response, Content.Chunk.from(ByteBuffer.wrap("{}".getBytes(StandardCharsets.UTF_8)), false),
                () -> {
                });
        Result result = mock(Result.class);
        when(result.isFailed()).thenReturn(false);
        when(result.getResponse()).thenReturn(response);
        listener.onComplete(result);
    }

    private static Result failedResult(String message) {
        Result result = mock(Result.class);
        when(result.isFailed()).thenReturn(true);
        when(result.getFailure()).thenReturn(new TimeoutException(message));
        return result;
    }

    @Test
    public void connectionLostAfterBeingConnectedIsReportedAsInterruption() {
        start();

        stateChangedCallbackOf(connections.get(0)).stateChanged(ConnectionState.Connected,
                ConnectionState.Disconnected);

        verify(connectionInterrupted).run();
        verifyNoInteractions(connectionLost);
    }

    @Test
    public void failedReconnectRequestedByTheServerIsReportedAsInterruption() {
        start();

        stateChangedCallbackOf(connections.get(0)).stateChanged(ConnectionState.Reconnecting,
                ConnectionState.Disconnected);

        verify(connectionInterrupted).run();
        verifyNoInteractions(connectionLost);
    }

    @Test
    public void connectionFailingToConnectIsReportedAsLost() {
        start();

        stateChangedCallbackOf(connections.get(0)).stateChanged(ConnectionState.Connecting,
                ConnectionState.Disconnected);

        verify(connectionLost).accept("Connection broken");
        verifyNoInteractions(connectionInterrupted);
    }

    @Test
    public void connectionLostAfterStopIsIgnored() throws Exception {
        start();
        completeGroupContentsRequest(0);
        Connection connection = connections.get(0);
        connectedCallbackOf(connection).run();

        refreshService.stop();
        stateChangedCallbackOf(connection).stateChanged(ConnectionState.Connected, ConnectionState.Disconnected);

        verify(connection).stop();
        verifyNoInteractions(connectionInterrupted, connectionLost);
    }

    @Test
    public void restartStopsAndIgnoresThePreviousConnection() throws Exception {
        start();
        completeGroupContentsRequest(0);
        Connection previous = connections.get(0);
        connectedCallbackOf(previous).run();
        start();

        stateChangedCallbackOf(previous).stateChanged(ConnectionState.Connected, ConnectionState.Disconnected);

        verify(previous).stop();
        verifyNoInteractions(connectionInterrupted, connectionLost);

        stateChangedCallbackOf(connections.get(1)).stateChanged(ConnectionState.Connected,
                ConnectionState.Disconnected);

        verify(connectionInterrupted).run();
    }

    @Test
    public void connectionIsStoppedOnceItIsConnectedIfStoppedWhileStillConnecting() throws Exception {
        start();
        completeGroupContentsRequest(0);
        Connection connection = connections.get(0);

        refreshService.stop();

        // signalr4j 2.0.4 can neither stop nor disconnect a connection that is still connecting
        verify(connection, never()).stop();
        verify(connection, never()).disconnect();

        connectedCallbackOf(connection).run();

        verify(connection).stop();
        verify(connection, never()).send(anyString());
    }

    @Test
    public void connectionThatFailsToConnectAfterStopIsIgnored() throws Exception {
        start();
        completeGroupContentsRequest(0);
        Connection connection = connections.get(0);

        refreshService.stop();
        stateChangedCallbackOf(connection).stateChanged(ConnectionState.Connecting, ConnectionState.Disconnected);

        verify(connection, never()).stop();
        verify(connection, never()).disconnect();
        verifyNoInteractions(connectionInterrupted, connectionLost);
    }

    @Test
    public void restartWhileThePreviousConnectionIsStillConnectingStartsTheNewConnection() throws Exception {
        start();
        completeGroupContentsRequest(0);
        Connection previous = connections.get(0);

        start();
        completeGroupContentsRequest(1);

        verify(previous, never()).stop();
        verify(previous, never()).disconnect();
        verify(connections.get(1)).start();

        connectedCallbackOf(previous).run();

        verify(previous).stop();
        verify(previous, never()).send(anyString());
    }

    @Test
    public void connectionOfARunReplacedTwiceIsStoppedOnceConnected() throws Exception {
        start();
        completeGroupContentsRequest(0);
        Connection first = connections.get(0);

        start();
        start();
        completeGroupContentsRequest(2);
        connectedCallbackOf(first).run();

        verify(first).stop();
        verify(first, never()).send(anyString());
        verify(connections.get(1), never()).start();
        verify(connections.get(2)).start();
    }

    @Test
    public void connectionStartedWhileItsRunIsStoppedIsStoppedOnceConnected() throws Exception {
        start();
        Connection connection = connections.get(0);
        doAnswer(invocation -> {
            refreshService.stop();
            return null;
        }).when(connection).start();

        completeGroupContentsRequest(0);

        verify(connection).start();
        verify(connection, never()).stop();

        connectedCallbackOf(connection).run();

        verify(connection).stop();
        verify(connection, never()).send(anyString());
    }

    @Test
    public void stopAfterAReconnectStopsTheConnection() throws Exception {
        start();
        completeGroupContentsRequest(0);
        Connection connection = connections.get(0);
        connectedCallbackOf(connection).run();
        stateChangedCallbackOf(connection).stateChanged(ConnectionState.Connected, ConnectionState.Reconnecting);
        reconnectedCallbackOf(connection).run();

        refreshService.stop();

        verify(connection).stop();
    }

    @Test
    public void failingStopOfTheLibraryDoesNotPreventARestart() throws Exception {
        start();
        completeGroupContentsRequest(0);
        Connection previous = connections.get(0);
        connectedCallbackOf(previous).run();
        // signalr4j 2.0.4 fails like this if it disconnects the connection itself at the same time
        doThrow(new NullPointerException()).when(previous).stop();

        refreshService.stop();
        start();
        completeGroupContentsRequest(1);

        verify(connections.get(1)).start();
    }

    @Test
    public void connectionOfTheCurrentRunSendsTheSessionOnceConnected() throws Exception {
        start();
        completeGroupContentsRequest(0);
        Connection connection = connections.get(0);

        connectedCallbackOf(connection).run();

        verify(connection).send("session");
        verify(connection, never()).stop();
    }

    @Test
    public void failedGroupContentsRequestIsReportedAsLost() {
        start();

        groupContentRequests.get(0).onComplete(failedResult("Idle timeout 30000 ms"));

        verify(connectionLost).accept("Idle timeout 30000 ms");
        verify(connections.get(0), never()).start();
    }

    @Test
    public void failedGroupContentsRequestWithUnauthorizedResponseSignsInAgain() {
        start();
        // Jetty fails a 401 without a WWW-Authenticate header, but the result still carries the response
        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(401);
        Result result = failedResult(
                "HTTP protocol violation: Authentication challenge without WWW-Authenticate header");
        when(result.getResponse()).thenReturn(response);

        groupContentRequests.get(0).onComplete(result);

        verify(unauthorized).run();
        verifyNoInteractions(connectionLost);
        verify(connections.get(0), never()).start();
    }

    @Test
    public void unauthorizedGroupContentsResponseSignsInAgain() {
        start();
        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(401);
        Result result = mock(Result.class);
        when(result.isFailed()).thenReturn(false);
        when(result.getResponse()).thenReturn(response);

        groupContentRequests.get(0).onComplete(result);

        verify(unauthorized).run();
        verifyNoInteractions(connectionLost);
    }

    @Test
    public void groupContentsResponseOfAnEarlierStartIsIgnored() {
        start();
        start();

        groupContentRequests.get(0).onComplete(failedResult("Idle timeout 30000 ms"));

        verifyNoInteractions(connectionLost);

        groupContentRequests.get(1).onComplete(failedResult("Idle timeout 30000 ms"));

        verify(connectionLost).accept("Idle timeout 30000 ms");
    }

    @Test
    public void restartWhileGroupContentsAreHandledDoesNotStartTheNewConnectionEarly() throws Exception {
        start();
        doAnswer(invocation -> {
            start();
            return null;
        }).when(initializationDone).accept(any(), any());

        completeGroupContentsRequest(0);

        // the new connection only starts once its own group contents have been read
        verify(connections.get(1), never()).start();
        // the connection of the replaced run is not started anymore
        verify(connections.get(0), never()).start();
    }

    @Test
    public void groupContentsResponseOfAnEarlierStartDoesNotEndTheInitializationOfTheNewStart() throws Exception {
        start();
        doAnswer(invocation -> {
            start();
            return null;
        }).when(initializationDone).accept(any(), any());

        completeGroupContentsRequest(0);
        reconnectedCallbackOf(connections.get(1)).run();

        // the group contents of the new run are still being read, so the reconnect does not read them again
        verify(request, times(2)).send(any(Response.CompleteListener.class));
    }
}
