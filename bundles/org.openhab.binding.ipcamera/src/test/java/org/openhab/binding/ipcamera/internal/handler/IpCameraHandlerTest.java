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
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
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
 * @author Simmon Yau - Initial contribution
 */
@NonNullByDefault
public class IpCameraHandlerTest {

    private static final long LOGIN_RETRY_DELAY_MS = 60_000L;
    private static final String SHORTENED_URL = ":80/snapshot.jpg";

    private IpCameraHandler handler = newHandler();

    @AfterEach
    void disposeHandler() {
        handler.dispose();
    }

    @Test
    void sendHttpRequestIsDroppedAfterDispose() {
        handler = spy(newHandler());
        handler.initialize();
        handler.dispose();

        assertDoesNotThrow(() -> handler.sendHttpRequest("GET", SHORTENED_URL, null));

        verify(handler, never()).getPortFromShortenedUrl(anyString());
        verify(handler, never()).getTinyUrl(anyString());
    }

    @Test
    void shutdownRequestIsNotDroppedByEntryGuardAfterDispose() {
        handler = spy(newHandler());
        handler.initialize();
        handler.dispose();

        // sendHttpPOST() needs the OSGi bundle for the User-Agent header.
        assertDoesNotThrow(() -> handler.sendHttpRequest("POST", SHORTENED_URL, null, true));

        verify(handler).getPortFromShortenedUrl(SHORTENED_URL);
        verify(handler).getTinyUrl(SHORTENED_URL);
    }

    @Test
    void reolinkLoginIsRetriedBeforeReportingConfigurationError() {
        handler = retryHandler();

        handler.reolinkLoginFailed();
        handler.reolinkLoginFailed();
        handler.reolinkLoginFailed();

        verify(handler, times(3)).scheduleTask(any(Runnable.class), eq(LOGIN_RETRY_DELAY_MS));
        verify(handler, never()).cameraConfigError(anyString());

        handler.reolinkLoginFailed();

        verify(handler, times(3)).scheduleTask(any(Runnable.class), eq(LOGIN_RETRY_DELAY_MS));
        verify(handler).cameraConfigError(anyString());
    }

    @Test
    void reolinkLoginSucceededResetsRetryCounter() {
        handler = retryHandler();

        handler.reolinkLoginFailed();
        handler.reolinkLoginFailed();
        handler.reolinkLoginSucceeded();
        handler.reolinkLoginFailed();
        handler.reolinkLoginFailed();

        verify(handler, times(4)).scheduleTask(any(Runnable.class), eq(LOGIN_RETRY_DELAY_MS));
        verify(handler, never()).cameraConfigError(anyString());
    }

    @Test
    void reolinkLoginIsIgnoredAfterDispose() {
        handler = retryHandler();
        handler.dispose();

        handler.reolinkLoginFailed();
        handler.reolinkLoginFailed();

        verify(handler, never()).scheduleTask(any(Runnable.class), anyLong());
        verify(handler, never()).cameraConfigError(anyString());
    }

    @Test
    void reolinkTokenRejectedDoesNotQueueSecondLoginWhileRetryPending() {
        handler = retryHandler();
        pendingRetry(handler);

        handler.reolinkTokenRejected();

        verify(handler, times(1)).scheduleTask(any(Runnable.class), anyLong());
        verify(handler, never()).cameraConfigError(anyString());
    }

    @Test
    void reolinkLoginRetryIsCancelledWhenLoginSucceeds() {
        handler = retryHandler();
        ScheduledFuture<?> retry = pendingRetry(handler);

        handler.reolinkLoginSucceeded();

        verify(retry).cancel(false);
    }

    @Test
    void reolinkLoginRetryIsCancelledOnDispose() {
        handler = retryHandler();
        ScheduledFuture<?> retry = pendingRetry(handler);

        handler.dispose();

        verify(retry).cancel(false);
    }

    @Test
    void reolinkLoginRetryIsCancelledOnInitialize() {
        handler = retryHandler();
        ScheduledFuture<?> retry = pendingRetry(handler);

        handler.initialize();

        verify(retry).cancel(false);
    }

    @Test
    void scheduledRetryDoesNotLoginAfterDispose() {
        assertStaleAfter(IpCameraHandler::dispose);
    }

    @Test
    void scheduledRetryDoesNotLoginAfterInitialize() {
        assertStaleAfter(IpCameraHandler::initialize);
    }

    @Test
    void disposeReleasesTheReolinkToken() {
        handler = spy(newHandler(IpCameraBindingConstants.THING_TYPE_REOLINK));
        doNothing().when(handler).sendHttpPOST(anyString(), anyString(), anyBoolean());
        handler.reolinkAuth = "&token=test-token";

        handler.dispose();

        verify(handler).sendHttpPOST("/api.cgi?cmd=Logout&token=test-token", "[{\"cmd\":\"Logout\",\"param\":{}}]",
                true);
    }

    @Test
    void logoutRequestIsWrittenEvenWhenDisposeCompletedFirst() {
        handler = spy(newHandler(IpCameraBindingConstants.THING_TYPE_REOLINK));
        ChannelFuture future = mock(ChannelFuture.class);
        Channel channel = mock(Channel.class);
        ChannelFuture written = mock(ChannelFuture.class);
        when(future.isSuccess()).thenReturn(true);
        when(future.channel()).thenReturn(channel);
        when(channel.writeAndFlush(any(FullHttpRequest.class))).thenReturn(written);
        FullHttpRequest request = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.POST,
                "/api.cgi?cmd=Logout&token=test-token");

        handler.dispose();

        handler.handleConnectionComplete(future, request, "POST", "/api.cgi?cmd=Logout&token=test-token",
                "/api.cgi?cmd=Logout&token=test-token", true);

        verify(channel).writeAndFlush(request);
        verify(written).addListener(ChannelFutureListener.CLOSE);
        verify(channel, never()).close();
        verify(handler, never()).cameraCommunicationError(anyString());
    }

    @Test
    void requestCompletingAfterDisposeIsStillDropped() {
        handler = spy(newHandler());
        ChannelFuture future = mock(ChannelFuture.class);
        Channel channel = mock(Channel.class);
        when(future.channel()).thenReturn(channel);
        FullHttpRequest request = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/snapshot.jpg");

        handler.dispose();

        handler.handleConnectionComplete(future, request, "GET", "/snapshot.jpg", "/snapshot.jpg", false);

        verify(channel).close();
        verify(channel, never()).writeAndFlush(any(FullHttpRequest.class));
        verify(handler, never()).cameraCommunicationError(anyString());
    }

    private void assertStaleAfter(Consumer<IpCameraHandler> lifecycle) {
        ArgumentCaptor<Runnable> retryCaptor = ArgumentCaptor.forClass(Runnable.class);
        handler = retryHandler();
        doReturn(mock(ScheduledFuture.class)).when(handler).scheduleTask(retryCaptor.capture(), anyLong());
        doNothing().when(handler).sendHttpPOST(anyString(), anyString());

        handler.reolinkLoginFailed();
        Runnable retry = retryCaptor.getValue();
        retry.run();
        verify(handler, times(1)).sendHttpPOST(anyString(), anyString());

        lifecycle.accept(handler);
        retry.run();
        verify(handler, times(1)).sendHttpPOST(anyString(), anyString());
    }

    private ScheduledFuture<?> pendingRetry(IpCameraHandler handler) {
        ScheduledFuture<?> retry = mock(ScheduledFuture.class);
        doReturn(retry).when(handler).scheduleTask(any(Runnable.class), anyLong());
        handler.reolinkLoginFailed();
        return retry;
    }

    private IpCameraHandler retryHandler() {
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
