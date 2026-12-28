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
package org.openhab.binding.ipcamera.internal.handler;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.concurrent.ScheduledFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.ipcamera.internal.GroupTracker;
import org.openhab.binding.ipcamera.internal.IpCameraBindingConstants;
import org.openhab.binding.ipcamera.internal.IpCameraDynamicStateDescriptionProvider;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.io.rest.auth.AuthFilter;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.ops4j.pax.web.service.http.HttpService;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpVersion;

/**
 * Tests for the disposed handler guards and the Reolink login retry handling in {@link IpCameraHandler}.
 *
 * @author Simmon Yau - Initial contribution
 */
@NonNullByDefault
public class IpCameraHandlerTest {

    /** Mirrors the retry delay used by the handler. */
    private static final long LOGIN_RETRY_DELAY_MS = 60_000L;
    /** A shortened URL keeps the request off the network. */
    private static final String SHORTENED_URL = ":80/snapshot.jpg";

    /**
     * A command that arrives after the handler was disposed must be dropped instead of being sent to the event loop
     * group that {@link IpCameraHandler#dispose()} shut down.
     */
    @Test
    void sendHttpRequestIsDroppedAfterDispose() {
        IpCameraHandler handler = spy(newHandler());
        try {
            handler.initialize();
            handler.dispose();

            assertDoesNotThrow(() -> handler.sendHttpRequest("GET", SHORTENED_URL, null));

            // The request has to be dropped before the handler does any work for it.
            verify(handler, never()).getPortFromShortenedUrl(anyString());
            verify(handler, never()).getTinyUrl(anyString());
        } finally {
            handler.dispose();
        }
    }

    /**
     * A shutdown request issued after the handler was disposed must pass the entry guard, so that the connection it
     * started can still be written to the camera by the completion callback instead of being dropped upfront.
     */
    @Test
    void shutdownRequestIsNotDroppedByEntryGuardAfterDispose() {
        IpCameraHandler handler = spy(newHandler());
        try {
            handler.initialize();
            handler.dispose();

            // Call the overload directly: sendHttpPOST() builds the User-Agent from the OSGi bundle, which is
            // unavailable in a plain unit test.
            assertDoesNotThrow(() -> handler.sendHttpRequest("POST", SHORTENED_URL, null, true));

            verify(handler).getPortFromShortenedUrl(SHORTENED_URL);
            verify(handler).getTinyUrl(SHORTENED_URL);
        } finally {
            handler.dispose();
        }
    }

    /**
     * A bad login response is retried a limited number of times before the failure is reported as a configuration
     * error, so a camera that is still rebooting does not leave the thing in a configuration error state.
     */
    @Test
    void reolinkLoginIsRetriedBeforeReportingConfigurationError() {
        IpCameraHandler handler = newSpyHandler();
        try {
            handler.reolinkLoginFailed();
            handler.reolinkLoginFailed();
            handler.reolinkLoginFailed();

            verify(handler, times(3)).scheduleTask(any(Runnable.class), eq(LOGIN_RETRY_DELAY_MS));
            verify(handler, never()).cameraConfigError(anyString());

            handler.reolinkLoginFailed();

            verify(handler, times(3)).scheduleTask(any(Runnable.class), eq(LOGIN_RETRY_DELAY_MS));
            verify(handler).cameraConfigError(anyString());
        } finally {
            handler.dispose();
        }
    }

    /** A successful login resets the retry counter, so later bad responses are retried again from the start. */
    @Test
    void reolinkLoginSucceededResetsRetryCounter() {
        IpCameraHandler handler = newSpyHandler();
        try {
            handler.reolinkLoginFailed();
            handler.reolinkLoginFailed();
            handler.reolinkLoginSucceeded();
            handler.reolinkLoginFailed();
            handler.reolinkLoginFailed();

            verify(handler, times(4)).scheduleTask(any(Runnable.class), eq(LOGIN_RETRY_DELAY_MS));
            verify(handler, never()).cameraConfigError(anyString());
        } finally {
            handler.dispose();
        }
    }

    /** A disposed handler must not schedule a login retry or report a configuration error anymore. */
    @Test
    void reolinkLoginIsIgnoredAfterDispose() {
        IpCameraHandler handler = newSpyHandler();
        try {
            handler.dispose();

            handler.reolinkLoginFailed();
            handler.reolinkLoginFailed();

            verify(handler, never()).scheduleTask(any(Runnable.class), anyLong());
            verify(handler, never()).cameraConfigError(anyString());
        } finally {
            handler.dispose();
        }
    }

