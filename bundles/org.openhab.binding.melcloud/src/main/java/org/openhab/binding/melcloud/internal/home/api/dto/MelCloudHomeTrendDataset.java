/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.melcloud.internal.home.api.dto;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;

import com.google.gson.annotations.SerializedName;

/**
 * One dataset in a {@code report/v1/trendsummary} report (see {@link MelCloudHomeTrendSummaryReport}).
 * {@code label} is a translation-key-like string; the outdoor temperature series contains {@code OUTDOOR_TEMPERATURE}.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public class MelCloudHomeTrendDataset {

    @SerializedName(value = "label", alternate = "Label")
    public String label = "";
    @SerializedName(value = "data", alternate = "Data")
    public List<MelCloudHomeTrendDataPoint> data = List.of();
}
