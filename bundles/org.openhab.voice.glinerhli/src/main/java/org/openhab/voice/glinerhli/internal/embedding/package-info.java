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
 * Text embeddings: {@link TextEmbedder} turns item documents and search queries into L2-normalized vectors, and
 * {@link ConfigurableOnnxEmbedder} implements it with a swappable ONNX encoder model, using the configured
 * {@link EmbeddingPooling}.
 *
 * @author Florian Hotze - Initial contribution
 */
package org.openhab.voice.glinerhli.internal.embedding;
