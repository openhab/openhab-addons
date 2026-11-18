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

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link ItemDocument}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class ItemDocumentTest {

    private final ItemDocument document = new ItemDocument("Kitchen_CeilingLight", List.of("Kitchen", "Ground Floor"),
            List.of("Ceiling Lamp"), "Kitchen Light", "Dimmer", List.of("Control", "Light"), List.of("Bright", "Dim"));

    @Test
    void rendersTheEmbeddedText() {
        assertEquals("Location: Kitchen, Ground Floor | Equipment: Ceiling Lamp | Point: Kitchen Light | Type: Dimmer"
                + " | Semantic Tags: Control, Light | Options: Bright, Dim", document.text());
        assertEquals("Location: General | Equipment: Standalone | Point: Fan | Type: Switch | Semantic Tags: ",
                new ItemDocument("Fan", List.of(), List.of(), "Fan", "Switch", List.of(), List.of()).text());
    }

    @Test
    void separatesLocationWordsFromWordsNamingTheItem() {
        ItemDocument.Tokens tokens = document.tokens();
        assertEquals(Set.of("kitchen", "ground", "floor"), tokens.location());
        assertTrue(tokens.target().containsAll(Set.of("kitchen", "ceiling", "light", "lamp", "dimmer", "control")));
        assertFalse(tokens.target().contains("bright"), "option labels are values, not names");
        assertFalse(tokens.grounding().contains("kitchen"));
        assertTrue(tokens.grounding().containsAll(Set.of("ceiling", "light")));
        assertEquals(Set.of("light"), tokens.label());
    }
}
