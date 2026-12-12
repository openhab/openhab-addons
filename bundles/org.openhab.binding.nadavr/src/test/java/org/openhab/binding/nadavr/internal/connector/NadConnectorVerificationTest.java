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
package org.openhab.binding.nadavr.internal.connector;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.nadavr.internal.NadException;
import org.openhab.binding.nadavr.internal.nadcp.NadMessage;

/**
 * Tests that nothing but the model query reaches a device before it is verified.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
class NadConnectorVerificationTest {

    private static class RecordingConnector extends NadConnector {
        private final ByteArrayOutputStream sent = new ByteArrayOutputStream();

        RecordingConnector() {
            super("test-connector");
        }

        @Override
        public void open() {
            dataOut = sent;
            setConnected(true);
        }

        @Override
        public void close() {
            setConnected(false);
        }

        @Override
        public String getConnectionName() {
            return "test:23";
        }

        String sent() {
            return sent.toString(StandardCharsets.US_ASCII);
        }
    }

    private static final NadMessage POWER_ON = new NadMessage.MessageBuilder().prefix("Main").variable("Power")
            .operator("=").value("On").build();

    @Test
    void onlyTheModelQueryIsSentBeforeVerification() throws NadException {
        RecordingConnector connector = new RecordingConnector();
        connector.open();

        connector.sendCommand(NadConnector.modelQuery());
        assertThrows(NadException.class, () -> connector.sendCommand(POWER_ON));

        assertThat(connector.sent(), is("\rMain.Model?\r"));
    }

    @Test
    void commandsAreSentOnceVerified() throws NadException {
        RecordingConnector connector = new RecordingConnector();
        connector.open();
        connector.setVerified();

        connector.sendCommand(POWER_ON);

        assertThat(connector.sent(), is("\rMain.Power=On\r"));
    }

    @Test
    void aNewConnectionMustBeVerifiedAgain() {
        RecordingConnector connector = new RecordingConnector();
        connector.open();
        connector.setVerified();

        connector.close();
        connector.open();

        assertThat(connector.isVerified(), is(false));
        assertThrows(NadException.class, () -> connector.sendCommand(POWER_ON));
    }

    @Test
    void aClosedConnectionCannotBeVerified() {
        RecordingConnector connector = new RecordingConnector();
        connector.setVerified();

        assertThat(connector.isVerified(), is(false));
    }
}
