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
package org.openhab.binding.tapocontrol.internal.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.tapocontrol.internal.api.protocol.TapoProtocolInterface;
import org.openhab.binding.tapocontrol.internal.api.protocol.tpap.TtapProtocol;
import org.openhab.binding.tapocontrol.internal.constants.TapoErrorCode;
import org.openhab.binding.tapocontrol.internal.devices.bridge.TapoBridgeHandler;
import org.openhab.binding.tapocontrol.internal.devices.wifi.TapoBaseDeviceHandler;
import org.openhab.binding.tapocontrol.internal.devices.wifi.TapoDeviceConfiguration;
import org.openhab.binding.tapocontrol.internal.helpers.TapoCredentials;
import org.openhab.binding.tapocontrol.internal.helpers.TapoErrorHandler;
import org.openhab.core.thing.ThingUID;

/**
 * Tests for the authentication backoff on the active TPAP path in {@link TapoDeviceConnector}: credential and
 * lockout failures reported once the handler has been switched to TPAP must pause further logins like the
 * fallback probe failures do, while communication failures stay retryable.
 *
 * @author Simmon Yau - Initial contribution
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TapoDeviceConnectorTest {

    @Mock
    private TapoBaseDeviceHandler device;
    @Mock
    private TapoBridgeHandler bridge;
    @Mock
    private TtapProtocol protocol;

    private TapoDeviceConnector connector;

    @BeforeEach
    void setUp() {
        when(device.getThingUID()).thenReturn(new ThingUID("tapocontrol:switch:device1"));
        when(device.getDeviceConfig()).thenReturn(new TapoDeviceConfiguration());
        when(bridge.getCredentials()).thenReturn(new TapoCredentials("user", "pass"));
        connector = new TestConnector(device, bridge);
    }

    @Test
    void credentialFailureOnActiveTtapPathStartsBackoff() throws TapoErrorHandler {
        when(protocol.login(any(TapoCredentials.class)))
                .thenThrow(new TapoErrorHandler(TapoErrorCode.ERR_BINDING_CREDENTIALS, "rejected by device"));

        assertFalse(connector.login());
        verify(device).setError(argThat(error -> error.getError() == TapoErrorCode.ERR_BINDING_CREDENTIALS));

        // the backoff is active: the next poll must not attempt authentication again, but still reports the failure
        assertFalse(connector.login());
        verify(protocol, times(1)).login(any(TapoCredentials.class));
        verify(device, times(2)).setError(argThat(error -> error.getError() == TapoErrorCode.ERR_BINDING_CREDENTIALS));
    }

    @Test
    void deviceBlockedFailureOnActiveTtapPathStartsBackoff() throws TapoErrorHandler {
        when(protocol.login(any(TapoCredentials.class)))
                .thenThrow(new TapoErrorHandler(TapoErrorCode.ERR_BINDING_DEVICE_BLOCKED, "device blocked"));

        assertFalse(connector.login());
        verify(device).setError(argThat(error -> error.getError() == TapoErrorCode.ERR_BINDING_DEVICE_BLOCKED));

        assertFalse(connector.login());
        verify(protocol, times(1)).login(any(TapoCredentials.class));
    }

    @Test
    void sessionRecoveryFailureStartsBackoff() throws TapoErrorHandler {
        // a re-login during session recovery reports credential failures through handleError()
        connector.handleError(
                new TapoErrorHandler(TapoErrorCode.ERR_BINDING_CREDENTIALS, "credentials rejected during re-login"));

        // the active TPAP path is now backed off - the next login must not touch the protocol at all
        assertFalse(connector.login());
        verify(protocol, never()).login(any(TapoCredentials.class));
        verify(device, times(2)).setError(argThat(error -> error.getError() == TapoErrorCode.ERR_BINDING_CREDENTIALS));
    }

    @Test
    void communicationFailureDoesNotStartBackoff() throws TapoErrorHandler {
        when(protocol.login(any(TapoCredentials.class)))
                .thenThrow(new TapoErrorHandler(TapoErrorCode.ERR_BINDING_HTTP_RESPONSE, "status 500"));

        assertFalse(connector.login());

        // a communication failure must stay retryable: the second attempt is blocked by the login minimum gap,
        // not by the backoff, so the failure is reported exactly once
        assertFalse(connector.login());
        verify(device, times(1))
                .setError(argThat(error -> error.getError() == TapoErrorCode.ERR_BINDING_HTTP_RESPONSE));
        verify(protocol, times(1)).login(any(TapoCredentials.class));
    }

    /**
     * The connector normally switches to TPAP only after the KLAP or AES fallback succeeded; for the unit test
     * the mocked TPAP protocol is returned as the active handler and the ping is stubbed to avoid host-network
     * dependencies. As an inner class, setProtocol() can read the injected mock from the enclosing test
     * instance - the parent constructor calls it before a subclass field could be assigned.
     */
    private class TestConnector extends TapoDeviceConnector {

        TestConnector(TapoBaseDeviceHandler device, TapoBridgeHandler bridge) {
            super(device, bridge);
        }

        @Override
        protected TapoProtocolInterface setProtocol(String protocolName) {
            return TapoDeviceConnectorTest.this.protocol;
        }

        @Override
        public boolean pingDevice() {
            return true;
        }
    }
}
