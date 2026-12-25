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
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.immich.internal.api.dto.ImmichAlbumAssetIds;
import org.openhab.binding.immich.internal.api.dto.ImmichAssetUpload;
import org.openhab.binding.immich.internal.api.dto.ImmichBulkIdResponse;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

/**
 * Parses Immich asset-upload and album-attach JSON.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public final class ImmichUploadParser {

    private static final Type BULK_RESPONSE_LIST_TYPE = TypeToken
            .getParameterized(List.class, ImmichBulkIdResponse.class).getType();
    private static final String ERROR_DUPLICATE = "duplicate";

    private ImmichUploadParser() {
    }

    public static String parseAssetId(Gson gson, String json) throws ImmichApiException {
        ImmichAssetUpload upload;
        try {
            upload = gson.fromJson(json, ImmichAssetUpload.class);
        } catch (JsonSyntaxException e) {
            throw new ImmichApiException("Could not parse Immich upload response", e);
        }
        if (upload == null) {
            throw new ImmichApiException("Immich upload response did not include an asset id");
        }
        String id = upload.id;
        if (id == null || id.isBlank()) {
            throw new ImmichApiException("Immich upload response did not include an asset id");
        }
        return id;
    }

    public static String albumAttachRequestJson(Gson gson, String assetId) {
        ImmichAlbumAssetIds body = new ImmichAlbumAssetIds();
        body.ids = List.of(assetId);
        return gson.toJson(body);
    }

    public static void parseAlbumAttach(Gson gson, String json) throws ImmichApiException {
        if (json.isBlank()) {
            return;
        }
        JsonElement element;
        try {
            element = JsonParser.parseString(json);
        } catch (JsonSyntaxException e) {
            throw new ImmichApiException("Could not parse Immich album-attach response", e);
        }
        if (!element.isJsonArray()) {
            return;
        }
        List<ImmichBulkIdResponse> results;
        try {
            results = gson.fromJson(element, BULK_RESPONSE_LIST_TYPE);
        } catch (JsonSyntaxException e) {
            throw new ImmichApiException("Could not parse Immich album-attach response", e);
        }
        if (results == null) {
            return;
        }
        for (ImmichBulkIdResponse result : results) {
            if (isAttachFailure(result)) {
                String error = result.error;
                throw new ImmichApiException(
                        "Could not add asset to Immich album" + (error == null || error.isBlank() ? "" : ": " + error));
            }
        }
    }

    private static boolean isAttachFailure(ImmichBulkIdResponse result) {
        Boolean success = result.success;
        if (success == null || success.booleanValue()) {
            return false;
        }
        String error = result.error;
        return error == null || !ERROR_DUPLICATE.equalsIgnoreCase(error);
    }
}
