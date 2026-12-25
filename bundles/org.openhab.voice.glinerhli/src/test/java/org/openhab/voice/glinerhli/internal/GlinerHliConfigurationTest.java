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
package org.openhab.voice.glinerhli.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.openhab.core.config.core.Configuration;
import org.openhab.voice.glinerhli.internal.embedding.EmbeddingPooling;
import org.openhab.voice.glinerhli.internal.extraction.GlinerMode;

/**
 * Tests for {@link GlinerHliConfiguration}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class GlinerHliConfigurationTest {

    private static final GlinerHliConfiguration DEFAULTS = new GlinerHliConfiguration();

    private static GlinerHliConfiguration with(String key, Object value) {
        return new Configuration(Map.of(key, value)).as(GlinerHliConfiguration.class);
    }

    @Test
    void mapsOsgiConfigurationStringsToEnums() {
        GlinerHliConfiguration parsed = new Configuration(
                Map.of("glinerMode", "GLINER_NER_ONLY", "embeddingPooling", "MEAN")).as(GlinerHliConfiguration.class);

        assertEquals(GlinerMode.GLINER_NER_ONLY, parsed.glinerMode);
        assertEquals(EmbeddingPooling.MEAN, parsed.embeddingPooling);
    }

    @Test
    void disablesLockCommandsByDefault() {
        assertFalse(DEFAULTS.enableLockCommands);
        assertTrue(with("enableLockCommands", true).enableLockCommands);
    }

    @Test
    void keepsModelsForAnUnchangedConfiguration() {
        assertFalse(DEFAULTS.requiresModelReload(new GlinerHliConfiguration()));
    }

    static Stream<Arguments> modelSettings() {
        return Stream.of(Arguments.of("autoDownloadModels", false), Arguments.of("modelBasePath", "/models"),
                Arguments.of("glinerRepoId", "test/gliner"), Arguments.of("glinerRepoRevision", "main"),
                Arguments.of("glinerVariant", "fp32"), Arguments.of("glinerMode", "GLINER_NER_ONLY"),
                Arguments.of("embeddingRepoId", "test/embedding"), Arguments.of("embeddingRepoRevision", "main"),
                Arguments.of("embeddingModelRelPath", "onnx/model.onnx"), Arguments.of("embeddingPooling", "MEAN"),
                Arguments.of("embeddingDimension", 768), Arguments.of("embeddingDocPrefix", "passage: "),
                Arguments.of("embeddingQueryPrefix", "query: "));
    }

    @ParameterizedTest
    @MethodSource("modelSettings")
    void reloadsModelsForModelSettings(String key, Object value) {
        assertTrue(DEFAULTS.requiresModelReload(with(key, value)));
    }

    static Stream<Arguments> inPlaceSettings() {
        return Stream.of(Arguments.of("confidenceThreshold", 0.8), Arguments.of("similarityThreshold", 0.8),
                Arguments.of("enableLockCommands", true));
    }

    @ParameterizedTest
    @MethodSource("inPlaceSettings")
    void keepsModelsForOtherSettings(String key, Object value) {
        assertFalse(DEFAULTS.requiresModelReload(with(key, value)));
    }
}
