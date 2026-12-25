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
package org.openhab.binding.tplinksmarthome.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tplinksmarthome.internal.KlapDiscovery.Device;
import org.openhab.binding.tplinksmarthome.internal.KlapDiscovery.Login;
import org.openhab.binding.tplinksmarthome.internal.device.DeviceState;
import org.openhab.binding.tplinksmarthome.internal.klap.TPLinkCredentials;
import org.openhab.binding.tplinksmarthome.internal.model.ModelTestUtil;
import org.openhab.binding.tplinksmarthome.internal.transport.DeviceTransport;
import org.openhab.binding.tplinksmarthome.internal.transport.TransportAuthenticationException;
import org.openhab.core.library.types.OnOffType;

/**
 * Tests for {@link SecuredConnection}.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class SecuredConnectionTest {

    @Test
    public void testTriesAccountThenSetupKeysThenDefaults() {
        TPLinkCredentials account = new TPLinkCredentials(" User@Example.com", "secret");

        assertEquals(
                List.of(account, new TPLinkCredentials(" User@Example.com", "kasaSetup"),
                        new TPLinkCredentials("user@example.com", "kasaSetup"),
                        new TPLinkCredentials("kasa@tp-link.net", "kasaSetup"),
                        new TPLinkCredentials("test@tp-link.net", "test"), new TPLinkCredentials("", "")),
                SecuredConnection.candidates(account));
    }

    @Test
    public void testDoesNotRepeatTheSetupKeyForANormalizedEmail() {
        TPLinkCredentials account = new TPLinkCredentials("user@example.com", "secret");

        assertEquals(
                List.of(account, new TPLinkCredentials("user@example.com", "kasaSetup"),
                        new TPLinkCredentials("kasa@tp-link.net", "kasaSetup"),
                        new TPLinkCredentials("test@tp-link.net", "test"), new TPLinkCredentials("", "")),
                SecuredConnection.candidates(account));
    }

    @Test
    public void testTriesNothingWithoutAccountCredentials() {
        assertEquals(List.of(), SecuredConnection.candidates(new TPLinkCredentials("", "")));
    }

    @Test
    public void testTriesAccountThenTapoDefaultOverAes() {
        TPLinkCredentials account = new TPLinkCredentials("user@example.com", "secret");

        assertEquals(List.of(account, new TPLinkCredentials("test@tp-link.net", "test")),
                SecuredConnection.aesCandidates(account));
        assertEquals(List.of(), SecuredConnection.aesCandidates(new TPLinkCredentials("", "")));
    }

    @Test
    public void testUsesKasaJsonOverKlapWhenTheDeviceDoesNotAnswerTheQuery() throws IOException {
        SecuredConnection connection = connection(true, Optional.empty());
        transports.answer = request -> SYSINFO;

        assertEquals(SYSINFO, connection.sendCommand(Commands.getSysinfo()));
        assertEquals(List.of("KLAP 192.168.1.20"), transports.created);
    }

    @Test
    public void testUsesKasaJsonOverKlapForAKasaDevice() throws IOException {
        SecuredConnection connection = connection(true, Optional.of(device(false, Login.KLAP, 80)));
        transports.answer = request -> SYSINFO;

        connection.sendCommand(Commands.getSysinfo());
        connection.sendCommand(Commands.getSysinfo());

        assertEquals(List.of("KLAP 192.168.1.20"), transports.created);
        assertEquals(1, probes.size());
    }

    @Test
    public void testTranslatesToSmartJsonOverTheAnnouncedLogin() throws IOException {
        SecuredConnection connection = connection(true, Optional.of(device(true, Login.AES, 80)));
        transports.answer = request -> SMART_DEVICE_INFO;

        String response = connection.sendCommand(Commands.getSysinfo());

        assertEquals(OnOffType.ON, new DeviceState(response).getSysinfo().getRelayState());
        assertEquals(List.of("AES 192.168.1.20 lv2"), transports.created);
        assertTrue(transports.requests.getFirst().contains("get_device_info"));
    }

    @Test
    public void testAddsANonDefaultHttpPort() throws IOException {
        SecuredConnection connection = connection(true, Optional.of(device(true, Login.TPAP, 8080)));
        transports.answer = request -> SMART_DEVICE_INFO;

        connection.sendCommand(Commands.getSysinfo());

        assertEquals(List.of("TPAP 192.168.1.20:8080 lv2"), transports.created);
    }

    @Test
    public void testRejectsSmartDeviceOfUnsupportedThingType() {
        SecuredConnection connection = connection(false, Optional.of(device(true, Login.KLAP, 80)));

        assertThrows(UnsupportedProtocolException.class, () -> connection.sendCommand(Commands.getSysinfo()));
        assertTrue(transports.created.isEmpty());
    }

    @Test
    public void testSwitchesToSmartJsonWhenTheKlapAnswerShowsIt() throws IOException {
        SecuredConnection connection = connection(true, Optional.empty());
        transports.answer = request -> request.contains("\"method\"") ? SMART_DEVICE_INFO : "{\"error_code\":-1010}";

        String response = connection.sendCommand(Commands.getSysinfo());

        assertEquals(OnOffType.ON, new DeviceState(response).getSysinfo().getRelayState());
        assertEquals(List.of("KLAP 192.168.1.20"), transports.created);
    }

    @Test
    public void testRejectsSmartAnswerOverKlapForUnsupportedThingType() {
        SecuredConnection connection = connection(false, Optional.empty());
        transports.answer = request -> "{\"error_code\":-1010}";

        assertThrows(UnsupportedProtocolException.class, () -> connection.sendCommand(Commands.getSysinfo()));
    }

    @Test
    public void testAsksTheDeviceAgainAfterARejectedLogin() throws IOException {
        SecuredConnection connection = connection(true, Optional.of(device(true, Login.KLAP, 80)));
        transports.answer = request -> {
            throw new TransportAuthenticationException("rejected");
        };
        assertThrows(TransportAuthenticationException.class, () -> connection.sendCommand(Commands.getSysinfo()));

        probeResult = device(true, Login.TPAP, 80);
        transports.answer = request -> SMART_DEVICE_INFO;
        connection.sendCommand(Commands.getSysinfo());

        assertEquals(2, probes.size());
        assertEquals(List.of("KLAP 192.168.1.20 lv2", "TPAP 192.168.1.20 lv2"), transports.created);
        assertEquals(1, transports.closed);
    }

    @Test
    public void testAsksAgainAfterAFailureWhenTheQueryWentUnanswered() throws IOException {
        SecuredConnection connection = connection(true, Optional.empty());
        transports.answer = request -> {
            throw new IOException("HTTP 404");
        };
        assertThrows(IOException.class, () -> connection.sendCommand(Commands.getSysinfo()));
        // Retries within a minute don't wait for the query again
        assertThrows(IOException.class, () -> connection.sendCommand(Commands.getSysinfo()));
        assertEquals(1, probes.size());

        now.addAndGet(TimeUnit.MINUTES.toMillis(1));
        probeResult = device(true, Login.TPAP, 80);
        transports.answer = request -> SMART_DEVICE_INFO;
        connection.sendCommand(Commands.getSysinfo());

        assertEquals(2, probes.size());
        assertEquals(List.of("KLAP 192.168.1.20", "KLAP 192.168.1.20", "TPAP 192.168.1.20 lv2"), transports.created);
    }

    @Test
    public void testWaitsBeforeLoggingInAgainAfterARejectedTpapLogin() throws IOException {
        SecuredConnection connection = connection(true, Optional.of(device(true, Login.TPAP, 80)));
        transports.answer = request -> {
            throw new TransportAuthenticationException("The device rejected the TP-Link account credentials");
        };
        assertThrows(TransportAuthenticationException.class, () -> connection.sendCommand(Commands.getSysinfo()));

        now.addAndGet(SecuredConnection.TPAP_REJECTION_BACKOFF_MS - 1);
        TransportAuthenticationException blocked = assertThrows(TransportAuthenticationException.class,
                () -> connection.sendCommand(new Commands().setRelayState(OnOffType.ON, null)));
        assertTrue(String.valueOf(blocked.getMessage()).contains("tries again in 10 minutes"), blocked.getMessage());
        assertEquals(1, transports.created.size());

        now.addAndGet(1);
        transports.answer = request -> SMART_DEVICE_INFO;
        connection.sendCommand(Commands.getSysinfo());
        assertEquals(2, transports.created.size());
    }

    @Test
    public void testDoesNotKeepASessionOpenedWhileClosing() {
        AtomicReference<@Nullable SecuredConnection> self = new AtomicReference<>();
        SecuredConnection connection = new SecuredConnection("192.168.1.20", true, host -> {
            Objects.requireNonNull(self.get()).close();
            return Optional.empty();
        }, transports, now::get);
        self.set(connection);

        assertThrows(ConnectionClosedException.class, () -> connection.sendCommand(Commands.getSysinfo()));
        assertEquals(1, transports.closed);
        assertTrue(transports.requests.isEmpty());
    }

    @Test
    public void testStopsTheSwitchToSmartJsonWhenClosedMeanwhile() {
        SecuredConnection connection = connection(true, Optional.empty());
        transports.answer = request -> {
            connection.close();
            return "{\"error_code\":-1010}";
        };

        assertThrows(ConnectionClosedException.class, () -> connection.sendCommand(Commands.getSysinfo()));
        assertEquals(1, transports.requests.size());
        assertEquals(1, transports.closed);
    }

    @Test
    public void testDropsAnAnswerThatArrivesAfterClose() {
        SecuredConnection connection = connection(true, Optional.of(device(false, Login.KLAP, 80)));
        transports.answer = request -> {
            connection.close();
            return SYSINFO;
        };

        assertThrows(ConnectionClosedException.class, () -> connection.sendCommand(Commands.getSysinfo()));
        assertEquals(1, transports.closed);
    }

    @Test
    public void testKeepsTheSessionAfterAFailureWhenTheDeviceAnsweredTheQuery() throws IOException {
        SecuredConnection connection = connection(true, Optional.of(device(false, Login.KLAP, 80)));
        transports.answer = request -> {
            throw new IOException("Timeout");
        };
        assertThrows(IOException.class, () -> connection.sendCommand(Commands.getSysinfo()));
        assertThrows(IOException.class, () -> connection.sendCommand(Commands.getSysinfo()));

        assertEquals(1, probes.size());
    }

    @Test
    public void testAsksTheDeviceAgainAfterAnAddressChange() throws IOException {
        SecuredConnection connection = connection(true, Optional.empty());
        transports.answer = request -> SYSINFO;
        connection.sendCommand(Commands.getSysinfo());

        connection.setIpAddress("192.168.1.21");
        connection.sendCommand(Commands.getSysinfo());

        assertEquals(List.of("192.168.1.20", "192.168.1.21"), probes);
    }

    private static final String SYSINFO = "{\"system\":{\"get_sysinfo\":{\"err_code\":0,\"relay_state\":1}}}";
    private static final String SMART_DEVICE_INFO = """
            {"error_code":0,"result":{"responses":[{"method":"get_device_info","error_code":0,
            "result":{"device_on":true,"model":"EP25"}}]}}""";

    private final List<String> probes = new ArrayList<>();
    private final AtomicLong now = new AtomicLong(1_000_000);
    private @Nullable Device probeResult;
    private final FakeTransports transports = new FakeTransports();

    private SecuredConnection connection(boolean smartSupported, Optional<Device> result) {
        probeResult = result.orElse(null);
        return new SecuredConnection("192.168.1.20", smartSupported, host -> {
            probes.add(host);
            return Optional.ofNullable(probeResult);
        }, transports, now::get);
    }

    private static Device device(boolean smart, Login login, int httpPort) {
        return new Device("EP25(US)", "HASH", "", "2.6", smart, login, httpPort, 2);
    }

    @FunctionalInterface
    private interface Answer {
        String answer(String request) throws IOException;
    }

    private static class FakeTransports implements SecuredConnection.TransportFactory {
        final List<String> created = new ArrayList<>();
        final List<String> requests = new ArrayList<>();
        Answer answer = request -> "{}";
        int closed;

        @Override
        public DeviceTransport create(Login login, String host, int loginVersion) {
            created.add(login + " " + host + (loginVersion == 0 ? "" : " lv" + loginVersion));
            return new DeviceTransport() {
                @Override
                public String exchange(String payload) throws IOException {
                    requests.add(payload);
                    return answer.answer(payload);
                }

                @Override
                public void setHost(String host) {
                }

                @Override
                public void close() {
                    closed++;
                }
            };
        }
    }

    @Test
    public void testRecognizesResponseOfSmartProtocol() {
        assertTrue(SecuredConnection.isSmartProtocolResponse("{\"error_code\":-1010}"));
    }

    @Test
    public void testKasaResponseIsNotSmartProtocol() throws Exception {
        assertFalse(SecuredConnection.isSmartProtocolResponse(ModelTestUtil.readJson("plug_get_sysinfo_response")));
        assertFalse(SecuredConnection.isSmartProtocolResponse("not json"));
    }
}
