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
package org.openhab.binding.mielecloud.internal.webservice.sse;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.mielecloud.internal.util.ReflectionUtil.*;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.client.Response.CompleteListener;
import org.eclipse.jetty.client.Response.HeadersListener;
import org.eclipse.jetty.client.Result;
import org.eclipse.jetty.http.HttpFields;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.openhab.binding.mielecloud.internal.webservice.ConnectionError;
import org.openhab.binding.mielecloud.internal.webservice.exception.MieleWebserviceDisconnectSseException;
import org.openhab.binding.mielecloud.internal.webservice.retry.AuthorizationFailedRetryStrategy;

/**
 * @author Björn Lange - Initial contribution
 */
@NonNullByDefault
public class SseConnectionTest {
    private final String URL = "https://openhab.org/";

    @Nullable
    private Request request;

    @Nullable
    private SseRequestFactory sseRequestFactory;

    @Nullable
    private ScheduledExecutorService scheduler;

    @Nullable
    private BackoffStrategy backoffStrategy;

    @Nullable
    private SseListener sseListener;

    @Nullable
    private SseConnection sseConnection;

    @Nullable
    private HeadersListener registeredHeadersListener;

    @Nullable
    private CompleteListener registeredCompleteListener;

    private SseRequestFactory mockSseRequestFactory(@Nullable Request request) {
        SseRequestFactory factory = mock(SseRequestFactory.class);
        when(factory.createSseRequest(URL)).thenReturn(request);
        return factory;
    }

    private ScheduledExecutorService mockScheduler() {
        return mock(ScheduledExecutorService.class);
    }

    private Request mockRequest() {
        Request request = mock(Request.class);
        when(request.onResponseHeaders(any())).thenAnswer(invocation -> {
            registeredHeadersListener = invocation.getArgument(0);
            return request;
        });
        when(request.onComplete(any())).thenAnswer(invocation -> {
            registeredCompleteListener = invocation.getArgument(0);
            return request;
        });
        when(request.idleTimeout(anyLong(), any())).thenReturn(request);
        when(request.timeout(anyLong(), any())).thenReturn(request);
        return request;
    }

    private BackoffStrategy mockBackoffStrategy() {
        BackoffStrategy backoffStrategy = mock(BackoffStrategy.class);
        when(backoffStrategy.getSecondsUntilRetry(anyInt())).thenReturn(10L);
        when(backoffStrategy.getMinimumSecondsUntilRetry()).thenReturn(5L);
        when(backoffStrategy.getMaximumSecondsUntilRetry()).thenReturn(3600L);
        return backoffStrategy;
    }

    private void setUpRunningConnection() {
        request = mockRequest();
        sseRequestFactory = mockSseRequestFactory(request);
        scheduler = mockScheduler();
        backoffStrategy = mockBackoffStrategy();
        sseConnection = new SseConnection(URL, getMockedSseRequestFactory(), getMockedScheduler(),
                getMockedBackoffStrategy());

        sseListener = mock(SseListener.class);
        getSseConnection().addSseListener(getMockedSseListener());
        getSseConnection().connect();

        Response response = mock(Response.class);
        getRegisteredHeadersListener().onHeaders(response);
    }

    private Request getMockedRequest() {
        Request request = this.request;
        assertNotNull(request);
        return Objects.requireNonNull(request);
    }

    private SseRequestFactory getMockedSseRequestFactory() {
        SseRequestFactory sseRequestFactory = this.sseRequestFactory;
        assertNotNull(sseRequestFactory);
        return Objects.requireNonNull(sseRequestFactory);
    }

    private ScheduledExecutorService getMockedScheduler() {
        ScheduledExecutorService scheduler = this.scheduler;
        assertNotNull(scheduler);
        return Objects.requireNonNull(scheduler);
    }

    private BackoffStrategy getMockedBackoffStrategy() {
        BackoffStrategy backoffStrategy = this.backoffStrategy;
        assertNotNull(backoffStrategy);
        return Objects.requireNonNull(backoffStrategy);
    }

    private SseListener getMockedSseListener() {
        SseListener sseListener = this.sseListener;
        assertNotNull(sseListener);
        return Objects.requireNonNull(sseListener);
    }

