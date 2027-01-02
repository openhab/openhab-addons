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
package org.openhab.binding.spotify.internal.api.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link SearchResult}.
 *
 * @author Thomas Lauterbach - Initial contribution
 */
@NonNullByDefault
public class SearchResultTest {

    private static final String RESPONSE = """
            {
              "tracks": {"items": [
                {"name": "Song", "uri": "spotify:track:t1", "type": "track",
                 "artists": [{"name": "Artist A"}, {"name": "Artist B"}]}
              ]},
              "albums": {"items": [
                {"name": "Album", "uri": "spotify:album:a1", "type": "album", "artists": [{"name": "Artist A"}]}
              ]},
              "artists": {"items": [
                {"name": "Artist A", "uri": "spotify:artist:r1", "type": "artist"}
              ]},
              "playlists": {"items": [
                null,
                {"name": "Playlist", "uri": "spotify:playlist:p1"}
              ]}
            }
            """;

    private SearchResult parse(String json) {
        return Objects.requireNonNull(ModelUtil.gsonInstance().fromJson(json, SearchResult.class));
    }

    @Test
    public void flattensResultsInRequestedTypeOrder() {
        List<Map<String, String>> result = parse(RESPONSE).toList(List.of("playlist", "album", "track", "artist"));

        assertEquals(4, result.size());
        assertEquals(Map.of("type", "playlist", "name", "Playlist", "uri", "spotify:playlist:p1", "artists", ""),
                result.get(0));
        assertEquals(Map.of("type", "album", "name", "Album", "uri", "spotify:album:a1", "artists", "Artist A"),
                result.get(1));
        assertEquals(
                Map.of("type", "track", "name", "Song", "uri", "spotify:track:t1", "artists", "Artist A, Artist B"),
                result.get(2));
        assertEquals("spotify:artist:r1", result.get(3).get("uri"));
    }

    @Test
    public void skipsNullEntriesAndUnrequestedTypes() {
        List<Map<String, String>> result = parse(RESPONSE).toList(List.of("playlist"));

        assertEquals(1, result.size());
        assertEquals("spotify:playlist:p1", result.get(0).get("uri"));
    }

    @Test
    public void handlesMissingSections() {
        assertTrue(parse("{}").toList(List.of("track", "album", "artist", "playlist")).isEmpty());
        assertTrue(parse("{\"albums\": {}}").toList(List.of("album")).isEmpty());
        assertTrue(new SearchResult().toList(List.of("track")).isEmpty());
    }
}
