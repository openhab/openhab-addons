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
package org.openhab.binding.tesla.internal.handler;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;

/**
 * Tests that the event thread of {@link TeslaVehicleHandler} ends when it is interrupted, as done by
 * {@link TeslaVehicleHandler#dispose()}.
 *
 * @author Holger Friedrich - Initial contribution
 */
@NonNullByDefault
public class TeslaVehicleHandlerEventThreadTest {

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    public void eventThreadEndsWhenInterrupted() throws InterruptedException {
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID("tesla", "model3", "test"));
        when(thing.getStatus()).thenReturn(ThingStatus.OFFLINE);
        WebSocketFactory webSocketFactory = mock(WebSocketFactory.class);
        when(webSocketFactory.createWebSocketClient(anyString())).thenReturn(new WebSocketClient());

        TeslaVehicleHandler handler = new TeslaVehicleHandler(thing, webSocketFactory);
        Thread eventThread = new Thread(handler.eventRunnable, "tesla-event-thread-test");
        eventThread.setDaemon(true);
        eventThread.start();

        eventThread.interrupt();
        eventThread.join(TimeUnit.SECONDS.toMillis(10));

        assertFalse(eventThread.isAlive());
    }
}
