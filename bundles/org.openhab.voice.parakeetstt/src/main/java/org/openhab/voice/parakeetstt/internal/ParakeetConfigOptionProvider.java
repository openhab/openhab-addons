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

import static org.openhab.voice.parakeetstt.internal.ParakeetSTTConstants.*;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.config.core.ConfigOptionProvider;
import org.openhab.core.config.core.ParameterOption;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.jvoiceproject.parakeet.util.GgufMetadata;
import io.github.jvoiceproject.parakeet.util.GgufMetadataReader;

/**
 * The {@link ParakeetConfigOptionProvider} provides the models in the Parakeet model directory and the built-in
 * models available for download as options for the ASR and VAD model configuration parameters.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
@Component(service = ConfigOptionProvider.class)
public class ParakeetConfigOptionProvider implements ConfigOptionProvider {
    private static final List<DownloadableModel> DOWNLOADABLE_MODELS = List.of(
            new DownloadableModel(PARAM_MODEL_NAME, "nemotron-3.5-asr-streaming-0.6b-q8_0.gguf",
                    "Nemotron 3.5 ASR Streaming 0.6B (984 MB download)"),
            new DownloadableModel(PARAM_MODEL_NAME, "tdt-0.6b-v3-q8_0.gguf", "Parakeet TDT 0.6B v3 (941 MB download)"),
            new DownloadableModel(PARAM_VAD_MODEL_NAME, DEFAULT_VAD_MODEL, "Silero VAD (2 MB download)"));

    private final Logger logger = LoggerFactory.getLogger(ParakeetConfigOptionProvider.class);
    private final Path parakeetFolder;
    private final GgufMetadataReader ggufMetadataReader;

    @Activate
    public ParakeetConfigOptionProvider() {
        this(PARAKEET_FOLDER, new GgufMetadataReader());
    }

    // Constructor for unit tests
    ParakeetConfigOptionProvider(Path parakeetFolder, GgufMetadataReader ggufMetadataReader) {
        this.parakeetFolder = parakeetFolder;
        this.ggufMetadataReader = ggufMetadataReader;
    }

    @Override
    public @Nullable Collection<ParameterOption> getParameterOptions(URI uri, String param, @Nullable String context,
            @Nullable Locale locale) {
        if (!CONFIG_URI.equals(uri.toString())) {
            return null;
        }
        if (!PARAM_MODEL_NAME.equals(param) && !PARAM_VAD_MODEL_NAME.equals(param)) {
            return null;
        }
        Stream<ParameterOption> downloadableOptions = DOWNLOADABLE_MODELS.stream() //
                .filter(model -> model.param().equals(param)) //
                .filter(model -> !Files.exists(parakeetFolder.resolve(model.filename()))) //
                .map(model -> new ParameterOption(model.filename(), model.label()));
        return Stream.concat(getLocalOptions(param).stream(), downloadableOptions).toList();
    }

    private List<ParameterOption> getLocalOptions(String param) {
        if (!Files.isDirectory(parakeetFolder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(parakeetFolder)) {
            return files.filter(Files::isRegularFile) //
                    .filter(path -> path.getFileName().toString().endsWith(MODEL_EXTENSION)) //
                    .<@Nullable ModelOptionCandidate> map(path -> {
                        String filename = path.getFileName().toString();
                        GgufMetadata metadata;
                        try {
                            metadata = ggufMetadataReader.read(path);
                        } catch (IOException e) {
                            logger.warn("Unable to read Parakeet model metadata for '{}': {}", filename,
                                    e.getMessage());
                            return null;
                        }
                        return new ModelOptionCandidate(filename, metadata);
                    }).filter(Objects::nonNull) //
                    .filter(candidate -> matchesModelParameter(param, candidate)) //
                    .sorted(Comparator.comparing(ModelOptionCandidate::filename)) //
                    .map(candidate -> new ParameterOption(candidate.filename(), candidate.label())) //
                    .toList();
        } catch (IOException e) {
            logger.warn("Unable to list Parakeet models in {}: {}", parakeetFolder, e.getMessage());
            return List.of();
        }
    }

    private boolean matchesModelParameter(String param, ModelOptionCandidate candidate) {
        GgufMetadata metadata = candidate.metadata();
        if (metadata == null) {
            return true;
        }
        if (PARAM_MODEL_NAME.equals(param)) {
            return !metadata.isVadOnly();
        }
        if (PARAM_VAD_MODEL_NAME.equals(param)) {
            return !metadata.isAsr();
        }
        return true;
    }

    private record DownloadableModel(String param, String filename, String label) {
    }

    private record ModelOptionCandidate(String filename, @Nullable GgufMetadata metadata) {
        String label() {
            GgufMetadata localMetadata = metadata;
            if (localMetadata != null) {
                String name = localMetadata.name();
                if (name != null && !name.isBlank()) {
                    return name;
                }
            }
            return filename;
        }
    }
}
