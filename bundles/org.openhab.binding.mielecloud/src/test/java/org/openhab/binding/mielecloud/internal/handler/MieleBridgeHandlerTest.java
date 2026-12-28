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
package org.openhab.binding.mielecloud.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.openhab.binding.mielecloud.internal.MieleCloudBindingConstants;
import org.openhab.binding.mielecloud.internal.MieleCloudBindingConstants.I18NKeys;
import org.openhab.binding.mielecloud.internal.MieleCloudBindingTestConstants;
import org.openhab.binding.mielecloud.internal.auth.OAuthException;
import org.openhab.binding.mielecloud.internal.auth.OAuthTokenRefresher;
import org.openhab.binding.mielecloud.internal.auth.TransientOAuthException;
import org.openhab.binding.mielecloud.internal.util.ReflectionUtil;
import org.openhab.binding.mielecloud.internal.webservice.ConnectionError;
import org.openhab.binding.mielecloud.internal.webservice.MieleWebservice;
import org.openhab.binding.mielecloud.internal.webservice.language.CombiningLanguageProvider;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Tests how the {@link MieleBridgeHandler} reacts to authorization failures, token refresh results and dispose.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public class MieleBridgeHandlerTest {
    private static final String SERVICE_HANDLE = MieleCloudBindingTestConstants.SERVICE_HANDLE;
    private static final long RETRY_DELAY_SECONDS = 120;
    private static final Duration TASK_TIMEOUT = Duration.ofSeconds(10);

    @Nullable
    private MieleWebservice webservice;
    @Nullable
    private MieleWebservice replacementWebservice;
    @Nullable
    private OAuthTokenRefresher tokenRefresher;
    @Nullable
    private ThingHandlerCallback callback;
    @Nullable
    private MieleBridgeHandler handler;

    @BeforeEach
    @SuppressWarnings("unchecked")
    public void setUp() {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(
                new ThingUID(MieleCloudBindingConstants.THING_TYPE_BRIDGE, MieleCloudBindingTestConstants.BRIDGE_ID));
        when(bridge.getConfiguration()).thenReturn(new Configuration());
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);

        MieleWebservice webservice = mock(MieleWebservice.class);
        this.webservice = webservice;
        MieleWebservice replacementWebservice = mock(MieleWebservice.class);
        this.replacementWebservice = replacementWebservice;
        Function<ScheduledExecutorService, MieleWebservice> factory = mock(Function.class);
        when(factory.apply(any())).thenReturn(webservice, replacementWebservice);

        OAuthTokenRefresher tokenRefresher = mock(OAuthTokenRefresher.class);
        this.tokenRefresher = tokenRefresher;

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        this.callback = callback;

        MieleBridgeHandler handler = new MieleBridgeHandler(bridge, factory, tokenRefresher,
                mock(CombiningLanguageProvider.class));
        handler.setCallback(callback);
        this.handler = handler;
    }

    @AfterEach
    public void tearDown() {
        handler().dispose();
    }

    private MieleBridgeHandler handler() {
        return Objects.requireNonNull(handler);
    }

    private MieleWebservice webservice() {
        return Objects.requireNonNull(webservice);
    }

    private MieleWebservice replacementWebservice() {
        return Objects.requireNonNull(replacementWebservice);
    }

    private OAuthTokenRefresher tokenRefresher() {
        return Objects.requireNonNull(tokenRefresher);
    }

    private ThingHandlerCallback callback() {
        return Objects.requireNonNull(callback);
    }

    private void initializeAndClearInteractions() {
        handler().initialize();
        clearInvocations(webservice(), callback());
    }

    private void failRefresh(OAuthException exception) {
        doThrow(exception).when(tokenRefresher()).refreshToken(any());
    }

    private @Nullable ScheduledFuture<?> scheduledRetry() throws Exception {
        return ReflectionUtil.getPrivate(handler(), "tokenRefreshRetry");
    }

    private void runScheduledRetry() throws Exception {
        runScheduledRetryFor(webservice());
    }

    private void runScheduledRetryFor(MieleWebservice scheduledFor) throws Exception {
        ReflectionUtil.invokePrivate(handler(), "retryTokenRefresh", new Class<?>[] { MieleWebservice.class },
                scheduledFor);
    }

    /**
     * Schedules a retry whose token request re-initializes the handler and then ends with the given outcome, or
     * succeeds if the outcome is {@code null}.
     */
    private void scheduleRetryThatIsReinitializedDuringTheRefresh(@Nullable OAuthException outcome) throws Exception {
        initializeAndClearInteractions();
        failRefresh(new TransientOAuthException("Bad http response, http code 500"));
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
        Objects.requireNonNull(scheduledRetry()).cancel(false);
        doAnswer(invocation -> {
            reinitializeAndClearInteractions();
            if (outcome != null) {
                throw outcome;
            }
            return null;
        }).when(tokenRefresher()).refreshToken(any());
    }

    private void reinitializeAndClearInteractions() {
        handler().disposeWebservice();
        handler().initializeWebservice();
        clearInvocations(webservice(), replacementWebservice(), callback());
    }

    private ThingStatusInfo singleReportedStatus() {
        ArgumentCaptor<ThingStatusInfo> captor = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback()).statusUpdated(any(), captor.capture());
        return captor.getValue();
    }

    @Test
    public void whenTheRefreshFailsTemporarilyThenTheBridgeGoesOfflineAndARetryIsScheduled() throws Exception {
        // given:
        initializeAndClearInteractions();
        failRefresh(new TransientOAuthException("Bad http response, http code 500"));

        // when:
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);

        // then:
        ThingStatusInfo status = singleReportedStatus();
        assertEquals(ThingStatus.OFFLINE, status.getStatus());
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, status.getStatusDetail());
        assertEquals(I18NKeys.BRIDGE_STATUS_DESCRIPTION_TRANSIENT_HTTP_ERROR, status.getDescription());
        verify(webservice(), never()).disconnectSse();
        verify(webservice(), never()).connectSse();

        ScheduledFuture<?> retry = Objects.requireNonNull(scheduledRetry());
        long delay = retry.getDelay(TimeUnit.SECONDS);
        assertTrue(delay > RETRY_DELAY_SECONDS - 10 && delay <= RETRY_DELAY_SECONDS, "delay was " + delay);
    }

    @Test
    public void whenAnAuthorizationFailureIsReportedWhileARetryIsScheduledThenNoFurtherRefreshIsRequested()
            throws Exception {
        // given:
        initializeAndClearInteractions();
        failRefresh(new TransientOAuthException("Bad http response, http code 500"));
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
        ScheduledFuture<?> retry = scheduledRetry();

        // when:
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);

        // then:
        verify(tokenRefresher(), times(1)).refreshToken(any());
        assertSame(retry, scheduledRetry());
    }

    @Test
    public void whenTheScheduledRetrySucceedsThenTheSseConnectionIsRestartedAndNoFurtherRetryIsScheduled()
            throws Exception {
        // given:
        initializeAndClearInteractions();
        failRefresh(new TransientOAuthException("Bad http response, http code 500"));
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
        doNothing().when(tokenRefresher()).refreshToken(any());

        // when:
        runScheduledRetry();

        // then:
        verify(tokenRefresher(), times(2)).refreshToken(any());
        verify(webservice()).connectSse();
        assertNull(scheduledRetry());
    }

    @Test
    public void whenTheScheduledRetryFailsTemporarilyAgainThenAnotherRetryIsScheduled() throws Exception {
        // given:
        initializeAndClearInteractions();
        failRefresh(new TransientOAuthException("Bad http response, http code 500"));
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
        ScheduledFuture<?> firstRetry = Objects.requireNonNull(scheduledRetry());
        firstRetry.cancel(false);

        // when:
        runScheduledRetry();

        // then:
        verify(tokenRefresher(), times(2)).refreshToken(any());
        ScheduledFuture<?> secondRetry = scheduledRetry();
        assertNotNull(secondRetry);
        assertNotSame(firstRetry, secondRetry);
    }

    @Test
    public void whenTheHandlerIsDisposedWhileARetryIsScheduledThenTheRetryIsCancelled() throws Exception {
        // given:
        initializeAndClearInteractions();
        failRefresh(new TransientOAuthException("Bad http response, http code 500"));
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
        ScheduledFuture<?> retry = Objects.requireNonNull(scheduledRetry());

        // when:
        handler().dispose();

        // then:
        assertTrue(retry.isCancelled());
        assertNull(scheduledRetry());
    }

    @Test
    public void whenTheRefreshFailsTemporarilyAfterDisposeThenNoRetryIsScheduled() throws Exception {
        // given:
        initializeAndClearInteractions();
        handler().dispose();
        failRefresh(new TransientOAuthException("Bad http response, http code 500"));

        // when:
        runScheduledRetry();

        // then:
        assertNull(scheduledRetry());
    }

    @Test
    public void whenTheHandlerIsReinitializedWhileTheRetryIsRejectedThenTheReplacementWebserviceIsNotAffected()
            throws Exception {
        // given:
        scheduleRetryThatIsReinitializedDuringTheRefresh(
                new OAuthException("Miele cloud service returned an illegal response"));

        // when:
        runScheduledRetry();

        // then:
        verify(replacementWebservice(), never()).disconnectSse();
        verify(callback(), never()).statusUpdated(any(), any());
        assertNull(scheduledRetry());
    }

    @Test
    public void whenTheHandlerIsReinitializedWhileTheRetryFailsTemporarilyThenNoStatusIsReportedAndNoRetryIsScheduled()
            throws Exception {
        // given:
        scheduleRetryThatIsReinitializedDuringTheRefresh(
                new TransientOAuthException("Bad http response, http code 500"));

        // when:
        runScheduledRetry();

        // then:
        verify(replacementWebservice(), never()).disconnectSse();
        verify(callback(), never()).statusUpdated(any(), any());
        assertNull(scheduledRetry());
    }

    @Test
    public void whenTheHandlerIsReinitializedWhileTheRetrySucceedsThenTheDisposedWebserviceIsNotReconnected()
            throws Exception {
        // given:
        scheduleRetryThatIsReinitializedDuringTheRefresh(null);

        // when:
        runScheduledRetry();

        // then:
        verify(webservice(), never()).connectSse();
        verify(replacementWebservice(), never()).connectSse();
        verify(callback(), never()).statusUpdated(any(), any());
    }

    @Test
    public void whenARetryOfADisposedWebserviceStartsAfterReinitializationThenItDoesNothingAndKeepsTheNewRetry()
            throws Exception {
        // given:
        initializeAndClearInteractions();
        failRefresh(new TransientOAuthException("Bad http response, http code 500"));
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
        reinitializeAndClearInteractions();
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
        ScheduledFuture<?> replacementRetry = Objects.requireNonNull(scheduledRetry());
        clearInvocations(tokenRefresher(), replacementWebservice(), callback());

        // when:
        runScheduledRetryFor(webservice());

        // then:
        verify(tokenRefresher(), never()).refreshToken(any());
        verifyNoInteractions(replacementWebservice());
        verify(callback(), never()).statusUpdated(any(), any());
        assertSame(replacementRetry, scheduledRetry());
    }

    @Test
    public void whenTheRefreshIsRejectedThenTheSseConnectionIsDisconnectedAndAConfigurationErrorIsReported()
            throws Exception {
        // given:
        initializeAndClearInteractions();
        failRefresh(new OAuthException("Miele cloud service returned an illegal response"));

        // when:
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);

        // then:
        verify(webservice()).disconnectSse();
        ThingStatusInfo status = singleReportedStatus();
        assertEquals(ThingStatus.OFFLINE, status.getStatus());
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, status.getStatusDetail());
        assertEquals(I18NKeys.BRIDGE_STATUS_DESCRIPTION_ACCESS_TOKEN_REFRESH_FAILED, status.getDescription());
        assertNull(scheduledRetry());
    }

    @Test
    public void whenTheCredentialsAreMissingThenTheSseConnectionIsDisconnectedAndAConfigurationErrorIsReportedWithoutRetry()
            throws Exception {
        // given:
        initializeAndClearInteractions();
        failRefresh(new OAuthException("No refresh token is available. Please authorize the account again."));

        // when:
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);

        // then:
        verify(webservice()).disconnectSse();
        verify(webservice(), never()).connectSse();
        verify(tokenRefresher()).refreshToken(any());
        ThingStatusInfo status = singleReportedStatus();
        assertEquals(ThingStatus.OFFLINE, status.getStatus());
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, status.getStatusDetail());
        assertEquals(I18NKeys.BRIDGE_STATUS_DESCRIPTION_ACCESS_TOKEN_REFRESH_FAILED, status.getDescription());
        assertNull(scheduledRetry());
    }

    @Test
    public void whenTheRefreshSucceedsThenTheSseConnectionIsRestarted() throws Exception {
        // given:
        initializeAndClearInteractions();

        // when:
        handler().onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);

        // then:
        verify(tokenRefresher()).refreshToken(any());
        verify(webservice()).connectSse();
        verify(webservice(), never()).disconnectSse();
        verify(callback(), never()).statusUpdated(any(), any());
        assertNull(scheduledRetry());
    }

    @Test
    public void whenANewAccessTokenIsDeliveredThenItIsSetAndTheSseConnectionIsStarted() {
        // given:
        initializeAndClearInteractions();

        // when:
        handler().onNewAccessToken("DE_token");

        // then:
        verify(webservice()).setAccessToken("DE_token");
        verify(webservice()).connectSse();
    }

    @Test
    public void whenTheHandlerIsDisposedThenTheSseConnectionIsDisconnectedAndTheRefreshListenerIsRemoved() {
        // given:
        initializeAndClearInteractions();

        // when:
        handler().dispose();

        // then:
        verify(webservice()).disconnectSse();
        verify(webservice()).removeConnectionStatusListener(handler());
        verify(tokenRefresher()).unsetRefreshListener(SERVICE_HANDLE);
        verify(tokenRefresher(), never()).refreshToken(any());
    }

    @Test
    public void whenANonAuthorizationErrorIsReportedThenNoRefreshIsRequested() {
        // given:
        initializeAndClearInteractions();

        // when:
        handler().onConnectionError(ConnectionError.SSE_STREAM_ENDED, 7);

        // then:
        verify(tokenRefresher(), never()).refreshToken(any());
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, singleReportedStatus().getStatusDetail());
    }

    @Test
    public void whenTheHandlerIsDisposedBeforeTheLogoutRunsThenTheWebserviceIsStillLoggedOutBeforeItIsClosed()
            throws Exception {
        // given:
        Queue<Runnable> queuedTasks = queueSchedulerTasks();
        initializeAndClearInteractions();

        // when: the thing is removed and disposed before the queued logout runs
        handler().handleRemoval();
        handler().dispose();
        runQueuedTasks(queuedTasks);

        // then:
        InOrder inOrder = inOrder(webservice());
        inOrder.verify(webservice()).logout();
        inOrder.verify(webservice()).close();
    }

    @Test
    public void whenTheThingIsRemovedBeforeAReplacedWebserviceIsClosedThenBothWebservicesAreClosed() throws Exception {
        // given: a reauthorization whose close of the old webservice is still queued
        Queue<Runnable> queuedTasks = queueSchedulerTasks();
        initializeAndClearInteractions();
        reinitializeAndClearInteractions();

        // when:
        handler().handleRemoval();
        handler().dispose();
        runQueuedTasks(queuedTasks);

        // then:
        verify(webservice(), never()).logout();
        verify(webservice()).close();
        InOrder inOrder = inOrder(replacementWebservice());
        inOrder.verify(replacementWebservice()).logout();
        inOrder.verify(replacementWebservice()).close();
    }

    @Test
    public void whenTheLogoutIsStillRunningThenTheWebserviceIsNotClosedYet() throws Exception {
        // given:
        Queue<Runnable> queuedTasks = queueSchedulerTasks();
        initializeAndClearInteractions();
        AtomicBoolean closedDuringLogout = runQueuedTasksDuringLogout(queuedTasks);

        // when:
        handler().handleRemoval();
        handler().dispose();
        runQueuedTasks(queuedTasks);

        // then:
        verify(webservice()).logout();
        verify(webservice()).close();
        assertFalse(closedDuringLogout.get());
    }

    @Test
    public void whenTheRemovalIsRequestedTwiceThenTheWebserviceIsNotClosedDuringTheFirstLogout() throws Exception {
        // given:
        Queue<Runnable> queuedTasks = queueSchedulerTasks();
        initializeAndClearInteractions();
        AtomicBoolean closedDuringLogout = runQueuedTasksDuringLogout(queuedTasks);

        // when:
        handler().handleRemoval();
        handler().handleRemoval();
        handler().dispose();
        runQueuedTasks(queuedTasks);

        // then:
        verify(webservice()).logout();
        verify(webservice()).close();
        assertFalse(closedDuringLogout.get());
    }

    @Test
    public void whenTheThingIsRemovedAgainAfterAReinitializationThenTheNewWebserviceIsLoggedOutAsWell()
            throws Exception {
        // given:
        Queue<Runnable> queuedTasks = queueSchedulerTasks();
        initializeAndClearInteractions();
        handler().handleRemoval();
        handler().dispose();
        handler().initialize();

        // when:
        handler().handleRemoval();
        handler().dispose();
        runQueuedTasks(queuedTasks);

        // then:
        verify(webservice()).logout();
        InOrder inOrder = inOrder(replacementWebservice());
        inOrder.verify(replacementWebservice()).logout();
        inOrder.verify(replacementWebservice()).close();
    }

    @Test
    public void whenTheLogoutFailsThenTheWebserviceIsStillClosed() throws Exception {
        // given:
        Queue<Runnable> queuedTasks = queueSchedulerTasks();
        initializeAndClearInteractions();
        doThrow(new IllegalStateException("Logout failed")).when(webservice()).logout();

        // when:
        handler().handleRemoval();
        handler().dispose();
        runQueuedTasks(queuedTasks);

        // then:
        verify(webservice()).logout();
        verify(webservice()).close();
    }

    /**
     * Replaces the scheduler of the handler with one that only collects the submitted tasks.
     */
    private Queue<Runnable> queueSchedulerTasks() throws Exception {
        Queue<Runnable> queuedTasks = new ConcurrentLinkedQueue<>();
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        doAnswer(invocation -> queuedTasks.add(invocation.getArgument(0))).when(scheduler).execute(any());
        when(scheduler.submit(any(Runnable.class))).thenAnswer(invocation -> {
            queuedTasks.add(invocation.getArgument(0));
            return null;
        });
        ReflectionUtil.setPrivate(handler(), "scheduler", scheduler);
        return queuedTasks;
    }

    /**
     * Runs all other queued tasks while a logout is in progress, like further scheduler threads would do.
     *
     * @return whether the webservice was closed while a logout was in progress.
     */
    private AtomicBoolean runQueuedTasksDuringLogout(Queue<Runnable> queuedTasks) throws Exception {
        AtomicInteger runningLogouts = new AtomicInteger();
        AtomicBoolean closedDuringLogout = new AtomicBoolean();
        doAnswer(invocation -> {
            runningLogouts.incrementAndGet();
            runQueuedTasks(queuedTasks);
            runningLogouts.decrementAndGet();
            return null;
        }).when(webservice()).logout();
        doAnswer(invocation -> {
            if (runningLogouts.get() > 0) {
                closedDuringLogout.set(true);
            }
            return null;
        }).when(webservice()).close();
        return closedDuringLogout;
    }

    /**
     * Runs the queued tasks one after the other like a scheduler with a single thread, including tasks that are queued
     * meanwhile.
     */
    private void runQueuedTasks(Queue<Runnable> queuedTasks) {
        assertTimeoutPreemptively(TASK_TIMEOUT, () -> {
            Runnable task = queuedTasks.poll();
            while (task != null) {
                task.run();
                task = queuedTasks.poll();
            }
        });
    }
}
