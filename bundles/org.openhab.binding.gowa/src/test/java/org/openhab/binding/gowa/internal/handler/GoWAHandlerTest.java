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
package org.openhab.binding.gowa.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.gowa.internal.FakeGoWAServer;
import org.openhab.binding.gowa.internal.GoWABindingConstants;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Tests {@link GoWAHandler} against a local HTTP server.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
class GoWAHandlerTest {

    private static final int WAIT_MS = 10_000;
    private static final String STATUS_LOGGED_IN = "{\"results\":{\"is_connected\":true,\"is_logged_in\":true}}";

    private @Nullable FakeGoWAServer fake;
    private @Nullable HttpClient httpClient;
    private @Nullable GoWAHandler handler;
    private @Nullable ThingHandlerCallback callback;

    @BeforeEach
    void setUp() throws Exception {
        fake = new FakeGoWAServer();
        HttpClient c = new HttpClient();
        c.start();
        httpClient = c;
    }

    @AfterEach
    void tearDown() throws Exception {
        GoWAHandler h = handler;
        if (h != null) {
            h.dispose();
        }
        HttpClient c = httpClient;
        if (c != null) {
            c.stop();
        }
        FakeGoWAServer f = fake;
        if (f != null) {
            f.close();
        }
    }

    private FakeGoWAServer server() {
        return Objects.requireNonNull(fake);
    }

    private ThingHandlerCallback callback() {
        return Objects.requireNonNull(callback);
    }

    private GoWAHandler start(Configuration configuration) {
        Thing thing = ThingBuilder.create(GoWABindingConstants.THING_TYPE_GATEWAY, new ThingUID("gowa", "gateway", "t"))
                .withConfiguration(configuration).build();
        GoWAHandler h = new GoWAHandler(thing, Objects.requireNonNull(httpClient));
        ThingHandlerCallback cb = mock(ThingHandlerCallback.class);
        h.setCallback(cb);
        callback = cb;
        handler = h;
        h.initialize();
        return h;
    }

    private Configuration config(String baseUrl, String user, String password, String deviceId, String recipient) {
        Configuration c = new Configuration();
        c.put("minSendInterval", 0);
        c.put("baseUrl", baseUrl);
        c.put("username", user);
        c.put("password", password);
        c.put("deviceId", deviceId);
        c.put("defaultRecipient", recipient);
        return c;
    }

    private Configuration validConfig() {
        return config(server().baseUrl(), "user", "secret", "dev", "491231234567");
    }

    private ThingStatusInfo awaitStatus(ThingStatus status) {
        return awaitStatus(status, null);
    }

