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
package org.openhab.binding.kostalinverter.internal.secondgeneration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.junit.jupiter.api.Test;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Tests polling recovery for second-generation Kostal inverters.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class SecondGenerationHandlerTest {

    @Test
    void timesOutAndRecoversOnTheNextPoll() throws Exception {
        HttpClient client = mock(HttpClient.class);
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse response = mock(ContentResponse.class);
        String entries = String.join(",", Collections.nCopies(100, "{\"value\":1}"));
        when(response.getContentAsString()).thenReturn("{\"dxsEntries\":[" + entries + "]}");
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenThrow(new TimeoutException()).thenReturn(response);

        Thing thing = ThingBuilder.create(new ThingTypeUID("kostalinverter:piko1020"), "inverter")
                .withConfiguration(new Configuration(Map.of("url", "http://inverter.test", "refreshInterval", 1)))
                .build();
        var handler = new SecondGenerationHandler(thing, client);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        CountDownLatch recovered = new CountDownLatch(1);
        AtomicBoolean timedOut = new AtomicBoolean();
        doAnswer(invocation -> {
            ThingStatusInfo status = invocation.getArgument(1);
            if (status.getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR) {
                timedOut.set("Inverter poll request timed out".equals(status.getDescription()));
            } else if (status.getStatus() == ThingStatus.ONLINE && timedOut.get()) {
                recovered.countDown();
            }
            return null;
        }).when(callback).statusUpdated(eq(thing), any());
        handler.setCallback(callback);

        try {
            handler.initialize();
            assertTrue(recovered.await(10, TimeUnit.SECONDS), "Expected an offline timeout followed by an online poll");
            verify(request, atLeastOnce()).timeout(10, TimeUnit.SECONDS);
        } finally {
            handler.dispose();
        }
    }
}
