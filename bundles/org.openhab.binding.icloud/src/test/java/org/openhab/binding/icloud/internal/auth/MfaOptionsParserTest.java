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
package org.openhab.binding.icloud.internal.auth;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.icloud.internal.testing.Fixtures;

/**
 * Tests {@link MfaOptionsParser} and {@link MfaOptions}.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class MfaOptionsParserTest {

    @Test
    void whenPhonesOnlyInBridgeDataThenTheyAreAvailable() {
        String html = Fixtures.options().bridge(true).devices(true).phone(1, "sms", false).phone(2, "voice", false)
                .html();

        MfaOptions options = MfaOptionsParser.fromHtml(html).orElseThrow();

        assertEquals(2, options.phones().size(), "the preferred number repeated in the list counts once");
        assertEquals(1, options.smsPhone().orElseThrow().id());
        assertEquals(Fixtures.MASKED, options.smsPhone().orElseThrow().obfuscatedNumber());
        assertTrue(options.bridgeEligible());
        assertEquals("prod", options.apnsEnvironment());
        assertEquals(6, options.codeLength());
        assertTrue(options.hasTrustedDevices());
    }

    @Test
    void whenBridgeRouteMissingThenNotEligible() {
        MfaOptions options = MfaOptionsParser.fromHtml(Fixtures.options().bridge(false).devices(true).html())
                .orElseThrow();

        assertFalse(options.bridgeEligible());
    }

    @Test
    void whenLockFlagThenItIsRead() {
        MfaOptions options = MfaOptionsParser.fromHtml(Fixtures.options().bridge(true).locked(true).html())
                .orElseThrow();

        assertTrue(options.lockedFlag());
    }

    @Test
    void whenSinglePhoneWithoutDeviceThenConsentCaseDependsOnFlags() {
        MfaOptions consent = MfaOptionsParser
                .fromHtml(Fixtures.options().phone(1, "sms", false).enableNonFTEU(true).html()).orElseThrow();
        MfaOptions noConsent = MfaOptionsParser
                .fromHtml(Fixtures.options().phone(1, "sms", true).enableNonFTEU(true).html()).orElseThrow();
        MfaOptions disabled = MfaOptionsParser
                .fromHtml(Fixtures.options().phone(1, "sms", false).enableNonFTEU(false).html()).orElseThrow();

        assertTrue(consent.singlePhoneWithoutDevice());
        assertTrue(consent.smsConsentCase());
        assertFalse(noConsent.smsConsentCase());
        assertFalse(disabled.smsConsentCase());
    }

    @Test
    void whenNoBootArgsThenEmpty() {
        assertEquals(Optional.empty(), MfaOptionsParser.fromHtml("<html>nothing</html>"));
        assertEquals(Optional.empty(), MfaOptionsParser.fromHtml(Fixtures.page("{not json")));
        assertEquals(Optional.empty(), MfaOptionsParser.fromHtml(Fixtures.page("{\"other\":{}}")));
    }

    @Test
    void whenJsonVariantThenPhonesComeFromTopLevel() {
        MfaOptions options = MfaOptionsParser.fromJson(Fixtures.options().phone(7, "sms", true).json()).orElseThrow();

        assertEquals(7, options.smsPhone().orElseThrow().id());
        assertTrue(options.hasTrustedDevices());
        assertFalse(options.bridgeEligible());
    }

    @Test
    void whenJsonIsNotAnObjectThenEmpty() {
        assertEquals(Optional.empty(), MfaOptionsParser.fromJson("<html>"));
        assertEquals(Optional.empty(), MfaOptionsParser.fromJson("[1]"));
    }
}
