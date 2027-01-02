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

/**
 * An item in the index. Holds the item name rather than the item, as the registry replaces the item instance on
 * updates and the old instance no longer receives state updates.
 *
 * @param documentText the embedded {@link ItemDocument#text()}
 * @param embedding embedding of the document text
 * @param tokens words of the document for lexical matching
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
record IndexedItem(String itemName, String documentText, float[] embedding, ItemDocument.Tokens tokens) {
}
