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
package org.openhab.voice.glinerhli.internal.model.dto;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.annotations.SerializedName;

/**
 * DTO of the {@code gliner2_config.json} file describing a GLiNER 2 ONNX model bundle.
 *
 * @param specialTokens token IDs of the special tokens by their text, e.g. {@code [SEP_TEXT]}
 * @param onnxFiles the ONNX files by precision variant, e.g. {@code fp32}
 *
 * @author Florian Hotze - Initial contribution
 */
public record Gliner2ConfigDTO(@SerializedName("special_tokens") @Nullable Map<String, Long> specialTokens,
        @SerializedName("onnx_files") @Nullable Map<String, OnnxFiles> onnxFiles) {

    private static final Gson GSON = new Gson();

    /**
     * Repository-relative paths of the ONNX files of a precision variant.
     */
    public record OnnxFiles(@Nullable String encoder, @Nullable String boundary, @Nullable String classifier) {
    }

    /**
     * Reads the configuration from the given {@code gliner2_config.json} file.
     *
     * @throws IOException if the file cannot be read or parsed
     */
    public static Gliner2ConfigDTO read(Path configPath) throws IOException {
        try (Reader reader = Files.newBufferedReader(configPath)) {
            if (!(JsonParser.parseReader(reader) instanceof JsonObject json)) {
                throw new IOException("Not a JSON object: " + configPath);
            }
            return GSON.fromJson(json, Gliner2ConfigDTO.class);
        } catch (JsonParseException e) {
            throw new IOException("Invalid configuration file: " + configPath, e);
        }
    }

    /**
     * Returns the ONNX files of the given precision variant.
     *
     * @param variant the variant key, e.g. {@code fp32}
     * @throws IOException if the variant is missing
     */
    public OnnxFiles variant(String variant) throws IOException {
        Map<String, OnnxFiles> files = onnxFiles;
        OnnxFiles variantFiles = files != null ? files.get(variant) : null;
        if (variantFiles == null) {
            throw new IOException("Variant '" + variant + "' not found in config JSON");
        }
        return variantFiles;
    }

    /**
     * Returns the token ID of the given special token, or the given default if the configuration does not list it.
     */
    public long specialToken(String token, long defaultId) {
        Map<String, Long> tokens = specialTokens;
        Long id = tokens != null ? tokens.get(token) : null;
        return id != null ? id : defaultId;
    }
}
