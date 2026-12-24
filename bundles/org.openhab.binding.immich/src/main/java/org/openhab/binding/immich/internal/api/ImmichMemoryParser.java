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
import org.openhab.binding.immich.internal.api.dto.ImmichAsset;
import org.openhab.binding.immich.internal.api.dto.ImmichMemory;
import org.openhab.binding.immich.internal.api.dto.ImmichMemoryData;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

/**
 * Parses Immich memories JSON into a slideshow pool.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public final class ImmichMemoryParser {

    private static final Type MEMORY_LIST_TYPE = TypeToken.getParameterized(List.class, ImmichMemory.class).getType();
    private static final String TYPE_ON_THIS_DAY = "on_this_day";
    private static final String TYPE_VIDEO = "VIDEO";

    private ImmichMemoryParser() {
    }

    public static List<ImmichSlide> parse(Gson gson, String json, int currentYear) throws ImmichApiException {
        List<ImmichMemory> memories;
        try {
            memories = gson.fromJson(json, MEMORY_LIST_TYPE);
        } catch (JsonSyntaxException e) {
            throw new ImmichApiException("Could not parse Immich memories response", e);
        }
        if (memories == null) {
            return List.of();
        }

        List<ImmichSlide> slides = new ArrayList<>();
        for (ImmichMemory memory : memories) {
            if (memory.type != null && !TYPE_ON_THIS_DAY.equalsIgnoreCase(memory.type)) {
                continue;
            }
            int yearsAgo = yearsAgo(memory.data, currentYear);
            List<ImmichAsset> assets = memory.assets;
            if (assets == null) {
                continue;
            }
            for (ImmichAsset asset : assets) {
                String id = asset.id;
                if (id == null || id.isBlank()) {
                    continue;
                }
                if (TYPE_VIDEO.equalsIgnoreCase(asset.type)) {
                    continue;
                }
                slides.add(new ImmichSlide(id, yearsAgo));
            }
        }
        return List.copyOf(slides);
    }

    private static int yearsAgo(@Nullable ImmichMemoryData data, int currentYear) {
        if (data == null || data.year <= 0) {
            return 0;
        }
        return Math.max(0, currentYear - data.year);
    }
}
