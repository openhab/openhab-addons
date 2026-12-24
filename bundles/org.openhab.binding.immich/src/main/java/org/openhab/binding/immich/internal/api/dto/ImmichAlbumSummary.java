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
package org.openhab.binding.immich.internal.api.dto;

import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/**
 * One album from {@code GET /api/albums}.
 *
 * @author Zachary Christiansen - Initial contribution
 */
public class ImmichAlbumSummary {

    @SerializedName("id")
    public @Nullable String id;

    @SerializedName("albumName")
    public @Nullable String albumName;

    @SerializedName("description")
    public @Nullable String description;

    @SerializedName("assetCount")
    public @Nullable Integer assetCount;

    @SerializedName("albumThumbnailAssetId")
    public @Nullable String albumThumbnailAssetId;

    @SerializedName("shared")
    public @Nullable Boolean shared;
}