    /** Waits until the status (and, if given, the detail) has been reported and returns it. */
    private ThingStatusInfo awaitStatus(ThingStatus status, @Nullable ThingStatusDetail detail) {
        ArgumentCaptor<ThingStatusInfo> captor = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback(), timeout(WAIT_MS).atLeastOnce()).statusUpdated(any(),
                argThat(info -> info.getStatus() == status && (detail == null || info.getStatusDetail() == detail)));
        verify(callback(), atLeastOnce()).statusUpdated(any(), captor.capture());
        return captor.getAllValues().stream()
                .filter(i -> i.getStatus() == status && (detail == null || i.getStatusDetail() == detail)).findFirst()
                .orElseThrow();
    }

    @Test
    void missingParametersAreAConfigurationError() {
        start(config("", "", "", "", ""));

        ThingStatusInfo info = awaitStatus(ThingStatus.OFFLINE);
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, info.getStatusDetail());
        assertNull(server().lastPath.get(), "the gateway must not be contacted");
    }

    @Test
    void invalidUrlIsAConfigurationError() {
        start(config("not a url", "u", "p", "d", ""));

        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, awaitStatus(ThingStatus.OFFLINE).getStatusDetail());
    }

    @Test
    void nonHttpUrlIsAConfigurationError() {
        start(config("ftp://gateway.example.org", "u", "p", "d", ""));

        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, awaitStatus(ThingStatus.OFFLINE).getStatusDetail());
    }

    @Test
    void loggedInConnectedDeviceIsOnline() {
        server().response = STATUS_LOGGED_IN;

        start(validConfig());

        awaitStatus(ThingStatus.ONLINE);
        assertEquals("/devices/dev/status", server().lastPath.get());
        assertEquals("dev", server().lastDevice.get());
    }

    @Test
    void deviceThatIsNotLoggedInWaitsForPairing() {
        server().response = "{\"results\":{\"is_connected\":true,\"is_logged_in\":false}}";

        start(validConfig());

        awaitStatus(ThingStatus.OFFLINE, ThingStatusDetail.AUTHORIZATION_PENDING);
    }

    @Test
    void loggedInButDisconnectedDeviceIsACommunicationError() {
        server().response = "{\"results\":{\"is_connected\":false,\"is_logged_in\":true}}";

        start(validConfig());

        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, awaitStatus(ThingStatus.OFFLINE).getStatusDetail());
    }

    @Test
    void rejectedCredentialsAreAConfigurationError() {
        server().status = 401;

        start(validConfig());

        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, awaitStatus(ThingStatus.OFFLINE).getStatusDetail());
    }

    @Test
    void unreachableGatewayIsACommunicationError() {
        start(config("http://127.0.0.1:1", "u", "p", "d", ""));

        ThingStatusInfo info = awaitStatus(ThingStatus.OFFLINE);
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, info.getStatusDetail());
        assertTrue(String.valueOf(info.getDescription()).startsWith("@text/offline.communication-error ["),
                "the description must be a translatable text key");
    }

    @Test
    void sendMessageUsesTheDefaultRecipientWhenNoneIsGiven() {
        server().response = STATUS_LOGGED_IN;
        GoWAHandler h = start(validConfig());
        awaitStatus(ThingStatus.ONLINE);

        server().response = "{\"results\":{\"message_id\":\"M1\"}}";
        assertEquals("M1", h.sendMessage(null, "Hello"));
        assertEquals("{\"phone\":\"491231234567\",\"message\":\"Hello\"}", server().lastBody.get());

        assertEquals("M1", h.sendMessage("  ", "Hello"));
        assertEquals("M1", h.sendMessage("49301111", "Hello"));
        assertEquals("{\"phone\":\"49301111\",\"message\":\"Hello\"}", server().lastBody.get());
    }

    @Test
    void sendMessageWithoutAnyRecipientSendsNothing() {
        server().response = STATUS_LOGGED_IN;
        GoWAHandler h = start(config(server().baseUrl(), "user", "secret", "dev", ""));
        awaitStatus(ThingStatus.ONLINE);
        server().lastPath.set(null);

        assertNull(h.sendMessage(null, "Hello"));
        assertNull(server().lastPath.get(), "nothing may be sent without a recipient");
    }

    @Test
    void failedSendReturnsNull() {
        server().response = STATUS_LOGGED_IN;
        GoWAHandler h = start(validConfig());
        awaitStatus(ThingStatus.ONLINE);

        server().status = 500;
        server().response = "{\"message\":\"you are not loggin\"}";
        assertNull(h.sendMessage(null, "Hello"));
    }

    @Test
    void sendsArePausedAfterTheGatewayAsksToSlowDown() {
        server().response = STATUS_LOGGED_IN;
        GoWAHandler h = start(validConfig());
        awaitStatus(ThingStatus.ONLINE);

        server().status = 429;
        server().retryAfter = "120";
        assertNull(h.sendMessage(null, "first"));
        assertEquals("/send/message", server().lastPath.get());

        server().lastPath.set(null);
        server().status = 200;
        server().response = "{\"results\":{\"message_id\":\"M2\"}}";
        assertNull(h.sendMessage(null, "second"), "sending is paused");
        assertNull(server().lastPath.get(), "a paused handler must not contact the gateway");
    }

    @Test
    void sendingAfterDisposeReturnsNull() {
        server().response = STATUS_LOGGED_IN;
        GoWAHandler h = start(validConfig());
        awaitStatus(ThingStatus.ONLINE);
        h.dispose();

        server().lastPath.set(null);

        assertNull(h.sendMessage(null, "Hello"));
        assertNull(server().lastPath.get());
    }

    @Test
    void handlerAdvertisesTheActions() {
        server().response = STATUS_LOGGED_IN;
        GoWAHandler h = start(validConfig());
        assertEquals(1, h.getServices().size());
        awaitStatus(ThingStatus.ONLINE);
    }
}
