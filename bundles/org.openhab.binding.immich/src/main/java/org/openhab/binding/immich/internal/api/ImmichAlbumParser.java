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
package org.openhab.binding.immich.internal.api;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.immich.internal.api.dto.ImmichAlbum;
import org.openhab.binding.immich.internal.api.dto.ImmichAlbumSummary;
import org.openhab.binding.immich.internal.api.dto.ImmichAsset;
import org.openhab.binding.immich.internal.api.dto.ImmichSearchAssets;
import org.openhab.binding.immich.internal.api.dto.ImmichSearchResponse;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

/**
 * Parses Immich album JSON into discovery summaries and a slideshow photo pool.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public final class ImmichAlbumParser {

    static final int MAX_ALBUM_PHOTOS = 500;

    private static final Type ALBUM_LIST_TYPE = TypeToken.getParameterized(List.class, ImmichAlbumSummary.class)
            .getType();
    private static final String TYPE_IMAGE = "IMAGE";

    private ImmichAlbumParser() {
    }

    public static List<ImmichAlbumSummary> parseSummaries(Gson gson, String json) throws ImmichApiException {
        List<ImmichAlbumSummary> albums;
        try {
            albums = gson.fromJson(json, ALBUM_LIST_TYPE);
        } catch (JsonSyntaxException e) {
            throw new ImmichApiException("Could not parse Immich albums response", e);
        }
        if (albums == null) {
            return List.of();
        }

        List<ImmichAlbumSummary> result = new ArrayList<>();
        for (ImmichAlbumSummary album : albums) {
            String id = album.id;
            if (id == null || id.isBlank()) {
                continue;
            }
            result.add(album);
        }
        return List.copyOf(result);
    }

    /**
     * Body for {@code POST /api/search/metadata} to list photos in one album. Immich v4 removed {@code assets} from
     * {@code GET /api/albums/{id}}.
     */
    public static String searchAlbumRequestJson(String albumId) {
        JsonArray any = new JsonArray();
        any.add(albumId);
        JsonObject albumIds = new JsonObject();
        albumIds.add("any", any);
        JsonObject filter = new JsonObject();
        filter.add("albumIds", albumIds);
        JsonObject root = new JsonObject();
        root.addProperty("size", MAX_ALBUM_PHOTOS);
        root.add("filter", filter);
        return root.toString();
    }

    public static List<String> parseSearchImageAssetIds(Gson gson, String json) throws ImmichApiException {
        ImmichSearchResponse response;
        try {
            response = gson.fromJson(json, ImmichSearchResponse.class);
        } catch (JsonSyntaxException e) {
            throw new ImmichApiException("Could not parse Immich album search response", e);
        }
        if (response == null) {
            return List.of();
        }
        ImmichSearchAssets assets = response.assets;
        if (assets == null) {
            return List.of();
        }
        return imageIds(assets.items);
    }

    public static List<String> parseImageAssetIds(Gson gson, String json) throws ImmichApiException {
        ImmichAlbum album;
        try {
            album = gson.fromJson(json, ImmichAlbum.class);
        } catch (JsonSyntaxException e) {
            throw new ImmichApiException("Could not parse Immich album response", e);
        }
        if (album == null) {
            return List.of();
        }
        return imageIds(album.assets);
    }

    private static List<String> imageIds(@Nullable List<ImmichAsset> assets) {
        if (assets == null) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        for (ImmichAsset asset : assets) {
            if (ids.size() >= MAX_ALBUM_PHOTOS) {
                break;
            }
            String id = asset.id;
            if (id == null || id.isBlank()) {
                continue;
            }
            if (!TYPE_IMAGE.equalsIgnoreCase(asset.type)) {
                continue;
            }
            ids.add(id);
        }
        return List.copyOf(ids);
    }
}
