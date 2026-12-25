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

import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.voice.glinerhli.internal.embedding.EmbeddingPooling;
import org.openhab.voice.glinerhli.internal.extraction.GlinerMode;

/**
 * Configuration POJO for {@link GlinerHumanLanguageInterpreter}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class GlinerHliConfiguration {

    // Interpretation
    public double confidenceThreshold = 0.45;
    public double similarityThreshold = 0.55;
    public boolean enableLockCommands = false;

    // Response
    public String shortResponse = "";

    // Model storage
    public boolean autoDownloadModels = true;
    public String modelBasePath = "${openhab.userdata}/gliner-hli";

    // Intent extraction
    public String glinerRepoId = "florian-h05/gliner2.5-multi-v1-onnx-int4";
    public String glinerRepoRevision = "53a68d3d001e1de6a4812300d951fb32986a8d9d";
    public String glinerVariant = "int4";
    public GlinerMode glinerMode = GlinerMode.GLINER2_DUAL_HEAD;

    // Item retrieval
    public String embeddingRepoId = "yuiseki/granite-embedding-97m-multilingual-r2-ONNX";
    public String embeddingRepoRevision = "9639449beea46c2d70bc73c31458f71ad7eed838";
    public String embeddingModelRelPath = "onnx/model_quantized.onnx";
    public EmbeddingPooling embeddingPooling = EmbeddingPooling.CLS;
    public int embeddingDimension = 384;
    public String embeddingDocPrefix = "";
    public String embeddingQueryPrefix = "";

    /**
     * Checks whether switching to another configuration requires reloading models or re-indexing items.
     *
     * @param other the new configuration
     * @return {@code true} if model files, runtime configuration, or embedding formatting changed
     */
    public boolean requiresModelReload(GlinerHliConfiguration other) {
        return autoDownloadModels != other.autoDownloadModels || !Objects.equals(modelBasePath, other.modelBasePath)
                || !Objects.equals(glinerRepoId, other.glinerRepoId)
                || !Objects.equals(glinerRepoRevision, other.glinerRepoRevision)
                || !Objects.equals(glinerVariant, other.glinerVariant) || glinerMode != other.glinerMode
                || !Objects.equals(embeddingRepoId, other.embeddingRepoId)
                || !Objects.equals(embeddingRepoRevision, other.embeddingRepoRevision)
                || !Objects.equals(embeddingModelRelPath, other.embeddingModelRelPath)
                || embeddingPooling != other.embeddingPooling || embeddingDimension != other.embeddingDimension
                || !Objects.equals(embeddingDocPrefix, other.embeddingDocPrefix)
                || !Objects.equals(embeddingQueryPrefix, other.embeddingQueryPrefix);
    }
}
