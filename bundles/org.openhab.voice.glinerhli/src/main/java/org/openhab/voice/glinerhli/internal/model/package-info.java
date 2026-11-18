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
/**
 * Model files: local storage, path validation, download from Hugging Face, model metadata such as
 * {@link Gliner2ConfigDTO}, and loading into ONNX Runtime sessions and Hugging Face tokenizers.
 * <p>
 * {@link ModelManager} resolves and downloads the model files, {@link ModelPaths} keeps paths from configuration and
 * metadata inside their model directory, and {@link OnnxRuntimeSupport} provides the loading and lifecycle helpers
 * shared by the GLiNER extractor and the text embedder.
 *
 * @author Florian Hotze - Initial contribution
 */
package org.openhab.voice.glinerhli.internal.model;

import org.openhab.voice.glinerhli.internal.model.dto.Gliner2ConfigDTO;
