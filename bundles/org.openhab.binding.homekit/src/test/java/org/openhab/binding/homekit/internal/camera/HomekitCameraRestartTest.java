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
package org.openhab.binding.homekit.internal.camera;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.homekit.internal.HomekitBindingConstants.*;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.homekit.internal.camera.go2rtc.Go2RtcCameraServlet;
import org.openhab.binding.homekit.internal.camera.go2rtc.Go2RtcDataPump;
import org.openhab.binding.homekit.internal.camera.go2rtc.Go2RtcProcess;
import org.openhab.binding.homekit.internal.discovery.HomekitMdnsDiscoveryParticipant;
import org.openhab.binding.homekit.internal.handler.HomekitAccessoryHandler;
import org.openhab.binding.homekit.internal.persistence.HomekitKeyStore;
import org.openhab.binding.homekit.internal.persistence.HomekitTypeProvider;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.io.net.mac.MacResolver;
import org.openhab.core.thing.ManagedThingProvider;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.type.ChannelGroupTypeRegistry;
import org.openhab.core.thing.type.ChannelTypeRegistry;
import org.osgi.framework.Bundle;

/**
 * Tests camera restart across handler lifecycle transitions.
 *
 * @author Andrew Fiddian-Green - Initial contribution
 */
@NonNullByDefault
class HomekitCameraRestartTest {
    private static class TestHandler extends HomekitAccessoryHandler {
        TestHandler(Thing thing, Go2RtcCameraServlet servlet) {
            super(thing, mock(HomekitTypeProvider.class), mock(ChannelTypeRegistry.class),
                    mock(ChannelGroupTypeRegistry.class), mock(HomekitKeyStore.class), mock(TranslationProvider.class),
                    mock(Bundle.class), mock(ManagedThingProvider.class), mock(HomekitMdnsDiscoveryParticipant.class),
                    mock(MacResolver.class), servlet);
        }

        @Override
        protected void scheduleConnectionAttempt() {
        }
    }

    private TestHandler handler(Go2RtcCameraServlet servlet) {
        Thing thing = mock(Thing.class);
        Configuration config = new Configuration();
        config.put(CONFIG_UNIQUE_ID, "AA:BB:CC:DD");
        when(thing.getConfiguration()).thenReturn(config);
        when(thing.getUID()).thenReturn(new ThingUID(THING_TYPE_ACCESSORY, "camera"));
        TestHandler handler = new TestHandler(thing, servlet);
        handler.setCallback(mock(ThingHandlerCallback.class));
        return handler;
    }

    private void setField(TestHandler handler, String name, Object value) throws Exception {
        Field field = HomekitAccessoryHandler.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(handler, value);
    }

    private boolean restart(TestHandler handler, Go2RtcProcess process) throws Exception {
        Method method = HomekitAccessoryHandler.class.getDeclaredMethod("restartIfExited", Go2RtcProcess.class);
        method.setAccessible(true);
        return Boolean.TRUE.equals(method.invoke(handler, process));
    }

    @Test
    void exitedProcessRegistersCameraAgain() throws Exception {
        Go2RtcCameraServlet servlet = mock(Go2RtcCameraServlet.class);
        TestHandler handler = handler(servlet);
        Go2RtcProcess process = mock(Go2RtcProcess.class);
        setField(handler, "go2rtcProcess", process);
        try {
            assertTrue(restart(handler, process));
            verify(servlet).addProvider("aabbccdd", handler);
        } finally {
            handler.dispose();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void disposedRestartDoesNotRegisterCamera(boolean reinitialize) throws Exception {
        Go2RtcCameraServlet servlet = mock(Go2RtcCameraServlet.class);
        TestHandler handler = handler(servlet);
        Go2RtcProcess process = mock(Go2RtcProcess.class);
        Go2RtcDataPump pump = mock(Go2RtcDataPump.class);
        CountDownLatch closing = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        doAnswer(invocation -> {
            closing.countDown();
            assertTrue(resume.await(10, TimeUnit.SECONDS));
            return null;
        }).when(pump).close();
        setField(handler, "go2rtcProcess", process);
        setField(handler, "go2rtcPump", pump);

        ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable);
            thread.setDaemon(true);
            return thread;
        });
        try {
            Future<Boolean> result = executor.submit(() -> restart(handler, process));
            assertTrue(closing.await(10, TimeUnit.SECONDS));
            handler.dispose();
            if (reinitialize) {
                handler.initialize();
            }
            resume.countDown();
            assertTrue(result.get(10, TimeUnit.SECONDS));
            verify(servlet, never()).addProvider(anyString(), any());
        } finally {
            resume.countDown();
            executor.shutdownNow();
            if (reinitialize) {
                handler.dispose();
            }
        }
    }
}