    private SseConnection getSseConnection() {
        SseConnection sseConnection = this.sseConnection;
        assertNotNull(sseConnection);
        return Objects.requireNonNull(sseConnection);
    }

    private HeadersListener getRegisteredHeadersListener() {
        HeadersListener headersListener = registeredHeadersListener;
        assertNotNull(headersListener);
        return Objects.requireNonNull(headersListener);
    }

    private CompleteListener getRegisteredCompleteListener() {
        CompleteListener completeListener = registeredCompleteListener;
        assertNotNull(completeListener);
        return Objects.requireNonNull(completeListener);
    }

    private static RuntimeException jetty401Exception() {
        return new RuntimeException(AuthorizationFailedRetryStrategy.JETTY_401_HEADER_BODY_MISMATCH_EXCEPTION_MESSAGE);
    }

    private long currentAttemptId() throws Exception {
        return getPrivate(getSseConnection(), "attemptId");
    }

    /** Reports the stream-closed callback for the current attempt. */
    private void closeStream(Throwable exception) throws Exception {
        closeStream(exception, currentAttemptId());
    }

    private void closeStream(Throwable exception, long attemptId) throws Exception {
        invokePrivate(getSseConnection(), "onSseStreamClosed", new Class[] { Throwable.class, long.class }, exception,
                attemptId);
    }

    private Result resultWithStatus(int status) {
        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(status);
        Result result = mock(Result.class);
        when(result.getResponse()).thenReturn(response);
        return result;
    }

    /** Number of reconnect tasks scheduled so far, i.e. all scheduled tasks except the stream parser task. */
    private int scheduledReconnects() {
        ArgumentCaptor<Long> delays = ArgumentCaptor.forClass(Long.class);
        verify(getMockedScheduler(), atLeast(0)).schedule(ArgumentMatchers.<Runnable> any(), delays.capture(), any());
        return (int) delays.getAllValues().stream().filter(delay -> delay != 0L).count();
    }

    private Runnable lastScheduledReconnect() {
        ArgumentCaptor<Runnable> tasks = ArgumentCaptor.forClass(Runnable.class);
        ArgumentCaptor<Long> delays = ArgumentCaptor.forClass(Long.class);
        verify(getMockedScheduler(), atLeast(1)).schedule(tasks.capture(), delays.capture(), any());
        for (int i = delays.getAllValues().size() - 1; i >= 0; i--) {
            if (delays.getAllValues().get(i) != 0L) {
                return tasks.getAllValues().get(i);
            }
        }
        throw new AssertionError("No reconnect was scheduled");
    }

    /** Like {@link #setUpRunningConnection()}, but with the production backoff strategy instead of a mock. */
    private void setUpRunningConnectionWithDefaultBackoff() {
        request = mockRequest();
        sseRequestFactory = mockSseRequestFactory(request);
        scheduler = mockScheduler();
        sseConnection = new SseConnection(URL, getMockedSseRequestFactory(), getMockedScheduler());

        sseListener = mock(SseListener.class);
        getSseConnection().addSseListener(getMockedSseListener());
        getSseConnection().connect();

        getRegisteredHeadersListener().onHeaders(mock(Response.class));
    }

    /** Delays in seconds of all reconnect tasks scheduled so far, without the stream parser task. */
    private List<Long> scheduledReconnectDelays() {
        ArgumentCaptor<Long> delays = ArgumentCaptor.forClass(Long.class);
        verify(getMockedScheduler(), atLeast(0)).schedule(ArgumentMatchers.<Runnable> any(), delays.capture(), any());
        return delays.getAllValues().stream().filter(delay -> delay != 0L).toList();
    }

    private enum Report {
        AUTH_FROM_COMPLETE,
        AUTH_FROM_STREAM,
        ENDED_FROM_COMPLETE,
        ENDED_FROM_STREAM
    }

    private void report(Report report, @Nullable CompleteListener completeListener, long attemptId) throws Exception {
        switch (report) {
            case AUTH_FROM_COMPLETE:
                assertNotNull(completeListener);
                Objects.requireNonNull(completeListener).onComplete(resultWithStatus(401));
                break;
            case ENDED_FROM_COMPLETE:
                assertNotNull(completeListener);
                Objects.requireNonNull(completeListener).onComplete(resultWithStatus(200));
                break;
            case AUTH_FROM_STREAM:
                closeStream(jetty401Exception(), attemptId);
                break;
            case ENDED_FROM_STREAM:
                closeStream(new IllegalStateException(), attemptId);
                break;
        }
    }

