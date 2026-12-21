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
package org.openhab.binding.spotify.internal.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests the JSON body of play requests built by {@link SpotifyApi}.
 *
 * @author Thomas Lauterbach - Initial contribution
 */
@NonNullByDefault
public class SpotifyApiPlayBodyTest {

    private Locale defaultLocale = Locale.ROOT;

    @BeforeEach
    @SuppressWarnings("PMD.SetDefaultLocale") // The regression only shows under a locale with non-ASCII digits
    public void setUp() {
        defaultLocale = Locale.getDefault(Locale.Category.FORMAT);
        // A locale whose default digits (Arabic-Indic) are not valid in JSON numbers
        Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("ar-EG"));
    }

    @AfterEach
    @SuppressWarnings("PMD.SetDefaultLocale")
    public void tearDown() {
        Locale.setDefault(Locale.Category.FORMAT, defaultLocale);
    }

    @Test
    public void contextUriBodyIsValidJsonInAnyLocale() {
        String body = SpotifyApi.playTrackBody("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M", 3, 45000);

        assertEquals(
                "{\"context_uri\":\"spotify:playlist:37i9dQZF1DXcBWIGoYBM5M\",\"offset\":{\"position\":3},\"position_ms\":45000}",
                body);
        JsonObject json = JsonParser.parseString(body).getAsJsonObject();
        assertEquals(3, json.getAsJsonObject("offset").get("position").getAsInt());
        assertEquals(45000, json.get("position_ms").getAsInt());
    }

    @Test
    public void trackUrisBodyIsValidJsonInAnyLocale() {
        String body = SpotifyApi.playTrackBody("spotify:track:1,spotify:track:2", 1, 1200);

        assertEquals(
                "{\"uris\":[\"spotify:track:1\",\"spotify:track:2\"],\"offset\":{\"position\":1},\"position_ms\":1200}",
                body);
        JsonObject json = JsonParser.parseString(body).getAsJsonObject();
        assertEquals(2, json.getAsJsonArray("uris").size());
        assertEquals(1200, json.get("position_ms").getAsInt());
    }
}
