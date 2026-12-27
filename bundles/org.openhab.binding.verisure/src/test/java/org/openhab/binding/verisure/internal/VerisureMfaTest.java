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
package org.openhab.binding.verisure.internal;

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.verisure.internal.VerisureMfaState.Status;

/**
 * Tests for the multi-factor authentication state and response parsing.
 *
 * @author Jan Gustafsson - Initial contribution
 */
@NonNullByDefault
public class VerisureMfaTest {

    private static final String USER = "user@example.com";

    @Test
    public void codeConfiguredBeforeTheRequestIsNotUsed() {
        VerisureMfaState state = new VerisureMfaState();
        state.codeRequested(USER, "111111", "+46*******12");

        assertTrue(state.isCodeRequested(USER));
        assertFalse(state.isCodeRequested("other@example.com"));
        assertFalse(state.isNewCode("111111"));
        assertFalse(state.isNewCode(" 111111 "));
        assertFalse(state.isNewCode(null));
        assertFalse(state.isNewCode(" "));
        assertTrue(state.isNewCode("222222"));
        assertEquals("+46*******12", state.getDestination());
    }

    @Test
    public void rejectedCodeIsNotUsedAgain() {
        VerisureMfaState state = new VerisureMfaState();
        state.codeRequested(USER, null, "+46*******12");
        state.codeRejected("222222");

        assertEquals(Status.CODE_REJECTED, state.getStatus());
        assertFalse(state.isCodeRequested(USER));
        assertFalse(state.isPreviousCodeRejected());

        state.codeRequested(USER, "222222", "+46*******12");
        assertTrue(state.isPreviousCodeRejected());
        assertFalse(state.isNewCode("222222"));
        assertTrue(state.isNewCode("333333"));
    }

    @Test
    public void restartOnlyResetsARequestedCode() {
        VerisureMfaState state = new VerisureMfaState();
        state.codeRequested(USER, null, "+46*******12");
        state.restart();
        assertEquals(Status.NOT_REQUIRED, state.getStatus());

        state.codeRejected("222222");
        state.restart();
        assertEquals(Status.CODE_REJECTED, state.getStatus());

        state.codeAccepted();
        assertEquals(Status.NOT_REQUIRED, state.getStatus());
    }

    @Test
    public void destinationIsTakenFromTheScrambledField() {
        assertEquals("+46*******12", VerisureSession.getMfaDestination(VerisureSession.parseObject(
                "{\"type\":\"phone\",\"maxRemainingMfaTokens\":4,\"mfaTokenValiditySeconds\":300,\"scrambledPhone\":\"+46*******12\"}")));
        assertEquals("u***@example.com", VerisureSession.getMfaDestination(
                VerisureSession.parseObject("{\"type\":\"email\",\"scrambledEmail\":\"u***@example.com\"}")));
        assertEquals("phone", VerisureSession.getMfaDestination(VerisureSession.parseObject("{\"type\":\"phone\"}")));
    }

    @Test
    public void invalidJsonGivesAnEmptyObject() {
        assertTrue(VerisureSession.parseObject("<html>").isEmpty());
        assertTrue(VerisureSession.parseObject("[]").isEmpty());
        assertEquals("",
                VerisureSession.getString(VerisureSession.parseObject("{\"stepUpToken\":null}"), "stepUpToken"));
        assertEquals("abc",
                VerisureSession.getString(VerisureSession.parseObject("{\"stepUpToken\":\"abc\"}"), "stepUpToken"));
    }
}
