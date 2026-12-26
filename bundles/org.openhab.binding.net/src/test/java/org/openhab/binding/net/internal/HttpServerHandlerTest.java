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
package org.openhab.binding.net.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.openhab.binding.net.internal.NetBindingConstants.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.net.internal.handler.HttpServerHandler;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;

/**
 * Loopback integration tests for {@link HttpServerHandler}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class HttpServerHandlerTest {

    @Test
    void handlesPostWithBearerAuthAndRejectsUnauthorizedOrDisallowedMethods() throws Exception {
        ThingUID bridgeUID = new ThingUID(THING_TYPE_HTTP_SERVER, "testhttp");
        Bridge bridge = BridgeBuilder.create(THING_TYPE_HTTP_SERVER, bridgeUID)
                .withConfiguration(new Configuration(Map.of("port", 0, "bindAddress", "127.0.0.1", "path", "/hook",
                        "methods", "POST", "encoding", "UTF-8", "authToken", "secret123")))
                .build();

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        HttpServerHandler handler = new HttpServerHandler(bridge);
        handler.setCallback(callback);

        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<ReceivedFrame> received = new AtomicReference<>();
        handler.registerDataListener((uid, frame) -> {
            received.set(frame);
            latch.countDown();
        });

        try {
            handler.initialize();
            verify(callback, timeout(5000)).statusUpdated(eq(bridge),
                    eq(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null)));
            int port = handler.getBoundPort();
            HttpClient client = HttpClient.newHttpClient();
            URI uri = URI.create("http://127.0.0.1:" + port + "/hook/sensor1");

            // Disallowed method -> 405
            HttpResponse<Void> getResp = client.send(HttpRequest.newBuilder(uri).GET().build(),
                    HttpResponse.BodyHandlers.discarding());
            assertThat(getResp.statusCode(), is(405));

            // Missing auth -> 401
            HttpResponse<Void> unauthResp = client.send(
                    HttpRequest.newBuilder(uri).POST(HttpRequest.BodyPublishers.ofString("{\"t\":22}")).build(),
                    HttpResponse.BodyHandlers.discarding());
            assertThat(unauthResp.statusCode(), is(401));

            // Valid POST -> 200
            HttpResponse<Void> okResp = client.send(
                    HttpRequest.newBuilder(uri).header("Authorization", "Bearer secret123")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"t\":22.5}")).build(),
                    HttpResponse.BodyHandlers.discarding());
            assertThat(okResp.statusCode(), is(200));

            assertThat(latch.await(5, TimeUnit.SECONDS), is(true));
            ReceivedFrame frame = received.get();
            assertThat(frame, is(notNullValue()));
            assertThat(frame.payload(), is("{\"t\":22.5}"));
            assertThat(frame.sourceMetadata(), is("/hook/sensor1"));
            assertThat(frame.protocol(), is(PROTOCOL_HTTP));
        } finally {
            handler.dispose();
        }
    }
}
