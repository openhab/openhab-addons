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
package org.openhab.binding.lutron.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.lutron.internal.LutronBindingConstants.THING_TYPE_LEAPBRIDGE;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.KeyStore;
import java.util.Map;
import java.util.Objects;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.openhab.binding.lutron.internal.protocol.leap.LeapMessageParser;
import org.openhab.binding.lutron.internal.protocol.lip.LutronCommandType;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;

/**
 * Tests for the connection handling and button mapping of {@link LeapBridgeHandler}.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class LeapBridgeHandlerTest {

    private static final String KEYSTORE_RESOURCE = "leap-test-keystore.p12";
    private static final String KEYSTORE_PASSWORD = "test-password";
    private static final int DEVICE_ID = 5;

    private static final String BUTTON_GROUPS = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleButtonGroupDefinition",\
            "StatusCode":"200 OK","Url":"/buttongroup"},"Body":{"ButtonGroups":[\
            {"href":"/buttongroup/1","Parent":{"href":"/device/5"},\
            "Buttons":[{"href":"/button/101"},{"href":"/button/102"}]},\
            {"href":"/buttongroup/2","Parent":{"href":"/device/5"},\
            "Buttons":[{"href":"/button/103"},{"href":"/button/104"}]}]}}""";

    private @TempDir @NonNullByDefault({}) Path tempDir;
    private @NonNullByDefault({}) LeapBridgeHandler handler;

    private LeapBridgeHandler createHandler(Map<String, Object> config) {
        Bridge bridge = BridgeBuilder.create(THING_TYPE_LEAPBRIDGE, new ThingUID(THING_TYPE_LEAPBRIDGE, "test"))
                .withConfiguration(new Configuration(config)).build();
        handler = new LeapBridgeHandler(bridge);
        handler.setCallback(mock(ThingHandlerCallback.class));
        return handler;
    }

    @AfterEach
    public void tearDown() {
        if (handler != null) {
            handler.dispose();
        }
    }

    @Test
    public void buttonsOfEveryButtonGroupAreMappedToTheirDevice() {
        createHandler(Map.of());
        LutronHandler keypad = mock(LutronHandler.class);
        when(keypad.getIntegrationId()).thenReturn(DEVICE_ID);
        handler.childHandlerInitialized(keypad, mock(Thing.class));

        LeapMessageParser parser = new LeapMessageParser(handler);
        parser.handleMessage(BUTTON_GROUPS);

        assertEquals(101, handler.getButton(DEVICE_ID, 1));
        assertEquals(104, handler.getButton(DEVICE_ID, 4));

        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OneButtonStatusEvent",\
                "StatusCode":"200 OK","Url":"/button/103/status/event"},"Body":{"ButtonStatus":\
                {"Button":{"href":"/button/103"},"ButtonEvent":{"EventType":"Press"}}}}""");

        verify(keypad).handleUpdate(LutronCommandType.DEVICE, "3", "3");
    }

    @Test
    public void unknownButtonEventIsIgnored() {
        createHandler(Map.of());
        LutronHandler keypad = mock(LutronHandler.class);
        when(keypad.getIntegrationId()).thenReturn(DEVICE_ID);
        handler.childHandlerInitialized(keypad, mock(Thing.class));

        LeapMessageParser parser = new LeapMessageParser(handler);
        parser.handleMessage(BUTTON_GROUPS);
        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OneButtonStatusEvent",\
                "StatusCode":"200 OK","Url":"/button/999/status/event"},"Body":{"ButtonStatus":\
                {"Button":{"href":"/button/999"},"ButtonEvent":{"EventType":"Press"}}}}""");

        verify(keypad, never()).handleUpdate(any(), any(String[].class));
    }

    /**
     * When the bridge closes the connection, the handler must connect again within seconds instead of waiting for the
     * next keepalive to go unanswered, which by default takes over five minutes.
     */
    @Test
    @Timeout(60)
    public void reconnectsPromptlyWhenTheBridgeClosesTheConnection() throws Exception {
        Path keystore = tempDir.resolve(KEYSTORE_RESOURCE);
        try (InputStream in = Objects.requireNonNull(getClass().getResourceAsStream(KEYSTORE_RESOURCE))) {
            Files.copy(in, keystore, StandardCopyOption.REPLACE_EXISTING);
        }

        try (SSLServerSocket server = createServer(keystore)) {
            server.setSoTimeout(30_000);
            createHandler(Map.of("ipAddress", "127.0.0.1", "port", server.getLocalPort(), "keystore",
                    keystore.toString(), "keystorePassword", KEYSTORE_PASSWORD, "certValidate", false));
            handler.initialize();

            try (SSLSocket first = (SSLSocket) server.accept()) {
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(first.getInputStream(), StandardCharsets.UTF_8));
                assertNotNull(reader.readLine(), "expected the project request on the first connection");
            } // closing the socket ends the bridge's input stream

            try (SSLSocket second = (SSLSocket) server.accept()) {
                second.startHandshake();
            } catch (SocketTimeoutException e) {
                fail("the handler did not reconnect after the bridge closed the connection");
            }
        }
    }

    private static SSLServerSocket createServer(Path keystorePath) throws Exception {
        KeyStore keystore = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keystorePath)) {
            keystore.load(in, KEYSTORE_PASSWORD.toCharArray());
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(keystore, KEYSTORE_PASSWORD.toCharArray());
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(kmf.getKeyManagers(), null, null);
        return (SSLServerSocket) context.getServerSocketFactory().createServerSocket(0, 1,
                InetAddress.getByName("127.0.0.1"));
    }
}
