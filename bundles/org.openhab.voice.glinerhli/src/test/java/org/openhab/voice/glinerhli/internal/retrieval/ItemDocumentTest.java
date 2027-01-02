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
            List.of("Cooking Area"), List.of("Room"), List.of("Ceiling Lamp"), List.of(), List.of(), "Kitchen Light",
            List.of("Main Light"), "Dimmer", List.of("Control", "Light"), List.of("Lamp"), List.of("Bright", "Dim"));

    @Test
    void rendersTheEmbeddedText() {
        assertEquals("Location: Kitchen, Ground Floor | Equipment: Ceiling Lamp | Point: Kitchen Light"
                + " | Synonyms: Main Light | Type: Dimmer | Semantic Tags: Control, Light | Options: Bright, Dim",
                document.text());
        assertEquals("Location: General | Equipment: Standalone | Point: Fan | Type: Switch | Semantic Tags: ",
                new ItemDocument("Fan", List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), "Fan",
                        List.of(), "Switch", List.of(), List.of(), List.of()).text());
    }

    @Test
    void separatesLocationWordsFromWordsNamingTheItem() {
        ItemDocument.Tokens tokens = document.tokens();
        assertEquals(Set.of("kitchen", "ground", "floor", "cooking", "area"), tokens.location().own());
        assertEquals(List.of(Set.of("room")), tokens.location().tagNames());
        assertTrue(tokens.target().own()
                .containsAll(Set.of("kitchen", "ceiling", "light", "lamp", "dimmer", "control", "main")));
        assertFalse(tokens.target().own().contains("bright"), "option labels are values, not names");
        assertEquals(List.of(Set.of("lamp")), tokens.target().tagNames());
        assertFalse(tokens.grounding().own().contains("kitchen"));
        assertTrue(tokens.grounding().own().containsAll(Set.of("ceiling", "light")));
        assertEquals(List.of(Set.of("light"), Set.of("main", "light")), tokens.names());
    }
}
