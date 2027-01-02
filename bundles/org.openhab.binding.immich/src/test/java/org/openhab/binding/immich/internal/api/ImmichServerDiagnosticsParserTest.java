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
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.immich.internal.api.dto.ImmichServerStatistics;
import org.openhab.binding.immich.internal.api.dto.ImmichServerStorage;
import org.openhab.binding.immich.internal.api.dto.ImmichServerVersionCheck;

import com.google.gson.Gson;

/**
 * Gson parse tests for Immich server diagnostic JSON shapes.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class ImmichServerDiagnosticsParserTest {

    private final Gson gson = new Gson();

    @Test
    public void parsesStorageRawBytesAndPercentage() {
        String json = """
                {
                  "diskSizeRaw": 1099511627776,
                  "diskAvailableRaw": 549755813888,
                  "diskUseRaw": 549755813888,
                  "diskUsagePercentage": 12.3,
                  "diskSize": "1.0 TiB",
                  "diskAvailable": "512.0 GiB",
                  "diskUse": "512.0 GiB"
                }
                """;

        ImmichServerStorage storage = gson.fromJson(json, ImmichServerStorage.class);
        assertNotNull(storage);
        assertThat(storage.diskSizeRaw, is(1099511627776L));
        assertThat(storage.diskAvailableRaw, is(549755813888L));
        assertThat(storage.diskUseRaw, is(549755813888L));
        Double percentage = storage.diskUsagePercentage;
        assertNotNull(percentage);
        assertThat(percentage, is(closeTo(12.3, 0.0001)));
    }

    @Test
    public void parsesStatisticsPhotosVideosAndUsageBytes() {
        String json = """
                {
                  "photos": 1,
                  "videos": 2,
                  "usagePhotos": 123,
                  "usageVideos": 456,
                  "usage": 579
                }
                """;

        ImmichServerStatistics statistics = gson.fromJson(json, ImmichServerStatistics.class);
        assertNotNull(statistics);
        assertThat(statistics.photos, is(1));
        assertThat(statistics.videos, is(2));
        assertThat(statistics.usagePhotos, is(123L));
        assertThat(statistics.usageVideos, is(456L));
    }

    @Test
    public void parsesVersionCheckReleaseVersion() {
        String json = """
                {
                  "checkedAt": "2026-12-24T20:00:00.000Z",
                  "releaseVersion": "v2.1.0"
                }
                """;

        ImmichServerVersionCheck versionCheck = gson.fromJson(json, ImmichServerVersionCheck.class);
        assertNotNull(versionCheck);
        assertThat(versionCheck.releaseVersion, is("v2.1.0"));
    }

    @Test
    public void missingOptionalFieldsStayNull() {
        ImmichServerStorage storage = gson.fromJson("{}", ImmichServerStorage.class);
        ImmichServerStatistics statistics = gson.fromJson("{}", ImmichServerStatistics.class);
        ImmichServerVersionCheck versionCheck = gson.fromJson("{}", ImmichServerVersionCheck.class);
        assertNotNull(storage);
        assertNotNull(statistics);
        assertNotNull(versionCheck);
        assertThat(storage.diskSizeRaw, is(nullValue()));
        assertThat(statistics.photos, is(nullValue()));
        assertThat(versionCheck.releaseVersion, is(nullValue()));
    }
}