    private void report(Report report) throws Exception {
        report(report, getRegisteredCompleteListener(), currentAttemptId());
    }

    private static Stream<Arguments> reportsOfOneAttempt() {
        // first report, second report, expected number of reports forwarded to the listener
        return Stream.of(Arguments.of(Report.AUTH_FROM_COMPLETE, Report.AUTH_FROM_STREAM, 1),
                Arguments.of(Report.AUTH_FROM_STREAM, Report.AUTH_FROM_COMPLETE, 1),
                Arguments.of(Report.AUTH_FROM_COMPLETE, Report.ENDED_FROM_STREAM, 2),
                Arguments.of(Report.ENDED_FROM_STREAM, Report.AUTH_FROM_COMPLETE, 2),
                Arguments.of(Report.AUTH_FROM_STREAM, Report.ENDED_FROM_COMPLETE, 2),
                Arguments.of(Report.ENDED_FROM_COMPLETE, Report.AUTH_FROM_STREAM, 2),
                Arguments.of(Report.ENDED_FROM_COMPLETE, Report.ENDED_FROM_STREAM, 2),
                Arguments.of(Report.ENDED_FROM_STREAM, Report.ENDED_FROM_COMPLETE, 2));
    }

    @Test
    public void whenSseConnectionIsConnectedThenTheConnectionRequestIsMade() throws Exception {
        // given:
        Request request = mockRequest();
        SseRequestFactory sseRequestFactory = mockSseRequestFactory(request);
        ScheduledExecutorService scheduler = mockScheduler();
        SseConnection sseConnection = new SseConnection(URL, sseRequestFactory, scheduler);

        // when:
        sseConnection.connect();

        // then:
        verify(request).send(any());
    }

    @Test
    public void whenSseConnectionIsConnectedButNoRequestIsCreatedThenOnlyTheDesiredConnectionStateChanges()
            throws Exception {
        // given:
        SseRequestFactory sseRequestFactory = mockSseRequestFactory(null);
        ScheduledExecutorService scheduler = mockScheduler();
        SseConnection sseConnection = new SseConnection(URL, sseRequestFactory, scheduler);

        // when:
        sseConnection.connect();

        // then:
        assertTrue(((Boolean) getPrivate(sseConnection, "active")).booleanValue());
    }

    @Test
    public void whenHeadersAreReceivedAfterTheSseConnectionWasConnectedThenTheEventStreamParserIsScheduled()
            throws Exception {
        // given:
        Request request = mockRequest();
        SseRequestFactory sseRequestFactory = mockSseRequestFactory(request);
        ScheduledExecutorService scheduler = mockScheduler();
        SseConnection sseConnection = new SseConnection(URL, sseRequestFactory, scheduler);
        sseConnection.connect();
        HeadersListener headersListener = registeredHeadersListener;
        assertNotNull(headersListener);

        // when:
        Response response = mock(Response.class);
        headersListener.onHeaders(response);

        // then:
        verify(scheduler).schedule(ArgumentMatchers.<Runnable> any(), anyLong(), any());
    }

    @Test
    public void whenTheSseStreamIsClosedWithATimeoutThenAReconnectIsScheduledAndTheListenersAreNotified()
            throws Exception {
        // given:
        setUpRunningConnection();

        // when:
        closeStream(new TimeoutException());

        // then:
        verify(getMockedScheduler(), times(2)).schedule(ArgumentMatchers.<Runnable> any(), anyLong(), any());
        verify(getMockedSseListener()).onConnectionError(ConnectionError.TIMEOUT, 0);
        verify(getMockedBackoffStrategy()).getSecondsUntilRetry(anyInt());
    }

    @Test
    public void whenTheSseStreamIsClosedDueToAJetty401ErrorThenAReconnectIsScheduledAndATokenRefreshIsRequested()
            throws Exception {
        // given:
        setUpRunningConnection();

        // when:
        closeStream(jetty401Exception());

        // then:
        verify(getMockedScheduler(), times(2)).schedule(ArgumentMatchers.<Runnable> any(), anyLong(), any());
        verify(getMockedScheduler()).schedule(ArgumentMatchers.<Runnable> any(), eq(10L), eq(TimeUnit.SECONDS));
        verify(getMockedSseListener()).onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
    }

