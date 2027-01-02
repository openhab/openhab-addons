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

import java.util.List;

import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/**
 * Album detail from {@code GET /api/albums/{id}}, including nested assets.
 *
 * @author Zachary Christiansen - Initial contribution
 */
public class ImmichAlbum {

    @SerializedName("id")
    public @Nullable String id;

    @SerializedName("albumName")
    public @Nullable String albumName;

    @SerializedName("assets")
    public @Nullable List<ImmichAsset> assets;
}
