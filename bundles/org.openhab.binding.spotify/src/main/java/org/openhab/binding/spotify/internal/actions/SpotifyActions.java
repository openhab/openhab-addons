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

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.spotify.internal.api.SpotifyApi;
import org.openhab.binding.spotify.internal.handler.SpotifyBridgeHandler;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.ActionOutput;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ServiceScope;

/**
 * Spotify Rule Actions.
 *
 * @author Hilbrand Bouwkamp - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = SpotifyActions.class)
@ThingActionsScope(name = "spotify")
@NonNullByDefault
public class SpotifyActions implements ThingActions, ThingHandlerService {

    static final List<String> SEARCH_TYPES = List.of("track", "album", "artist", "playlist");
    static final int SEARCH_DEFAULT_LIMIT = 5;
    static final int SEARCH_MAX_LIMIT = 50;

    private final LocaleProvider localeProvider;
    private @Nullable ThingHandler handler;

    @Activate
    public SpotifyActions(@Reference LocaleProvider localeProvider) {
        this.localeProvider = localeProvider;
    }

    /**
     * Play a context uri (track or other) on the current active device (if null is passed for deviceID) or the given
     * device at the given offset and/or position in milliseconds.
     *
     * @param contextUri context uri (track or other)
     * @param deviceId Id of the device to play on, or current device if given null
     * @param offset Offset in the list, default 0.
     * @param positionMs position in the track in milliseconds, default 0,
     */
    @RuleAction(label = "@text/actions.play.label", description = "@text/actions.play.description")
    public void play(
            @ActionInput(name = "contextUri", label = "@text/actions.play.context_uri.label", description = "@text/actions.play.context_uri.description", type = "java.lang.String", required = true) String contextUri,
            @ActionInput(name = "deviceId", label = "@text/actions.play.device_id.label", description = "@text/actions.play.device_id.description", type = "java.lang.String", defaultValue = "") @Nullable String deviceId,
            @ActionInput(name = "offset", label = "@text/actions.play.offset.label", description = "@text/actions.play.offset.description", type = "java.lang.Integer", defaultValue = "0") final int offset,
            @ActionInput(name = "positionMs", label = "@text/actions.play.positions_ms.label", description = "@text/actions.play.positions_ms.description", type = "java.lang.Integer", defaultValue = "0") final int positionMs) {
        ((SpotifyBridgeHandler) getThingHandler()).getSpotifyApi().playTrack(deviceId == null ? "" : deviceId,
                contextUri, offset, positionMs);
    }

    /**
     * Play a context uri (track or other) on the current active device.
     *
     * @param actions Spotify Actions object.
     * @param contextUri context uri (track or other)
     */
    public static void play(ThingActions actions, String contextUri) {
        ((SpotifyActions) actions).play(contextUri, null, 0, 0);
    }

    /**
     * Play a context uri (track or other) on the current active device at the given offset and/or position in
     * milliseconds.
     *
     * @param actions Spotify Actions object.
     * @param contextUri context uri (track or other)
     * @param offset Offset in the list, default 0.
     * @param positionMs position in the track in milliseconds, default 0,
     */
    public static void play(ThingActions actions, String contextUri, final int offset, final int positionMs) {
        ((SpotifyActions) actions).play(contextUri, null, positionMs, positionMs);
    }

    /**
     * Play a context uri (track or other) on the given device.
     *
     * @param actions Spotify Actions object.
     * @param contextUri context uri (track or other)
     * @param deviceId Id of the device to play on, or current device if given null
     */
    public static void play(ThingActions actions, String contextUri, @Nullable String deviceId) {
        ((SpotifyActions) actions).play(contextUri, deviceId, 0, 0);
    }

    /**
     * Play a context uri (track or other) on the current active device (if null is passed for deviceID) or the given
     * device at the given offset and/or position in milliseconds.
     *
     * @param actions Spotify Actions object.
     * @param contextUri context uri (track or other)
     * @param deviceId Id of the device to play on, or current device if given null
     * @param offset Offset in the list, default 0.
     * @param positionMs position in the track in milliseconds, default 0,
     */
    public static void play(ThingActions actions, String contextUri, @Nullable String deviceId, final int offset,
            final int positionMs) {
        ((SpotifyActions) actions).play(contextUri, deviceId, positionMs, positionMs);
    }

    /**
     * Search the Spotify catalog for tracks, albums, artists and/or playlists.
     *
     * @param query search query, e.g. an album or artist name
     * @param types comma separated list of types to search for (track, album, artist, playlist). The results are
     *            returned in this order. If empty all types are searched.
     * @param limit maximum number of results per type (1-50), default 5
     * @param market country whose catalog is searched (ISO 3166-1 alpha-2 code). If empty the region of the openHAB
     *            regional settings is used.
     * @return list of results, each a map with the keys type, name, uri and artists. The uri can be passed to the play
     *         action or to the trackPlay channel.
     */
    @RuleAction(label = "@text/actions.search.label", description = "@text/actions.search.description")
    public @ActionOutput(name = "result", label = "@text/actions.search.result.label", type = "java.util.List<java.util.Map<java.lang.String, java.lang.String>>") List<Map<String, String>> search(
            @ActionInput(name = "query", label = "@text/actions.search.query.label", description = "@text/actions.search.query.description", type = "java.lang.String", required = true) String query,
            @ActionInput(name = "types", label = "@text/actions.search.types.label", description = "@text/actions.search.types.description", type = "java.lang.String", defaultValue = "track,album,artist,playlist") @Nullable String types,
            @ActionInput(name = "limit", label = "@text/actions.search.limit.label", description = "@text/actions.search.limit.description", type = "java.lang.Integer", defaultValue = "5") final int limit,
            @ActionInput(name = "market", label = "@text/actions.search.market.label", description = "@text/actions.search.market.description", type = "java.lang.String", defaultValue = "") @Nullable String market) {
        if (query.isBlank()) {
            return List.of();
        }
        final List<String> searchTypes = parseTypes(types);
        final String searchMarket = resolveMarket(market, localeProvider.getLocale());
        final SpotifyApi spotifyApi = handler instanceof SpotifyBridgeHandler bridgeHandler
                ? bridgeHandler.getSpotifyApi()
                : null;

        if (spotifyApi == null) {
            throw new IllegalStateException("Spotify bridge is not initialized");
        }
        return spotifyApi.search(query.trim(), String.join(",", searchTypes), clampLimit(limit), searchMarket)
                .toList(searchTypes);
    }

    /**
     * Search the Spotify catalog for tracks, albums, artists and playlists.
     *
     * @param actions Spotify Actions object.
     * @param query search query
     * @return list of results, each a map with the keys type, name, uri and artists
     */
    public static List<Map<String, String>> search(ThingActions actions, String query) {
        return ((SpotifyActions) actions).search(query, null, SEARCH_DEFAULT_LIMIT, null);
    }

    /**
     * Search the Spotify catalog for the given types.
     *
     * @param actions Spotify Actions object.
     * @param query search query
     * @param types comma separated list of types to search for (track, album, artist, playlist)
     * @param limit maximum number of results per type (1-50)
     * @return list of results, each a map with the keys type, name, uri and artists
     */
    public static List<Map<String, String>> search(ThingActions actions, String query, @Nullable String types,
            int limit) {
        return ((SpotifyActions) actions).search(query, types, limit, null);
    }

    /**
     * Search the Spotify catalog for the given types in the given market.
     *
     * @param actions Spotify Actions object.
     * @param query search query
     * @param types comma separated list of types to search for (track, album, artist, playlist)
     * @param limit maximum number of results per type (1-50)
     * @param market ISO 3166-1 alpha-2 country code, or empty for the country of the openHAB regional settings
     * @return list of results, each a map with the keys type, name, uri and artists
     */
    public static List<Map<String, String>> search(ThingActions actions, String query, @Nullable String types,
            int limit, @Nullable String market) {
        return ((SpotifyActions) actions).search(query, types, limit, market);
    }

    static List<String> parseTypes(@Nullable String types) {
        if (types == null || types.isBlank()) {
            return SEARCH_TYPES;
        }
        final List<String> parsed = Arrays.stream(types.split(",")).map(t -> t.trim().toLowerCase(Locale.ROOT))
                .distinct().collect(Collectors.toList());
        final List<String> unsupported = parsed.stream().filter(t -> !SEARCH_TYPES.contains(t))
                .collect(Collectors.toList());

        if (!unsupported.isEmpty() || parsed.isEmpty()) {
            throw new IllegalArgumentException(
                    "Unsupported Spotify search type(s) " + unsupported + ", supported are " + SEARCH_TYPES);
        }
        return parsed;
    }

    /**
     * Returns the market to search in: the given country code, or if empty the country of the given locale. Returns
     * null if neither is a country code (no region configured in the regional settings); the market is then omitted
     * and Spotify's default applies.
     */
    static @Nullable String resolveMarket(@Nullable String market, @Nullable Locale locale) {
        if (market != null && !market.isBlank()) {
            final String code = market.trim().toUpperCase(Locale.ROOT);

            if (!code.matches("[A-Z]{2}")) {
                throw new IllegalArgumentException(
                        "Spotify market must be an ISO 3166-1 alpha-2 country code, e.g. DE, but was: " + market);
            }
            return code;
        }
        final String country = locale == null ? "" : locale.getCountry();

        return country.matches("[A-Z]{2}") ? country : null;
    }

    static int clampLimit(int limit) {
        return limit <= 0 ? SEARCH_DEFAULT_LIMIT : Math.min(limit, SEARCH_MAX_LIMIT);
    }

    @Override
    public void setThingHandler(ThingHandler handler) {
        this.handler = handler;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }
}