    @Test
    public void whenTheSseStreamIsClosedWithADifferentExceptionThanATimeoutThenAReconnectIsScheduledAndTheListenersAreNotified()
            throws Exception {
        // given:
        setUpRunningConnection();

        // when:
        closeStream(new IllegalStateException());

        // then:
        verify(getMockedScheduler(), times(2)).schedule(ArgumentMatchers.<Runnable> any(), anyLong(), any());
        verify(getMockedSseListener()).onConnectionError(ConnectionError.SSE_STREAM_ENDED, 0);
        verify(getMockedBackoffStrategy()).getSecondsUntilRetry(anyInt());
    }

    @Test
    public void whenTheSseRequestCompletesWithoutResultThenAReconnectIsScheduledAndTheListenersAreNotified()
            throws Exception {
        // given:
        setUpRunningConnection();

        // when:
        Result result = mock(Result.class);
        getRegisteredCompleteListener().onComplete(result);

        // then:
        verify(getMockedScheduler(), times(2)).schedule(ArgumentMatchers.<Runnable> any(), anyLong(), any());
        verify(getMockedSseListener()).onConnectionError(ConnectionError.SSE_STREAM_ENDED, 0);
        verify(getMockedBackoffStrategy()).getSecondsUntilRetry(anyInt());
    }

    @Test
    public void whenTheSseRequestCompletesWithoutResponseThenAReconnectIsScheduledAndTheListenersAreNotified()
            throws Exception {
        // given:
        setUpRunningConnection();

        Result result = mock(Result.class);

        // when:
        getRegisteredCompleteListener().onComplete(result);

        // then:
        verify(getMockedScheduler(), times(2)).schedule(ArgumentMatchers.<Runnable> any(), anyLong(), any());
        verify(getMockedSseListener()).onConnectionError(ConnectionError.SSE_STREAM_ENDED, 0);
        verify(getMockedBackoffStrategy()).getSecondsUntilRetry(anyInt());
    }

    @Test
    public void whenTheSseRequestCompletesWithASuccessfulResponseThenAReconnectIsScheduledAndTheListenersAreNotified()
            throws Exception {
        // given:
        setUpRunningConnection();

        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(200);

        Result result = mock(Result.class);
        when(result.getResponse()).thenReturn(response);

        // when:
        getRegisteredCompleteListener().onComplete(result);

        // then:
        verify(getMockedScheduler(), times(2)).schedule(ArgumentMatchers.<Runnable> any(), anyLong(), any());
        verify(getMockedSseListener()).onConnectionError(ConnectionError.SSE_STREAM_ENDED, 0);
        verify(getMockedBackoffStrategy()).getSecondsUntilRetry(anyInt());
    }

    @Test
    public void whenTheSseRequestCompletesWithAnAuthorizationFailedResponseThenAReconnectIsScheduledAndTheListenersAreNotified()
            throws Exception {
        // given:
        setUpRunningConnection();

        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(401);

        Result result = mock(Result.class);
        when(result.getResponse()).thenReturn(response);

        // when:
        getRegisteredCompleteListener().onComplete(result);

        // then:
        verify(getMockedScheduler(), times(2)).schedule(ArgumentMatchers.<Runnable> any(), anyLong(), any());
        verify(getMockedScheduler()).schedule(ArgumentMatchers.<Runnable> any(), eq(10L), eq(TimeUnit.SECONDS));
        verify(getMockedSseListener()).onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
    }

    @Test
    public void whenTheSseRequestCompletesWithATooManyRequestsResponseWithoutRetryAfterHeaderThenAReconnectIsScheduledAccordingToTheBackoffStrategyAndTheListenersAreNotified()
            throws Exception {
        // given:
        setUpRunningConnection();

        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(429);
        when(response.getHeaders()).thenReturn(HttpFields.EMPTY);

        Result result = mock(Result.class);
        when(result.getResponse()).thenReturn(response);

        // when:
        getRegisteredCompleteListener().onComplete(result);

        // then:
        verify(getMockedScheduler(), times(2)).schedule(ArgumentMatchers.<Runnable> any(), anyLong(), any());
        verify(getMockedScheduler()).schedule(ArgumentMatchers.<Runnable> any(), eq(10L), eq(TimeUnit.SECONDS));
        verify(getMockedSseListener()).onConnectionError(ConnectionError.TOO_MANY_RERQUESTS, 0);
        verify(getMockedBackoffStrategy()).getSecondsUntilRetry(anyInt());
    }

