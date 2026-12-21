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
package org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json;

import java.util.List;
import java.util.Objects;

import org.openhab.binding.ecovacs.internal.api.model.SavedMap;

import com.google.gson.annotations.SerializedName;

/**
 * @author Danny Baumann - Initial contribution
 */
public class CachedMapInfoReport {
    @SerializedName("enable")
    public int enable;

    @SerializedName("info")
    public List<CachedMapInfo> mapInfos;

    /**
     * @return the saved maps, without the unused map slots
     */
    public List<SavedMap> toSavedMaps() {
        if (mapInfos == null) {
            return List.of();
        }
        return mapInfos.stream().filter(Objects::nonNull)
                // the map in use is kept, as the "built" flag may be missing on other models
                .filter(info -> (info.built != 0 || info.used != 0) && info.mapId != null && !"0".equals(info.mapId))
                .map(info -> new SavedMap(info.mapId, info.name != null ? info.name : info.mapId, info.used != 0,
                        info.angle))
                .toList();
    }

    public static class CachedMapInfo {
        @SerializedName("mid")
        public String mapId;
        public int index;
        public int status;
        @SerializedName("using")
        public int used;
        public int built;
        public String name;
        public int angle;
    }
}
