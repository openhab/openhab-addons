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
 * One Immich memory bucket from {@code GET /api/memories}.
 *
 * @author Zachary Christiansen - Initial contribution
 */
public class ImmichMemory {

    @SerializedName("type")
    public @Nullable String type;

    @SerializedName("data")
    public @Nullable ImmichMemoryData data;

    @SerializedName("assets")
    public @Nullable List<ImmichAsset> assets;
}
