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
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for {@link ImmichUploadParser}.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class ImmichUploadParserTest {

    private final Gson gson = new Gson();

    @Test
    public void parsesCreatedUploadId() throws Exception {
        String json = """
                { "id": "asset-123", "status": "created" }
                """;

        assertThat(ImmichUploadParser.parseAssetId(gson, json), is("asset-123"));
    }

    @Test
    public void parsesDuplicateUploadId() throws Exception {
        String json = """
                { "id": "asset-existing", "status": "duplicate" }
                """;

        assertThat(ImmichUploadParser.parseAssetId(gson, json), is("asset-existing"));
    }

    @Test
    public void rejectsUploadWithoutId() {
        assertThrows(ImmichApiException.class,
                () -> ImmichUploadParser.parseAssetId(gson, "{ \"status\": \"created\" }"));
        assertThrows(ImmichApiException.class, () -> ImmichUploadParser.parseAssetId(gson, "{ \"id\": \"\" }"));
        assertThrows(ImmichApiException.class, () -> ImmichUploadParser.parseAssetId(gson, "{not-json"));
    }

    @Test
    public void serializesAlbumAttachRequestIds() {
        String json = ImmichUploadParser.albumAttachRequestJson(gson, "asset-123");
        JsonObject body = JsonParser.parseString(json).getAsJsonObject();

        assertThat(body.getAsJsonArray("ids").size(), is(1));
        assertThat(body.getAsJsonArray("ids").get(0).getAsString(), is("asset-123"));
    }

    @Test
    public void acceptsSuccessfulAlbumAttach() {
        String json = """
                [ { "id": "asset-123", "success": true, "error": null } ]
                """;

        assertDoesNotThrow(() -> ImmichUploadParser.parseAlbumAttach(gson, json));
    }

    @Test
    public void acceptsDuplicateAlbumAttach() {
        String json = """
                [ { "id": "asset-123", "success": false, "error": "duplicate" } ]
                """;

        assertDoesNotThrow(() -> ImmichUploadParser.parseAlbumAttach(gson, json));
    }

    @Test
    public void acceptsLegacyAlbumObjectAttachResponse() {
        String json = """
                { "id": "album-family", "albumName": "Family" }
                """;

        assertDoesNotThrow(() -> ImmichUploadParser.parseAlbumAttach(gson, json));
        assertDoesNotThrow(() -> ImmichUploadParser.parseAlbumAttach(gson, ""));
    }

    @Test
    public void rejectsFailedAlbumAttach() {
        String json = """
                [ { "id": "asset-123", "success": false, "error": "no_permission" } ]
                """;

        ImmichApiException error = assertThrows(ImmichApiException.class,
                () -> ImmichUploadParser.parseAlbumAttach(gson, json));
        assertThat(error.getMessage(), containsString("no_permission"));
        assertThrows(ImmichApiException.class, () -> ImmichUploadParser.parseAlbumAttach(gson, "{not-json"));
    }
}
