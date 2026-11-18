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
package org.openhab.voice.glinerhli.internal.extraction;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.voice.glinerhli.internal.extraction.GlinerPromptBuilder.SpecialTokens;
import org.openhab.voice.glinerhli.internal.extraction.GlinerPromptBuilder.WordSpan;
import org.openhab.voice.glinerhli.internal.model.dto.Gliner2ConfigDTO;

/**
 * Unit tests for the tokenizer-independent parts of {@link GlinerPromptBuilder}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class GlinerPromptBuilderTest {

    @Test
    void splitsWords() {
        String text = "Turn on the Kitchen Light";
        List<WordSpan> words = GlinerPromptBuilder.splitWords(text);
        assertEquals(5, words.size());
        assertEquals("kitchen", words.get(3).lowerText());
        assertEquals("Kitchen Light", text.substring(words.get(3).startChar(), words.get(4).endChar()));
    }

    @Test
    void stripsTrailingPunctuation() {
        assertEquals("light", GlinerPromptBuilder.stripTrailingPunctuation("light?!."));
        assertEquals("1.5", GlinerPromptBuilder.stripTrailingPunctuation("1.5"));
        assertEquals("", GlinerPromptBuilder.stripTrailingPunctuation("..."));
    }

    @Test
    void parsesSpecialTokensFallingBackToDefaults() {
        SpecialTokens tokens = GlinerPromptBuilder
                .parseSpecialTokens(new Gliner2ConfigDTO(Map.of("[SEP_TEXT]", 42L, "[E]", 7L), null));
        assertEquals(42L, tokens.sepText());
        assertEquals(7L, tokens.entityLabel());
        // Tokens missing from the configuration fall back to the GLiNER 2.5 defaults
        assertEquals(250102L, tokens.sepStruct());
        assertEquals(250104L, tokens.promptStart());
        assertEquals(250108L, tokens.classificationLabel());
    }
}