    @Test
    public void whenTheSseRequestCompletesWithATooManyRequestsResponseWithRetryAfterHeaderThenAReconnectIsScheduledAndTheListenersAreNotified()
            throws Exception {
        // given:
        setUpRunningConnection();

        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(429);
        HttpFields.Mutable httpFields = HttpFields.build();
        httpFields.add("Retry-After", "3600");
        when(response.getHeaders()).thenReturn(httpFields);

        Result result = mock(Result.class);
        when(result.getResponse()).thenReturn(response);

        // when:
        getRegisteredCompleteListener().onComplete(result);

        // then:
        verify(getMockedScheduler()).schedule(ArgumentMatchers.<Runnable> any(), eq(3600L), eq(TimeUnit.SECONDS));
        verify(getMockedSseListener()).onConnectionError(ConnectionError.TOO_MANY_RERQUESTS, 0);
    }

    @Test
    public void whenTheSseRequestCompletesWithATooManyRequestsResponseWithRetryAfterHeaderWithTooLowValueThenAReconnectIsScheduledWithTheMinimumWaitTime()
            throws Exception {
        // given:
        setUpRunningConnection();

        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(429);
        HttpFields.Mutable httpFields = HttpFields.build();
        httpFields.add("Retry-After", "1");
        when(response.getHeaders()).thenReturn(httpFields);

        Result result = mock(Result.class);
        when(result.getResponse()).thenReturn(response);

        // when:
        getRegisteredCompleteListener().onComplete(result);

        // then:
        verify(getMockedScheduler()).schedule(ArgumentMatchers.<Runnable> any(), eq(5L), eq(TimeUnit.SECONDS));
        verify(getMockedSseListener()).onConnectionError(ConnectionError.TOO_MANY_RERQUESTS, 0);
    }

    @Test
    public void whenTheSseRequestCompletesWithATooManyRequestsResponseWithRetryAfterHeaderWithTooHighValueThenAReconnectIsScheduledWithTheMaximumWaitTime()
            throws Exception {
        // given:
        setUpRunningConnection();

        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(429);
        HttpFields.Mutable httpFields = HttpFields.build();
        httpFields.add("Retry-After", "3601");
        when(response.getHeaders()).thenReturn(httpFields);

        Result result = mock(Result.class);
        when(result.getResponse()).thenReturn(response);

        // when:
        getRegisteredCompleteListener().onComplete(result);

        // then:
        verify(getMockedScheduler()).schedule(ArgumentMatchers.<Runnable> any(), eq(3600L), eq(TimeUnit.SECONDS));
        verify(getMockedSseListener()).onConnectionError(ConnectionError.TOO_MANY_RERQUESTS, 0);
    }

    @Test
    public void whenTheSseRequestCompletesWithAnInternalServerErrorResponseThenAReconnectIsScheduledAndTheListenersAreNotified()
            throws Exception {
        // given:
        setUpRunningConnection();

        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(500);

        Result result = mock(Result.class);
        when(result.getResponse()).thenReturn(response);

        // when:
        getRegisteredCompleteListener().onComplete(result);

        // then:
        verify(getMockedScheduler(), times(2)).schedule(ArgumentMatchers.<Runnable> any(), anyLong(), any());
        verify(getMockedSseListener()).onConnectionError(ConnectionError.SERVER_ERROR, 0);
    }

    @Test
    public void whenTheSseRequestCompletesWithAnInternalServerErrorResponseMultipleTimesThenTheConnectionFailedCounterIsIncrementedEachTime()
            throws Exception {
        // given:
        setUpRunningConnection();

        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(500);

        Result result = mock(Result.class);
        when(result.getResponse()).thenReturn(response);

        // when:
        getRegisteredCompleteListener().onComplete(result);
        getRegisteredCompleteListener().onComplete(result);

        // then:
        verify(getMockedSseListener()).onConnectionError(ConnectionError.SERVER_ERROR, 0);
        verify(getMockedSseListener()).onConnectionError(ConnectionError.SERVER_ERROR, 1);
    }

