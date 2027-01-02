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
package org.openhab.voice.glinerhli.internal.retrieval;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.items.Item;

/**
 * A search result of the {@link SemanticItemIndex}.
 *
 * @param item the matched item
 * @param score embedding similarity plus the lexical boosts of the {@link ItemRanker}
 * @param documentText the embedded document text of the item
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public record ScoredItem(Item item, float score, String documentText) {
}
