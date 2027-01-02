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
 * Stage 2: Live semantic item retrieval.
 * <p>
 * {@link SemanticItemIndex} tracks openHAB's {@code ItemRegistry} and maintains an in-memory vector index over
 * accessible items, embedding an {@link ItemDocument} of each item, built from its Semantic Model hierarchy
 * ({@link SemanticHierarchy}), tags, and description options, with a
 * {@link org.openhab.voice.glinerhli.internal.embedding.TextEmbedder}.
 * A {@link SearchQuery} built from the extracted Stage 1 slots is embedded, and the {@link ItemRanker} filters the
 * items by access
 * permissions, intent compatibility, and location, ranks them by vector similarity and word overlap
 * ({@link TextTokens}, {@link QueryTerm}), and returns the item(s) the utterance identifies as {@link ScoredItem}s.
 *
 * @author Florian Hotze - Initial contribution
 */
package org.openhab.voice.glinerhli.internal.retrieval;