    @Test
    public void whenTheSseRequestCompletesWithAnUnknownErrorResponseThenAReconnectIsScheduledAndTheListenersAreNotified()
            throws Exception {
        // given:
        setUpRunningConnection();

        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(600);

        Result result = mock(Result.class);
        when(result.getResponse()).thenReturn(response);

        // when:
        getRegisteredCompleteListener().onComplete(result);

        // then:
        verify(getMockedScheduler(), times(2)).schedule(ArgumentMatchers.<Runnable> any(), anyLong(), any());
        verify(getMockedSseListener()).onConnectionError(ConnectionError.OTHER_HTTP_ERROR, 0);
        verify(getMockedBackoffStrategy()).getSecondsUntilRetry(anyInt());
    }

    @Test
    public void whenAServerSentEventIsReceivedThenItIsForwardedToTheListenersAndTheFailedConnectionCounterIsReset()
            throws Exception {
        // given:
        Request request = mockRequest();
        SseRequestFactory sseRequestFactory = mockSseRequestFactory(request);
        ScheduledExecutorService scheduler = mockScheduler();

        BackoffStrategy backoffStrategy = mock(BackoffStrategy.class);
        when(backoffStrategy.getSecondsUntilRetry(anyInt())).thenReturn(10L);

        SseConnection sseConnection = new SseConnection(URL, sseRequestFactory, scheduler, backoffStrategy);
        SseListener sseListener = mock(SseListener.class);
        sseConnection.addSseListener(sseListener);
        setPrivate(sseConnection, "failedConnectionAttempts", 10);
        sseConnection.connect();

        HeadersListener headersListener = registeredHeadersListener;
        assertNotNull(headersListener);
        Response response = mock(Response.class);
        headersListener.onHeaders(response);

        ServerSentEvent serverSentEvent = new ServerSentEvent("ping", "ping");

        // when:
        invokePrivate(sseConnection, "onServerSentEvent", serverSentEvent);

        // then:
        verify(sseListener).onServerSentEvent(serverSentEvent);
        assertEquals(0, (int) getPrivate(sseConnection, "failedConnectionAttempts"));
    }

    @Test
    public void whenTheSseStreamIsDisconnectedThenTheRunningRequestIsAborted() throws Exception {
        // given:
        setUpRunningConnection();

        // when:
        getSseConnection().disconnect();

        // then:
        verify(getMockedRequest()).abort(any());
        assertNull(getPrivate(getSseConnection(), "sseRequest"));
    }

    @Test
    public void whenTheSseStreamIsDisconnectedThenTheConnectionIsClosedAndNoReconnectIsScheduledAndTheListenersAreNotNotified()
            throws Exception {
        // given:
        setUpRunningConnection();

        // when:
        getSseConnection().disconnect();
        closeStream(new MieleWebserviceDisconnectSseException());

        // then:
        verify(getMockedScheduler()).schedule(ArgumentMatchers.<Runnable> any(), anyLong(), any());
        verifyNoMoreInteractions(getMockedScheduler());
        verifyNoInteractions(getMockedSseListener());
    }

    @Test
    public void whenAPendingReconnectAttemptIsPerformedAfterTheSseConnectionWasDisconnectedThenTheConnectionIsNotRestored()
            throws Exception {
        // given:
        setUpRunningConnection();
        getSseConnection().disconnect();

        // when:
        invokePrivate(getSseConnection(), "connectInternal");

        // then:
        verify(getMockedScheduler()).schedule(ArgumentMatchers.<Runnable> any(), anyLong(), any());
        verifyNoMoreInteractions(getMockedScheduler());
        verifyNoInteractions(getMockedSseListener());
    }

    @Test
    public void whenTheSseConnectionIsConnectedMultipleTimesWithoutDisconnectingThenOnlyTheFirstConnectResultsInAnConnectionAttempt()
            throws Exception {
        // given:
        Request request = mockRequest();
        SseRequestFactory sseRequestFactory = mockSseRequestFactory(request);
        ScheduledExecutorService scheduler = mockScheduler();
        SseConnection sseConnection = new SseConnection(URL, sseRequestFactory, scheduler);
        sseConnection.connect();

        // when:
        sseConnection.connect();

        // then:
        verify(request, times(1)).onResponseHeaders(any());
    }

