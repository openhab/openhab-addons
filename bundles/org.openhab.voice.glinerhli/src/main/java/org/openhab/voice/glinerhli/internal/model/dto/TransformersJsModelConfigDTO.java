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

import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;

/**
 * Subset of a Hugging Face model's {@code config.json} holding the Transformers.js specific settings.
 *
 * @author Florian Hotze - Initial contribution
 */
public class TransformersJsModelConfigDTO {

    @SerializedName("transformers.js_config")
    @Nullable
    public TransformersJsConfig transformersJsConfig;

    public static class TransformersJsConfig {
        /**
         * Either a boolean or number applying to all models, or an object mapping ONNX file names to a boolean or the
         * number of external data chunks.
         */
        @SerializedName("use_external_data_format")
        @Nullable
        public JsonElement useExternalDataFormat;
    }
}
