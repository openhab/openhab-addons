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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Spotify Web Api search result data class.
 *
 * @author Thomas Lauterbach - Initial contribution
 */
@NonNullByDefault
public class SearchResult {
    private @Nullable Paging<Item> tracks;
    private @Nullable Paging<Album> albums;
    private @Nullable Paging<Artist> artists;
    private @Nullable Paging<Playlist> playlists;

    /**
     * Flattens the search result into a list of maps with the keys {@code type}, {@code name}, {@code uri} and
     * {@code artists} (comma separated, empty for artists and playlists). The results are ordered by the order of the
     * given types and, per type, in the order returned by Spotify. Spotify can return {@code null} entries (e.g. for
     * playlists that are not available), these are skipped.
     *
     * @param types the requested types in the order the results should be returned
     * @return flattened list of results
     */
    public List<Map<String, String>> toList(List<String> types) {
        final List<Map<String, String>> result = new ArrayList<>();

        for (final String type : types) {
            switch (type) {
                case "track":
                    items(tracks).forEach(t -> add(result, "track", t.getName(), t.getUri(), t.getArtists()));
                    break;
                case "album":
                    items(albums).forEach(a -> add(result, "album", a.getName(), a.getUri(), a.getArtists()));
                    break;
                case "artist":
                    items(artists).forEach(a -> add(result, "artist", a.getName(), a.getUri(), null));
                    break;
                case "playlist":
                    items(playlists).forEach(p -> add(result, "playlist", p.getName(), p.getUri(), null));
                    break;
                default:
                    break;
            }
        }
        return result;
    }

    private static <T> List<T> items(@Nullable Paging<T> paging) {
        final List<T> items = paging == null ? null : paging.getItems();

        return items == null ? Collections.emptyList()
                : items.stream().filter(Objects::nonNull).collect(Collectors.toList());
    }

    private static void add(List<Map<String, String>> result, String type, @Nullable String name, @Nullable String uri,
            @Nullable List<Artist> artists) {
        if (uri == null || uri.isEmpty()) {
            return;
        }
        final String artistNames = artists == null ? ""
                : artists.stream().filter(Objects::nonNull).map(Artist::getName).filter(Objects::nonNull)
                        .collect(Collectors.joining(", "));

        result.add(Map.of("type", type, "name", name == null ? "" : name, "uri", uri, "artists", artistNames));
    }
}
