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
 * Response body for {@code GET /api/server/storage}.
 *
 * @author Zachary Christiansen - Initial contribution
 */
public class ImmichServerStorage {

    @SerializedName("diskSizeRaw")
    public @Nullable Long diskSizeRaw;

    @SerializedName("diskAvailableRaw")
    public @Nullable Long diskAvailableRaw;

    @SerializedName("diskUseRaw")
    public @Nullable Long diskUseRaw;

    @SerializedName("diskUsagePercentage")
    public @Nullable Double diskUsagePercentage;
}
