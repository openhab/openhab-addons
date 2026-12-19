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
package org.openhab.binding.huesync.internal.handler;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentCaptor.forClass;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.binding.huesync.internal.connection.HueSyncDeviceConnection;
import org.openhab.binding.huesync.internal.exceptions.HueSyncConnectionException;
import org.openhab.binding.huesync.internal.handler.tasks.HueSyncUpdateTaskResult;
import org.openhab.binding.huesync.internal.types.HueSyncExceptionHandler;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Regression tests for {@link HueSyncHandler}.
 *
 * <p>
 * Verifies the safe Optional handling introduced by Issue #19079:
 * <ul>
 * <li>dispose() does not throw NoSuchElementException when connection is empty</li>
 * <li>Handler lifecycle is safe against concurrent state changes</li>
 * </ul>
 *
 * @author Patrik Gfeller - Initial contribution
 * @author Patrik Gfeller - Issue #19079, Regression tests
 * @author Holger Friedrich - Tests for reconnect loop and connection leaks
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
public class HueSyncHandlerTest {

    @SuppressWarnings("null")
    @Mock
    private @Nullable Thing thing;

    @SuppressWarnings("null")
    @Mock
    private @Nullable HttpClientFactory httpClientFactory;

    @SuppressWarnings("null")
    @Mock
    private @Nullable ThingHandlerCallback callback;
    private @Nullable HueSyncHandler handler;

    @SuppressWarnings("null")
    @Mock
    private @Nullable ScheduledExecutorService mockScheduler;

    @BeforeEach
    void setup() {
        when(httpClientFactory.getCommonHttpClient())
                .thenReturn(org.mockito.Mockito.mock(org.eclipse.jetty.client.HttpClient.class));
        handler = new HueSyncHandler(Objects.requireNonNull(thing), Objects.requireNonNull(httpClientFactory));
        Objects.requireNonNull(handler).setCallback(callback);
    }

    @Test
    @DisplayName("dispose() should not throw NoSuchElementException when connection is empty")
    void disposeWithEmptyConnection() {
        assertDoesNotThrow(Objects.requireNonNull(handler)::dispose);
    }

    @Test
    @DisplayName("Multiple successive dispose() calls should be safe")
    void multipleSuccessiveDisposeCalls() {
        HueSyncHandler h = Objects.requireNonNull(handler);
        assertDoesNotThrow(() -> {
            h.dispose();
            h.dispose();
        });
    }

    @Test
    @DisplayName("Initialize and dispose sequence should work correctly")
    void initializeAndDisposeSequence() {
        HueSyncHandler h = Objects.requireNonNull(handler);
        assertDoesNotThrow(() -> {
            h.initialize();
            h.dispose();
        });
    }

    @Test
    @DisplayName("handleUpdate with null DTO fields should set thing OFFLINE and trigger recovery")
    void handleUpdateWithNullDtoFieldsSetsThingOffline() throws Exception {
        // Arrange: inject a mock scheduler so exceptionHandler.handle() can call scheduler.execute()
        ScheduledExecutorService mockScheduler = this.mockScheduler;
        Field schedulerField = BaseThingHandler.class.getDeclaredField("scheduler");
        schedulerField.setAccessible(true);
        schedulerField.set(handler, mockScheduler);

        when(Objects.requireNonNull(thing).getUID()).thenReturn(new ThingUID("huesync", "box", "test"));

        // Act: invoke private handleUpdate with an all-null result (simulates connection returning
        // null for device info — possible when device becomes unregistered mid-poll)
        Method handleUpdate = HueSyncHandler.class.getDeclaredMethod("handleUpdate", HueSyncUpdateTaskResult.class);
        handleUpdate.setAccessible(true);
        handleUpdate.invoke(Objects.requireNonNull(handler), new HueSyncUpdateTaskResult());

        // Assert: thing must have been set OFFLINE so the recovery path can trigger re-init
        ArgumentCaptor<ThingStatusInfo> captor = forClass(ThingStatusInfo.class);
        verify(Objects.requireNonNull(thing)).setStatusInfo(captor.capture());
        assertThat(captor.getValue().getStatus(), is(ThingStatus.OFFLINE));
    }

    @Test
    @DisplayName("An error while the connect task is active must not restart it without delay")
    void errorWhileConnectTaskIsActiveDoesNotRestart() throws Exception {
        HueSyncHandler h = Objects.requireNonNull(handler);
        injectScheduler(h);
        h.tasks.put(HueSyncHandler.TASKS.CONNECT, mock(ScheduledFuture.class));

        getExceptionHandler(h).handle(new HueSyncConnectionException("@text/connection.generic-error"));

        ArgumentCaptor<ThingStatusInfo> captor = forClass(ThingStatusInfo.class);
        verify(Objects.requireNonNull(thing)).setStatusInfo(captor.capture());
        assertThat(captor.getValue().getStatus(), is(ThingStatus.OFFLINE));
        verify(Objects.requireNonNull(mockScheduler), never()).execute(any());
    }

    @Test
    @DisplayName("An error reported after dispose() must neither update the status nor restart tasks")
    void errorAfterDisposeIsIgnored() throws Exception {
        HueSyncHandler h = Objects.requireNonNull(handler);
        injectScheduler(h);
        h.dispose();

        getExceptionHandler(h).handle(new HueSyncConnectionException("@text/connection.generic-error"));

        verify(Objects.requireNonNull(thing), never()).setStatusInfo(any());
        verify(Objects.requireNonNull(mockScheduler), never()).execute(any());
    }

    @Test
    @DisplayName("A connection that cannot provide device information is disposed")
    void failedConnectionIsDisposed() throws Exception {
        HueSyncHandler h = Objects.requireNonNull(handler);
        injectScheduler(h);
        h.tasks.put(HueSyncHandler.TASKS.CONNECT, mock(ScheduledFuture.class));
        HueSyncDeviceConnection connection = mock(HueSyncDeviceConnection.class);
        when(connection.getDeviceInfo()).thenThrow(new HueSyncConnectionException("@text/connection.generic-error"));

        invokeHandleConnection(h, connection);

        verify(connection).dispose();
        verify(Objects.requireNonNull(mockScheduler), never()).execute(any());
    }

    @Test
    @DisplayName("A connection established after dispose() is disposed and not used")
    void connectionAfterDisposeIsDisposed() throws Exception {
        HueSyncHandler h = Objects.requireNonNull(handler);
        injectScheduler(h);
        h.dispose();
        HueSyncDeviceConnection connection = mock(HueSyncDeviceConnection.class);

        invokeHandleConnection(h, connection);

        verify(connection).dispose();
        verify(connection, never()).getDeviceInfo();
        verify(Objects.requireNonNull(mockScheduler), never()).execute(any());
    }

    private void injectScheduler(HueSyncHandler h) throws Exception {
        Field schedulerField = BaseThingHandler.class.getDeclaredField("scheduler");
        schedulerField.setAccessible(true);
        schedulerField.set(h, mockScheduler);
    }

    private HueSyncExceptionHandler getExceptionHandler(HueSyncHandler h) throws Exception {
        Field field = HueSyncHandler.class.getDeclaredField("exceptionHandler");
        field.setAccessible(true);
        return (HueSyncExceptionHandler) Objects.requireNonNull(field.get(h));
    }

    private void invokeHandleConnection(HueSyncHandler h, HueSyncDeviceConnection connection) throws Exception {
        Method handleConnection = HueSyncHandler.class.getDeclaredMethod("handleConnection",
                HueSyncDeviceConnection.class);
        handleConnection.setAccessible(true);
        handleConnection.invoke(h, connection);
    }
}
