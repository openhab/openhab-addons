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
package org.openhab.voice.parakeetstt.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.voice.parakeetstt.internal.ParakeetSTTConstants.*;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openhab.core.config.core.ParameterOption;

import io.github.jvoiceproject.parakeet.util.GgufMetadataReader;

/**
 * Unit tests for {@link ParakeetConfigOptionProvider}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class ParakeetConfigOptionProviderTest {
    private @TempDir @NonNullByDefault({}) Path tempDir;
    private @NonNullByDefault({}) ParakeetConfigOptionProvider optionProvider;

    @BeforeEach
    void setUp() {
        optionProvider = new ParakeetConfigOptionProvider(tempDir, new GgufMetadataReader());
    }

    @Test
    void getParameterOptionsScansParakeetFolderForGgufFiles() throws IOException {
        GgufTestFiles.create(tempDir, "parakeet-tdt-0.6b.gguf", null, null, null);
        GgufTestFiles.create(tempDir, "silero-vad-f16.gguf", null, null, null);
        Files.writeString(tempDir.resolve("readme.txt"), "readme");

        URI uri = URI.create(CONFIG_URI);
        Collection<ParameterOption> modelOptions = optionProvider.getParameterOptions(uri, PARAM_MODEL_NAME, null,
                Locale.ENGLISH);
        assertNotNull(modelOptions);
        List<String> values = modelOptions.stream().map(ParameterOption::getValue).toList();
        assertEquals(List.of("parakeet-tdt-0.6b.gguf", "silero-vad-f16.gguf"), values);

        Collection<ParameterOption> vadOptions = optionProvider.getParameterOptions(uri, PARAM_VAD_MODEL_NAME, null,
                Locale.ENGLISH);
        assertNotNull(vadOptions);
        assertEquals(List.of("parakeet-tdt-0.6b.gguf", "silero-vad-f16.gguf"),
                vadOptions.stream().map(ParameterOption::getValue).toList());

        assertNull(optionProvider.getParameterOptions(uri, "otherParam", null, Locale.ENGLISH));
        assertNull(
                optionProvider.getParameterOptions(URI.create("voice:other"), PARAM_MODEL_NAME, null, Locale.ENGLISH));
    }

    @Test
    void getParameterOptionsFiltersAndFormatsLabelsWithGgufMetadata() throws IOException {
        GgufTestFiles.create(tempDir, "parakeet-tdt-0.6b.gguf", "nvidia/parakeet-tdt-0.6b", "parakeet", List.of("en"));
        GgufTestFiles.create(tempDir, "silero-vad-f16.gguf", "Silero VAD v4", "silero_vad", null);
        GgufTestFiles.create(tempDir, "custom-model.gguf", null, null, null);

        URI uri = URI.create(CONFIG_URI);
        Collection<ParameterOption> modelOptions = optionProvider.getParameterOptions(uri, PARAM_MODEL_NAME, null,
                Locale.ENGLISH);
        assertNotNull(modelOptions);
        // VAD-only model should be filtered out from modelName options
        List<String> modelValues = modelOptions.stream().map(ParameterOption::getValue).toList();
        assertEquals(List.of("custom-model.gguf", "parakeet-tdt-0.6b.gguf"), modelValues);
        List<String> modelLabels = modelOptions.stream().map(ParameterOption::getLabel).toList();
        assertEquals(List.of("custom-model.gguf", "nvidia/parakeet-tdt-0.6b"), modelLabels);

        Collection<ParameterOption> vadOptions = optionProvider.getParameterOptions(uri, PARAM_VAD_MODEL_NAME, null,
                Locale.ENGLISH);
        assertNotNull(vadOptions);
        // ASR-only model should be filtered out from vadModelName options
        List<String> vadValues = vadOptions.stream().map(ParameterOption::getValue).toList();
        assertEquals(List.of("custom-model.gguf", "silero-vad-f16.gguf"), vadValues);
        List<String> vadLabels = vadOptions.stream().map(ParameterOption::getLabel).toList();
        assertEquals(List.of("custom-model.gguf", "Silero VAD v4"), vadLabels);
    }

    @Test
    void getParameterOptionsReturnsNoOptionsWithoutModelFolder() {
        ParakeetConfigOptionProvider missingFolderProvider = new ParakeetConfigOptionProvider(
                tempDir.resolve("missing"), new GgufMetadataReader());

        assertEquals(List.of(), missingFolderProvider.getParameterOptions(URI.create(CONFIG_URI), PARAM_MODEL_NAME,
                null, Locale.ENGLISH));
    }
}
