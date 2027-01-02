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
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

import com.google.gson.Gson;

/**
 * Tests for {@link ImmichMemoryParser}.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class ImmichMemoryParserTest {

    private final Gson gson = new Gson();

    @Test
    public void extractsOnThisDayImageAssetsAndYearsAgo() throws Exception {
        String json = """
                [
                  {
                    "type": "on_this_day",
                    "data": { "year": 2019 },
                    "assets": [
                      { "id": "photo-1", "type": "IMAGE" },
                      { "id": "clip-1", "type": "VIDEO" }
                    ]
                  },
                  {
                    "type": "on_this_day",
                    "data": { "year": 2021 },
                    "assets": [
                      { "id": "photo-2", "type": "IMAGE" }
                    ]
                  }
                ]
                """;

        List<ImmichSlide> slides = ImmichMemoryParser.parse(gson, json, 2026);

        assertThat(slides, hasSize(2));
        assertThat(slides.get(0).assetId(), is("photo-1"));
        assertThat(slides.get(0).yearsAgo(), is(7));
        assertThat(slides.get(1).assetId(), is("photo-2"));
        assertThat(slides.get(1).yearsAgo(), is(5));
    }

    @Test
    public void skipsBlankAssetIdsAndUnknownMemoryTypes() throws Exception {
        String json = """
                [
                  {
                    "type": "on_this_day",
                    "data": { "year": 2020 },
                    "assets": [
                      { "id": "", "type": "IMAGE" },
                      { "type": "IMAGE" }
                    ]
                  },
                  {
                    "type": "favorite",
                    "assets": [
                      { "id": "should-skip", "type": "IMAGE" }
                    ]
                  }
                ]
                """;

        List<ImmichSlide> slides = ImmichMemoryParser.parse(gson, json, 2026);

        assertThat(slides, hasSize(0));
    }

    @Test
    public void emptyPoolWhenImmichReturnsNoMemories() throws Exception {
        List<ImmichSlide> slides = ImmichMemoryParser.parse(gson, "[]", 2026);

        assertThat(slides, hasSize(0));
    }

    @Test
    public void rejectsMalformedJson() {
        assertThrows(ImmichApiException.class, () -> ImmichMemoryParser.parse(gson, "{not-json", 2026));
    }
}
