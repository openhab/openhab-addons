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
package org.openhab.binding.nadavr.internal.nadcp;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.nadavr.internal.NadException;

/**
 * Tests for {@link NadProtocol}.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
class NadProtocolTest {

    private static NadMessage message(String prefix, String variable, String operator, String value) {
        return new NadMessage.MessageBuilder().prefix(prefix).variable(variable).operator(operator).value(value)
                .build();
    }

    private static NadMessage parse(String received) throws NadException {
        return NadProtocol.validateResponse(received.getBytes(StandardCharsets.US_ASCII));
    }

    @Test
    void setCommandIsFramedWithCarriageReturns() {
        assertThat(NadProtocol.createNADCommand(message("Main", "Power", "=", "On")), is("\rMain.Power=On\r"));
    }

    @Test
    void queryIsSentAsVariableFollowedByQuestionMark() {
        assertThat(NadProtocol.createNADCommand(message("Main", "Power", "?", "")), is("\rMain.Power?\r"));
        // Send methods build queries from the set command with "?" as the value
        assertThat(NadProtocol.createNADCommand(message("Main", "Power", "=", "?")), is("\rMain.Power?\r"));
        assertThat(NadProtocol.createNADCommand(message("Main", "Model", "?", "?")), is("\rMain.Model?\r"));
    }

    @Test
    void replyIsSplitIntoPrefixVariableOperatorAndValue() throws NadException {
        NadMessage msg = parse("Tuner.FM.RDSText=Community First Credit Union: We'll Find A Way!\r");
        assertThat(msg.getPrefix(), is("Tuner"));
        assertThat(msg.getVariable(), is("FM.RDSText"));
        assertThat(msg.getOperator(), is("="));
        assertThat(msg.getValue(), is("Community First Credit Union: We'll Find A Way!"));
    }

    @Test
    void negativeValueIsKept() throws NadException {
        NadMessage msg = parse("Main.Volume=-44\r");
        assertThat(msg.getVariable(), is("Volume"));
        assertThat(msg.getValue(), is("-44"));
    }

    @Test
    void emptyReplyGivesEmptyMessage() throws NadException {
        assertThat(parse("\r").getPrefix(), is(""));
    }

    @Test
    void textWithoutOperatorIsRejected() {
        assertThrows(NadException.class, () -> parse("garbage\r"));
    }
}