    @Test
    public void whenTheSseConnectionIsDisconnectedMultipleTimesWithoutConnectingAgainThenOnlyTheFirstDisconnectIsPerformed()
            throws Exception {
        // given:
        Request request = mockRequest();
        SseRequestFactory sseRequestFactory = mockSseRequestFactory(request);
        ScheduledExecutorService scheduler = mockScheduler();
        SseConnection sseConnection = new SseConnection(URL, sseRequestFactory, scheduler);
        sseConnection.connect();
        sseConnection.disconnect();

        // when:
        sseConnection.disconnect();

        // then:
        verify(request, times(1)).abort(any());
    }

    @Test
    public void whenAnAuthorizationFailureIsReportedByTheCompletePathThenExactlyOneReconnectIsScheduledWithinTheBackoffBounds()
            throws Exception {
        // given:
        setUpRunningConnection();

        // when:
        report(Report.AUTH_FROM_COMPLETE);

        // then:
        assertEquals(1, scheduledReconnects());
        verify(getMockedScheduler()).schedule(ArgumentMatchers.<Runnable> any(), eq(10L), eq(TimeUnit.SECONDS));
        verify(getMockedSseListener()).onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
    }

    @Test
    public void whenAnAuthorizationFailureIsReportedByTheStreamPathThenExactlyOneReconnectIsScheduledWithinTheBackoffBounds()
            throws Exception {
        // given:
        setUpRunningConnection();
        when(getMockedBackoffStrategy().getSecondsUntilRetry(anyInt())).thenReturn(1L);

        // when:
        report(Report.AUTH_FROM_STREAM);

        // then:
        assertEquals(1, scheduledReconnects());
        verify(getMockedScheduler()).schedule(ArgumentMatchers.<Runnable> any(), eq(5L), eq(TimeUnit.SECONDS));
        verify(getMockedSseListener()).onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
    }

    @ParameterizedTest
    @MethodSource("reportsOfOneAttempt")
    public void whenBothCallbacksOfOneAttemptReportAFailureThenExactlyOneReconnectIsScheduledAndOnlyOneAuthorizationFailureIsForwarded(
            Report first, Report second, int expectedForwardedReports) throws Exception {
        // given:
        setUpRunningConnection();

        // when:
        report(first);
        report(second);

        // then:
        assertEquals(1, scheduledReconnects());

        ArgumentCaptor<ConnectionError> errors = ArgumentCaptor.forClass(ConnectionError.class);
        ArgumentCaptor<Integer> counters = ArgumentCaptor.forClass(Integer.class);
        verify(getMockedSseListener(), times(expectedForwardedReports)).onConnectionError(errors.capture(),
                counters.capture());
        assertTrue(errors.getAllValues().stream().filter(e -> e == ConnectionError.AUTHORIZATION_FAILED).count() <= 1);
        // The counter grows with every forwarded report, a dropped duplicate does not change it.
        assertEquals(List.of(0, 1).subList(0, expectedForwardedReports), counters.getAllValues());
        assertEquals(expectedForwardedReports, (int) getPrivate(getSseConnection(), "failedConnectionAttempts"));
    }

