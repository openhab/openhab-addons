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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.voice.glinerhli.internal.extraction.GlinerOnnxModel.CandidateSpan;

/**
 * Unit tests for the model-independent output decoding of {@link GlinerOnnxModel}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class GlinerOnnxModelTest {

    @Test
    void decodesNonOverlappingBoundaryCandidates() {
        // Candidate 0: [3, 5) score sigmoid(2.0)=~0.88 (kept)
        // Candidate 1: [4, 5) score sigmoid(1.0)=~0.73 (overlaps [3, 5) -> dropped)
        // Candidate 2: [0, 2) score sigmoid(-2.0)=~0.12 (below 0.30 threshold -> dropped)
        // Candidate 3: [1, 2) score sigmoid(3.0)=~0.95 (invalid flag -> dropped)
        float[] pairLogits = new float[] { 2.0f, 1.0f, -2.0f, 3.0f };
        long[][] indices = new long[][] { { 3, 5 }, { 4, 5 }, { 0, 2 }, { 1, 2 } };
        boolean[] valid = new boolean[] { true, true, true, false };

        List<CandidateSpan> decoded = GlinerOnnxModel.decodeBoundaryCandidates(pairLogits, 0, 4, indices, valid, 5,
                0.30f);
        assertEquals(1, decoded.size());
        assertEquals(3, decoded.getFirst().startWord());
        assertEquals(5, decoded.getFirst().endWord());
        assertTrue(decoded.getFirst().score() > 0.85f);
    }

    @Test
    void readsTheLogitsOfTheRequestedLabel() {
        // Logits are laid out [label][candidate]: label 0 favors candidate 0, label 1 favors candidate 1
        float[] pairLogits = new float[] { 3.0f, -3.0f, -3.0f, 3.0f };
        long[][] indices = new long[][] { { 0, 1 }, { 2, 3 } };
        boolean[] valid = new boolean[] { true, true };

        List<CandidateSpan> label0 = GlinerOnnxModel.decodeBoundaryCandidates(pairLogits, 0, 2, indices, valid, 3,
                0.30f);
        List<CandidateSpan> label1 = GlinerOnnxModel.decodeBoundaryCandidates(pairLogits, 1, 2, indices, valid, 3,
                0.30f);
        assertEquals(List.of(new CandidateSpan(0, 1, GlinerOnnxModel.sigmoid(3.0f))), label0);
        assertEquals(List.of(new CandidateSpan(2, 3, GlinerOnnxModel.sigmoid(3.0f))), label1);
    }

    @Test
    void dropsCandidatesOutsideTheWords() {
        // Negative start, empty span, reversed span, and end past the 3 words; only [1, 3) is a valid span
        float[] pairLogits = new float[] { 5.0f, 5.0f, 5.0f, 5.0f, 1.0f };
        long[][] indices = new long[][] { { -1, 1 }, { 1, 1 }, { 2, 1 }, { 2, 4 }, { 1, 3 } };
        boolean[] valid = new boolean[] { true, true, true, true, true };

        List<CandidateSpan> decoded = GlinerOnnxModel.decodeBoundaryCandidates(pairLogits, 0, 5, indices, valid, 3,
                0.30f);
        assertEquals(List.of(new CandidateSpan(1, 3, GlinerOnnxModel.sigmoid(1.0f))), decoded);
    }
}
