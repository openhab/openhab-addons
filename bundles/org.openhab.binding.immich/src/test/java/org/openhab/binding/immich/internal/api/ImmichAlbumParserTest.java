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

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.immich.internal.api.dto.ImmichAlbumSummary;

import com.google.gson.Gson;

/**
 * Tests for {@link ImmichAlbumParser}.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class ImmichAlbumParserTest {

    private final Gson gson = new Gson();

    @Test
    public void parsesAlbumListNamesAndIds() throws Exception {
        String json = """
                [
                  {
                    "id": "album-family",
                    "albumName": "Family",
                    "description": "",
                    "assetCount": 42,
                    "albumThumbnailAssetId": "thumb-1",
                    "shared": false
                  },
                  {
                    "id": "album-trips",
                    "albumName": "Trips",
                    "assetCount": 3,
                    "shared": true
                  }
                ]
                """;

        List<ImmichAlbumSummary> albums = ImmichAlbumParser.parseSummaries(gson, json);

        assertThat(albums, hasSize(2));
        assertThat(albums.get(0).id, is("album-family"));
        assertThat(albums.get(0).albumName, is("Family"));
        assertThat(albums.get(0).assetCount, is(42));
        assertThat(albums.get(1).id, is("album-trips"));
        assertThat(albums.get(1).albumName, is("Trips"));
    }

    @Test
    public void skipsAlbumsWithBlankIds() throws Exception {
        String json = """
                [
                  { "id": "", "albumName": "Empty Id" },
                  { "albumName": "Missing Id" },
                  { "id": "keep-me", "albumName": "Keep" }
                ]
                """;

        List<ImmichAlbumSummary> albums = ImmichAlbumParser.parseSummaries(gson, json);

        assertThat(albums, hasSize(1));
        assertThat(albums.get(0).id, is("keep-me"));
    }

    @Test
    public void emptyAlbumListWhenImmichReturnsNone() throws Exception {
        assertThat(ImmichAlbumParser.parseSummaries(gson, "[]"), hasSize(0));
    }

    @Test
    public void extractsImageAssetsAndSkipsVideosAndBlankIds() throws Exception {
        String json = """
                {
                  "id": "album-family",
                  "albumName": "Family",
                  "assets": [
                    { "id": "photo-1", "type": "IMAGE" },
                    { "id": "clip-1", "type": "VIDEO" },
                    { "id": "", "type": "IMAGE" },
                    { "type": "IMAGE" },
                    { "id": "photo-2", "type": "image" }
                  ]
                }
                """;

        List<String> ids = ImmichAlbumParser.parseImageAssetIds(gson, json);

        assertThat(ids, hasSize(2));
        assertThat(ids.get(0), is("photo-1"));
        assertThat(ids.get(1), is("photo-2"));
    }

    @Test
    public void emptyPoolWhenAlbumHasNoImageAssets() throws Exception {
        String json = """
                {
                  "id": "album-empty",
                  "albumName": "Empty",
                  "assets": [
                    { "id": "clip-1", "type": "VIDEO" }
                  ]
                }
                """;

        assertThat(ImmichAlbumParser.parseImageAssetIds(gson, json), hasSize(0));
        assertThat(ImmichAlbumParser.parseImageAssetIds(gson, "{\"id\":\"album-empty\"}"), hasSize(0));
    }

    @Test
    public void capsAlbumPoolAt500Images() throws Exception {
        StringBuilder json = new StringBuilder("{\"id\":\"album-huge\",\"assets\":[");
        for (int i = 0; i < 501; i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append("{\"id\":\"photo-").append(i).append("\",\"type\":\"IMAGE\"}");
        }
        json.append("]}");

        List<String> ids = ImmichAlbumParser.parseImageAssetIds(gson, json.toString());

        assertThat(ids, hasSize(ImmichAlbumParser.MAX_ALBUM_PHOTOS));
        assertThat(ids.get(0), is("photo-0"));
        assertThat(ids.get(499), is("photo-499"));
    }

    @Test
    public void searchAlbumRequestUsesStructuredAlbumFilter() {
        String json = ImmichAlbumParser.searchAlbumRequestJson("779d5a7e-2a72-4ae7-af40-990fb2a1f725");
        assertThat(json.contains("\"any\""), is(true));
        assertThat(json.contains("779d5a7e-2a72-4ae7-af40-990fb2a1f725"), is(true));
        assertThat(json.contains("\"size\":" + ImmichAlbumParser.MAX_ALBUM_PHOTOS)
                || json.contains("\"size\": " + ImmichAlbumParser.MAX_ALBUM_PHOTOS), is(true));
    }

    @Test
    public void extractsImageAssetsFromSearchMetadataResponse() throws Exception {
        String json = """
                {
                  "assets": {
                    "items": [
                      { "id": "photo-1", "type": "IMAGE" },
                      { "id": "clip-1", "type": "VIDEO" },
                      { "id": "photo-2", "type": "IMAGE" }
                    ],
                    "count": 3,
                    "nextPage": null
                  }
                }
                """;

        List<String> ids = ImmichAlbumParser.parseSearchImageAssetIds(gson, json);

        assertThat(ids, hasSize(2));
        assertThat(ids.get(0), is("photo-1"));
        assertThat(ids.get(1), is("photo-2"));
    }

    @Test
    public void emptySearchPoolWhenAssetsObjectMissing() throws Exception {
        assertThat(ImmichAlbumParser.parseSearchImageAssetIds(gson, "{}"), hasSize(0));
        assertThat(ImmichAlbumParser.parseSearchImageAssetIds(gson, "{\"assets\":{}}"), hasSize(0));
    }

    @Test
    public void rejectsMalformedAlbumJson() {
        assertThrows(ImmichApiException.class, () -> ImmichAlbumParser.parseSummaries(gson, "{not-json"));
        assertThrows(ImmichApiException.class, () -> ImmichAlbumParser.parseImageAssetIds(gson, "{not-json"));
        assertThrows(ImmichApiException.class, () -> ImmichAlbumParser.parseSearchImageAssetIds(gson, "{not-json"));
    }
}
