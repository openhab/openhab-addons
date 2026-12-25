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
package org.openhab.binding.spotify.internal.actions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for the search parameter handling of {@link SpotifyActions}.
 *
 * @author Thomas Lauterbach - Initial contribution
 */
@NonNullByDefault
public class SpotifyActionsTest {

    @Test
    public void parseTypesDefaultsToAllTypes() {
        assertEquals(SpotifyActions.SEARCH_TYPES, SpotifyActions.parseTypes(null));
        assertEquals(SpotifyActions.SEARCH_TYPES, SpotifyActions.parseTypes(" "));
    }

    @Test
    public void parseTypesNormalizesAndKeepsOrder() {
        assertEquals(List.of("album", "playlist"), SpotifyActions.parseTypes(" Album, playlist ,album"));
    }

    @Test
    public void parseTypesRejectsUnsupportedTypes() {
        assertThrows(IllegalArgumentException.class, () -> SpotifyActions.parseTypes("album,show"));
        assertThrows(IllegalArgumentException.class, () -> SpotifyActions.parseTypes(","));
    }

    @Test
    public void clampLimit() {
        assertEquals(SpotifyActions.SEARCH_DEFAULT_LIMIT, SpotifyActions.clampLimit(0));
        assertEquals(10, SpotifyActions.clampLimit(10));
        assertEquals(SpotifyActions.SEARCH_MAX_LIMIT, SpotifyActions.clampLimit(500));
    }

    @Test
    public void resolveMarketPrefersExplicitCode() {
        assertEquals("AT", SpotifyActions.resolveMarket(" at ", Locale.GERMANY));
    }

    @Test
    public void resolveMarketFallsBackToLocaleCountry() {
        assertEquals("DE", SpotifyActions.resolveMarket("", Locale.GERMANY));
        assertEquals("DE", SpotifyActions.resolveMarket(null, Locale.GERMANY));
    }

    @Test
    public void resolveMarketWithoutCountryIsNull() {
        assertNull(SpotifyActions.resolveMarket(null, Locale.GERMAN));
        assertNull(SpotifyActions.resolveMarket(null, null));
    }

    @Test
    public void resolveMarketRejectsInvalidCode() {
        assertThrows(IllegalArgumentException.class, () -> SpotifyActions.resolveMarket("DEU", Locale.GERMANY));
    }
}
