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

import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.spotify.internal.handler.SpotifyDeviceHandler;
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
 * Spotify device Rule Actions.
 *
 * @author Thomas Lauterbach - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = SpotifyDeviceActions.class)
@ThingActionsScope(name = "spotify")
@NonNullByDefault
public class SpotifyDeviceActions implements ThingActions, ThingHandlerService {

    private final LocaleProvider localeProvider;
    private @Nullable ThingHandler handler;

    @Activate
    public SpotifyDeviceActions(@Reference LocaleProvider localeProvider) {
        this.localeProvider = localeProvider;
    }

    /**
     * Search the Spotify catalog and play the best match on this device.
     *
     * @param query search query, e.g. an album or artist name
     * @param types comma separated list of types to search for (track, album, artist, playlist). The first result of
     *            the first type with a result is played. If empty all types are searched in this order.
     * @param market country whose catalog is searched (ISO 3166-1 alpha-2 code). If empty the region of the openHAB
     *            regional settings is used.
     * @return the search result that is played (keys type, name, uri and artists) or an empty map if nothing was found
     */
    @RuleAction(label = "@text/actions.search_and_play.label", description = "@text/actions.search_and_play.description")
    public @ActionOutput(name = "result", label = "@text/actions.search_and_play.result.label", type = "java.util.Map<java.lang.String, java.lang.String>") Map<String, String> searchAndPlay(
            @ActionInput(name = "query", label = "@text/actions.search.query.label", description = "@text/actions.search.query.description", type = "java.lang.String", required = true) String query,
            @ActionInput(name = "types", label = "@text/actions.search.types.label", description = "@text/actions.search_and_play.types.description", type = "java.lang.String", defaultValue = "track,album,artist,playlist") @Nullable String types,
            @ActionInput(name = "market", label = "@text/actions.search.market.label", description = "@text/actions.search.market.description", type = "java.lang.String", defaultValue = "") @Nullable String market) {
        if (query.isBlank()) {
            return Map.of();
        }
        final List<String> searchTypes = SpotifyActions.parseTypes(types);
        final String searchMarket = SpotifyActions.resolveMarket(market, localeProvider.getLocale());

        if (handler instanceof SpotifyDeviceHandler deviceHandler) {
            return deviceHandler.searchAndPlay(query.trim(), searchTypes, searchMarket);
        }
        throw new IllegalStateException("Spotify device is not initialized");
    }

    /**
     * Search the Spotify catalog and play the best match on the device.
     *
     * @param actions Spotify device Actions object.
     * @param query search query
     * @return the search result that is played or an empty map if nothing was found
     */
    public static Map<String, String> searchAndPlay(ThingActions actions, String query) {
        return ((SpotifyDeviceActions) actions).searchAndPlay(query, null, null);
    }

    /**
     * Search the Spotify catalog for the given types and play the best match on the device.
     *
     * @param actions Spotify device Actions object.
     * @param query search query
     * @param types comma separated list of types to search for (track, album, artist, playlist)
     * @return the search result that is played or an empty map if nothing was found
     */
    public static Map<String, String> searchAndPlay(ThingActions actions, String query, @Nullable String types) {
        return ((SpotifyDeviceActions) actions).searchAndPlay(query, types, null);
    }

    /**
     * Search the Spotify catalog for the given types in the given market and play the best match on the device.
     *
     * @param actions Spotify device Actions object.
     * @param query search query
     * @param types comma separated list of types to search for (track, album, artist, playlist)
     * @param market ISO 3166-1 alpha-2 country code, or empty for the country of the openHAB regional settings
     * @return the search result that is played or an empty map if nothing was found
     */
    public static Map<String, String> searchAndPlay(ThingActions actions, String query, @Nullable String types,
            @Nullable String market) {
        return ((SpotifyDeviceActions) actions).searchAndPlay(query, types, market);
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