    /**
     * A "please login first" reply must not queue a second login while a retry is pending already, so that a camera
     * that is still rebooting gets its spaced retries instead of several queued logins consuming the failure budget
     * of {@link IpCameraHandler#reolinkLoginFailed()}.
     */
    @Test
    void reolinkTokenRejectedDoesNotQueueSecondLoginWhileRetryPending() {
        IpCameraHandler handler = newSpyHandler();
        ScheduledFuture<?> pendingRetry = mock(ScheduledFuture.class);
        when(pendingRetry.isDone()).thenReturn(false);
        doReturn(pendingRetry).when(handler).scheduleTask(any(Runnable.class), anyLong());
        try {
            handler.reolinkLoginFailed();
            handler.reolinkTokenRejected();

            verify(handler, times(1)).scheduleTask(any(Runnable.class), anyLong());
            verify(handler, never()).cameraConfigError(anyString());
        } finally {
            handler.dispose();
        }
    }

    /** A pending login retry is cancelled when the login succeeds, so it cannot fire right after a good token. */
    @Test
    void reolinkLoginRetryIsCancelledWhenLoginSucceeds() {
        IpCameraHandler handler = newSpyHandler();
        ScheduledFuture<?> retry = mock(ScheduledFuture.class);
        doReturn(retry).when(handler).scheduleTask(any(Runnable.class), anyLong());
        try {
            handler.reolinkLoginFailed();

            handler.reolinkLoginSucceeded();

            verify(retry).cancel(false);
        } finally {
            handler.dispose();
        }
    }

    /**
     * A pending login retry is cancelled on dispose, so that a configuration update that disposes and re-initializes
     * the handler cannot let the old task send a login with the new configuration.
     */
    @Test
    void reolinkLoginRetryIsCancelledOnDispose() {
        IpCameraHandler handler = newSpyHandler();
        ScheduledFuture<?> retry = mock(ScheduledFuture.class);
        doReturn(retry).when(handler).scheduleTask(any(Runnable.class), anyLong());
        try {
            handler.reolinkLoginFailed();

            handler.dispose();

            verify(retry).cancel(false);
        } finally {
            handler.dispose();
        }
    }

    /**
     * A pending login retry is cancelled on (re)initialization, so that it cannot fire against the new configuration
     * and event loop installed by initialize().
     */
    @Test
    void reolinkLoginRetryIsCancelledOnInitialize() {
        IpCameraHandler handler = newSpyHandler();
        ScheduledFuture<?> retry = mock(ScheduledFuture.class);
        doReturn(retry).when(handler).scheduleTask(any(Runnable.class), anyLong());
        try {
            handler.reolinkLoginFailed();

            handler.initialize();

            verify(retry).cancel(false);
        } finally {
            handler.dispose();
        }
    }

    /** A retry scheduled by the previous initialization must not send a login once the handler was disposed. */
    @Test
    void scheduledRetryDoesNotLoginAfterDispose() {
        IpCameraHandler handler = newSpyHandler();
        ArgumentCaptor<Runnable> retryCaptor = ArgumentCaptor.forClass(Runnable.class);
        doReturn(mock(ScheduledFuture.class)).when(handler).scheduleTask(retryCaptor.capture(), anyLong());
        doNothing().when(handler).sendHttpPOST(anyString(), anyString());
        try {
            handler.reolinkLoginFailed();
            retryCaptor.getValue().run();

            verify(handler, times(1)).sendHttpPOST(anyString(), anyString());

            handler.dispose();
            retryCaptor.getValue().run();

            verify(handler, times(1)).sendHttpPOST(anyString(), anyString());
        } finally {
            handler.dispose();
        }
    }

    /** A retry scheduled by the previous initialization must not send a login once the handler was re-initialized. */
    @Test
    void scheduledRetryDoesNotLoginAfterInitialize() {
        IpCameraHandler handler = newSpyHandler();
        ArgumentCaptor<Runnable> retryCaptor = ArgumentCaptor.forClass(Runnable.class);
        doReturn(mock(ScheduledFuture.class)).when(handler).scheduleTask(retryCaptor.capture(), anyLong());
        doNothing().when(handler).sendHttpPOST(anyString(), anyString());
        try {
            handler.reolinkLoginFailed();
            retryCaptor.getValue().run();

            verify(handler, times(1)).sendHttpPOST(anyString(), anyString());

            handler.initialize();
            retryCaptor.getValue().run();

            verify(handler, times(1)).sendHttpPOST(anyString(), anyString());
        } finally {
            handler.dispose();
        }
    }