    @Test
    public void whenANewAttemptStartsAfterAFailureThenItsFailureSchedulesAndForwardsAgain() throws Exception {
        // given:
        setUpRunningConnection();
        report(Report.AUTH_FROM_COMPLETE);
        lastScheduledReconnect().run();

        // when:
        report(Report.AUTH_FROM_COMPLETE);

        // then:
        assertEquals(2, scheduledReconnects());
        verify(getMockedSseListener()).onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
        verify(getMockedSseListener()).onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 1);
    }

    @Test
    public void whenAReportOfAnOldAttemptArrivesAfterANewAttemptStartedThenNoReconnectIsScheduledForIt()
            throws Exception {
        // given:
        setUpRunningConnection();
        CompleteListener oldCompleteListener = getRegisteredCompleteListener();
        long oldAttemptId = currentAttemptId();
        report(Report.AUTH_FROM_COMPLETE);
        lastScheduledReconnect().run();
        assertEquals(oldAttemptId + 1, currentAttemptId());
        report(Report.AUTH_FROM_COMPLETE);
        assertEquals(2, scheduledReconnects());

        // when: late duplicates of the first attempt
        report(Report.AUTH_FROM_STREAM, oldCompleteListener, oldAttemptId);
        report(Report.ENDED_FROM_STREAM, oldCompleteListener, oldAttemptId);

        // then: the late reports do not schedule again and the duplicate authorization failure is not forwarded
        assertEquals(2, scheduledReconnects());
        verify(getMockedSseListener(), times(2)).onConnectionError(eq(ConnectionError.AUTHORIZATION_FAILED), anyInt());
    }

    @Test
    public void whenFailuresAreReportedThenTheCounterGrowsPerForwardedReportAndIsResetByAnEvent() throws Exception {
        // given:
        setUpRunningConnection();
        report(Report.AUTH_FROM_COMPLETE);
        report(Report.ENDED_FROM_STREAM);
        assertEquals(2, (int) getPrivate(getSseConnection(), "failedConnectionAttempts"));
        lastScheduledReconnect().run();

        // when:
        invokePrivate(getSseConnection(), "onServerSentEvent", new ServerSentEvent("ping", "ping"));
        report(Report.AUTH_FROM_COMPLETE);

        // then: the first retry of a new round starts again with the first-failure delay
        assertEquals(1, (int) getPrivate(getSseConnection(), "failedConnectionAttempts"));
        verify(getMockedBackoffStrategy(), times(2)).getSecondsUntilRetry(0);
        verify(getMockedSseListener(), times(2)).onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
    }

    @Test
    public void whenTheConnectionIsDisconnectedAfterAnAuthorizationFailureThenThePendingReconnectDoesNotConnect()
            throws Exception {
        // given:
        setUpRunningConnection();
        report(Report.AUTH_FROM_COMPLETE);
        Runnable reconnect = lastScheduledReconnect();
        getSseConnection().disconnect();

        // when:
        reconnect.run();

        // then:
        verify(getMockedSseRequestFactory(), times(1)).createSseRequest(URL);
        verify(getMockedRequest(), times(1)).send(any());
    }

    @Test
    public void whenTheConnectionIsConnectedWhileARequestIsRunningThenNoSecondRequestIsStartedAndThePendingReconnectDoesNothing()
            throws Exception {
        // given:
        setUpRunningConnection();
        closeStream(jetty401Exception());
        Runnable reconnect = lastScheduledReconnect();

        // when:
        getSseConnection().connect();
        reconnect.run();

        // then:
        verify(getMockedSseRequestFactory(), times(1)).createSseRequest(URL);
        verify(getMockedRequest(), times(1)).send(any());
    }

    @Test
    public void whenAnAuthorizationFailureIsReportedWithTheDefaultBackoffThenTheFirstReconnectIsScheduledWithinTheFirstRetryBounds()
            throws Exception {
        // given:
        setUpRunningConnectionWithDefaultBackoff();

        // when:
        getRegisteredCompleteListener().onComplete(resultWithStatus(401));

        // then: minimum 5 s plus a jitter of at most one retry interval of 5 s
        List<Long> delays = scheduledReconnectDelays();
        assertEquals(1, delays.size());
        long delay = delays.get(0);
        assertTrue(delay >= 5 && delay <= 10, "first reconnect delay was " + delay);
    }

    @Test
    public void whenAuthorizationFailuresRepeatWithTheDefaultBackoffThenEveryReconnectDelayStaysWithinTheBackoffBounds()
            throws Exception {
        // given:
        setUpRunningConnectionWithDefaultBackoff();

        // when: enough consecutive failures for the exponential part to exceed the maximum
        for (int i = 0; i < 15; i++) {
            getRegisteredCompleteListener().onComplete(resultWithStatus(401));
            lastScheduledReconnect().run();
        }

        // then:
        List<Long> delays = scheduledReconnectDelays();
        assertEquals(15, delays.size());
        assertTrue(delays.stream().allMatch(delay -> delay >= 5 && delay <= 3600), "reconnect delays were " + delays);
    }
}