    /**
     * Disposing a Reolink handler has to release the token that is still in use as a shutdown request, so that the
     * request is not dropped by the disposing guard even though it completes after dispose() set the flag.
     */
    @Test
    void disposeReleasesTheReolinkToken() {
        IpCameraHandler handler = spy(newHandler(IpCameraBindingConstants.THING_TYPE_REOLINK));
        doNothing().when(handler).sendHttpPOST(anyString(), anyString(), anyBoolean());
        handler.reolinkAuth = "&token=test-token";
        try {
            handler.dispose();

            verify(handler).sendHttpPOST("/api.cgi?cmd=Logout&token=test-token", "[{\"cmd\":\"Logout\",\"param\":{}}]",
                    true);
        } finally {
            handler.dispose();
        }
    }

    /**
     * The Logout request that releases the token is issued before dispose() marks the handler as disposed, but the
     * connection completes later, so it must still be written to the camera instead of being dropped by the disposing
     * guard.
     */
    @Test
    void logoutRequestIsWrittenEvenWhenDisposeCompletedFirst() {
        IpCameraHandler handler = spy(newHandler(IpCameraBindingConstants.THING_TYPE_REOLINK));
        ChannelFuture future = mock(ChannelFuture.class);
        Channel channel = mock(Channel.class);
        ChannelFuture written = mock(ChannelFuture.class);
        when(future.isSuccess()).thenReturn(true);
        when(future.channel()).thenReturn(channel);
        when(channel.writeAndFlush(any(FullHttpRequest.class))).thenReturn(written);
        FullHttpRequest request = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.POST,
                "/api.cgi?cmd=Logout&token=test-token");
        try {
            handler.dispose(); // disposing = true, the state the connection callback sees when it completes late

            handler.handleConnectionComplete(future, request, "POST", "/api.cgi?cmd=Logout&token=test-token",
                    "/api.cgi?cmd=Logout&token=test-token", true);

            verify(channel).writeAndFlush(request);
            verify(written).addListener(ChannelFutureListener.CLOSE);
            verify(channel, never()).close();
            verify(handler, never()).cameraCommunicationError(anyString());
        } finally {
            handler.dispose();
        }
    }

    /** A request that completes after dispose() is still dropped, so that only shutdown requests pass the guard. */
    @Test
    void requestCompletingAfterDisposeIsStillDropped() {
        IpCameraHandler handler = spy(newHandler());
        ChannelFuture future = mock(ChannelFuture.class);
        Channel channel = mock(Channel.class);
        when(future.channel()).thenReturn(channel);
        FullHttpRequest request = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/snapshot.jpg");
        try {
            handler.dispose();

            handler.handleConnectionComplete(future, request, "GET", "/snapshot.jpg", "/snapshot.jpg", false);

            verify(channel).close();
            verify(channel, never()).writeAndFlush(any(FullHttpRequest.class));
            verify(handler, never()).cameraCommunicationError(anyString());
        } finally {
            handler.dispose();
        }
    }

    /** A spy whose scheduling and error reporting are stubbed so no camera request or status update is sent. */
    private IpCameraHandler newSpyHandler() {
        IpCameraHandler handler = spy(newHandler());
        doReturn(null).when(handler).scheduleTask(any(Runnable.class), anyLong());
        doNothing().when(handler).cameraConfigError(anyString());
        return handler;
    }

    private IpCameraHandler newHandler() {
        return newHandler(IpCameraBindingConstants.THING_TYPE_GENERIC);
    }

    private IpCameraHandler newHandler(ThingTypeUID thingTypeUID) {
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID(thingTypeUID, "testCamera"));
        when(thing.getThingTypeUID()).thenReturn(thingTypeUID);
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("ffmpegOutput", "/tmp/ipcamera-test")));
        return new IpCameraHandler(thing, "127.0.0.1", new GroupTracker(),
                mock(IpCameraDynamicStateDescriptionProvider.class), mock(HttpService.class), mock(AuthFilter.class));
    }
}
